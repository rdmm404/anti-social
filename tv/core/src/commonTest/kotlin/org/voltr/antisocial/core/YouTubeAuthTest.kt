package org.voltr.antisocial.core

import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.client.request.HttpRequestData
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.content.TextContent
import io.ktor.http.headersOf
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

private val JSON = headersOf(HttpHeaders.ContentType, "application/json")

private class Server(vararg replies: Pair<HttpStatusCode, String>) {
    val seen = mutableListOf<Pair<String, String>>()
    private val queue = ArrayDeque(replies.toList())
    val http = HttpClient(MockEngine { request: HttpRequestData ->
        seen += request.url.encodedPath to ((request.body as? TextContent)?.text ?: "")
        val (status, body) = queue.removeFirst()
        respond(body, status, JSON)
    }) { expectSuccess = false }
}

private val CLIENT = YouTubeClient("id.apps.googleusercontent.com", "secret")
private val CODE = DeviceCode("ABC-DEF", "dev-code", "https://www.google.com/device", intervalSeconds = 5, expiresInSeconds = 1800)
private val OK = HttpStatusCode.OK
private val PENDING = HttpStatusCode.PreconditionRequired to """{"error":"authorization_pending"}"""
private val GRANTED = OK to """{"access_token":"A1","refresh_token":"R1","expires_in":3600,"token_type":"Bearer"}"""

class TvPageTest {
    private val page = """<script>window.x={"player_url":"\/s\/player\/abc\/tv-player-ias.vflset\/tv-player-ias.js","visitorData":"Cgt2aXNpdG9y"}</script>
        <script id="base-js" src="/s/_/kabuki/_/js/m=base"></script>"""
    private val script = """a:{clientId:"123-abc.apps.googleusercontent.com",
Zb:"s3cr3t"},b:{clientId:"999-other.apps.googleusercontent.com",Zb:"wrong"}"""

    @Test
    fun `the page gives the player script, the visitor and the sign-in script`() = runTest {
        val auth = YouTubeAuth(Server(OK to page).http)
        val tv = auth.tvPage()
        assertEquals("https://www.youtube.com/s/player/abc/tv-player-ias.vflset/tv-player-ias.js", tv.playerUrl)
        assertEquals("Cgt2aXNpdG9y", tv.visitorData)
        assertEquals("https://www.youtube.com/s/_/kabuki/_/js/m=base", tv.clientScriptUrl)
    }

    @Test
    fun `the first client id in the script is the TV app's`() = runTest {
        val auth = YouTubeAuth(Server(OK to script).http)
        val client = auth.client(TvPage("p", "v", "https://www.youtube.com/s/base"))
        assertEquals(YouTubeClient("123-abc.apps.googleusercontent.com", "s3cr3t"), client)
    }

    @Test
    fun `a script without a client id says so`() = runTest {
        val auth = YouTubeAuth(Server(OK to "nothing here").http)
        assertFailsWith<YouTubeSignInError> { auth.client(TvPage("p", "v", "https://www.youtube.com/s/base")) }
    }

    @Test
    fun `the signature timestamp is read from the player script`() = runTest {
        val auth = YouTubeAuth(Server(OK to """var a={signatureTimestamp:20448,x:1}""").http)
        assertEquals(20448, auth.signatureTimestamp(TvPage("https://www.youtube.com/p.js", "v", null)))
    }
}

class CodeFlowTest {
    @Test
    fun `a code is asked for with the TV client and scope`() = runTest {
        val server = Server(OK to """{"user_code":"ABC-DEF","device_code":"dev-code","verification_url":"https://www.google.com/device","interval":5,"expires_in":1800}""")
        val code = YouTubeAuth(server.http).requestCode(CLIENT)
        assertEquals(CODE, code)
        val (path, body) = server.seen.single()
        assertEquals("/o/oauth2/device/code", path)
        assertTrue(""""client_id":"id.apps.googleusercontent.com"""" in body)
        assertTrue(""""model_name":"ytlr::"""" in body)
        assertTrue("youtube-paid-content" in body)
    }

    @Test
    fun `polling reads each state`() = runTest {
        val server = Server(
            PENDING,
            OK to """{"error":"slow_down"}""",
            HttpStatusCode.BadRequest to """{"error":"access_denied"}""",
            HttpStatusCode.BadRequest to """{"error":"expired_token"}""",
            GRANTED,
        )
        val auth = YouTubeAuth(server.http)
        assertEquals(TokenPoll.Pending, auth.poll(CLIENT, CODE))
        assertEquals(TokenPoll.SlowDown, auth.poll(CLIENT, CODE))
        assertIs<TokenPoll.Refused>(auth.poll(CLIENT, CODE))
        assertEquals(TokenPoll.Refused("The code expired."), auth.poll(CLIENT, CODE))
        val granted = assertIs<TokenPoll.Granted>(auth.poll(CLIENT, CODE, now = 1_000))
        assertEquals(Tokens("A1", "R1", 1_000 + 3_600_000), granted.tokens)
        assertTrue(""""code":"dev-code"""" in server.seen.first().second)
        assertTrue("device/1.0" in server.seen.first().second)
    }

    @Test
    fun `approval arrives after pending and slow down answers`() = runTest {
        val server = Server(PENDING, OK to """{"error":"slow_down"}""", PENDING, GRANTED)
        val flow = YouTubeSignInFlow(YouTubeAuth(server.http), YouTubeSession(MemoryStore(), YouTubeAuth(server.http)))
        val tokens = flow.awaitApproval(CLIENT, CODE)
        assertEquals("A1", tokens.accessToken)
        assertEquals("R1", tokens.refreshToken)
        assertEquals(4, server.seen.size)
    }

    @Test
    fun `a declined code stops the flow`() = runTest {
        val server = Server(PENDING, HttpStatusCode.BadRequest to """{"error":"access_denied"}""")
        val flow = YouTubeSignInFlow(YouTubeAuth(server.http), YouTubeSession(MemoryStore(), YouTubeAuth(server.http)))
        val error = assertFailsWith<YouTubeSignInError> { flow.awaitApproval(CLIENT, CODE) }
        assertEquals("Sign-in was declined.", error.message)
    }

    @Test
    fun `a code that never gets approved expires`() = runTest {
        val server = Server(*Array(10) { PENDING })
        val flow = YouTubeSignInFlow(YouTubeAuth(server.http), YouTubeSession(MemoryStore(), YouTubeAuth(server.http)))
        val short = CODE.copy(intervalSeconds = 100, expiresInSeconds = 300)
        assertFailsWith<YouTubeSignInError> { flow.awaitApproval(CLIENT, short) }
        // Polled at 100, 200, 300 seconds: not a request more after it ran out.
        assertEquals(3, server.seen.size)
    }
}

class MemoryStore(var login: YouTubeLogin? = null) : LoginStore {
    override fun load() = login
    override fun save(login: YouTubeLogin) { this.login = login }
    override fun clear() { login = null }
}

class SessionTest {
    private var clock = 10_000_000L
    private fun login(expiresAt: Long) = YouTubeLogin("id", "secret", Tokens("old", "R1", expiresAt))

    @Test
    fun `a fresh token is used as it is`() = runTest {
        val server = Server()
        val session = YouTubeSession(MemoryStore(login(clock + 3_600_000)), YouTubeAuth(server.http)) { clock }
        assertEquals("old", session.accessToken())
        assertTrue(server.seen.isEmpty())
    }

    @Test
    fun `a token about to expire is renewed and kept`() = runTest {
        val server = Server(OK to """{"access_token":"new","expires_in":3600,"token_type":"Bearer"}""")
        val store = MemoryStore(login(clock + 60_000))
        val session = YouTubeSession(store, YouTubeAuth(server.http)) { clock }
        assertEquals("new", session.accessToken())
        // The refresh token stays, and the renewed one is saved for the next run.
        assertEquals(Tokens("new", "R1", clock + 3_600_000), store.login?.tokens)
        assertTrue(""""grant_type":"refresh_token"""" in server.seen.single().second)
        assertTrue(""""refresh_token":"R1"""" in server.seen.single().second)
        assertEquals("new", session.accessToken())
        assertEquals(1, server.seen.size)
    }

    @Test
    fun `a removed device signs the app out`() = runTest {
        val server = Server(HttpStatusCode.BadRequest to """{"error":"invalid_grant"}""")
        val store = MemoryStore(login(clock - 1))
        val session = YouTubeSession(store, YouTubeAuth(server.http)) { clock }
        assertTrue(session.signedIn.value)
        assertFailsWith<NotSignedIn> { session.accessToken() }
        assertFalse(session.signedIn.value)
        assertNull(store.login)
    }

    @Test
    fun `a rotated client id is read again once`() = runTest {
        val tv = """<script>{"player_url":"/p.js","visitorData":"v"}</script><script id="base-js" src="/base.js"></script>"""
        val server = Server(
            HttpStatusCode.Unauthorized to """{"error":"invalid_client"}""",
            OK to tv,
            OK to """clientId:"new-id.apps.googleusercontent.com",x:"newsecret"""",
            OK to """{"access_token":"new","expires_in":3600}""",
        )
        val store = MemoryStore(login(clock - 1))
        val session = YouTubeSession(store, YouTubeAuth(server.http)) { clock }
        assertEquals("new", session.accessToken())
        assertEquals("new-id.apps.googleusercontent.com", store.login?.clientId)
    }

    @Test
    fun `without a login there is nothing to hand out`() = runTest {
        val session = YouTubeSession(MemoryStore(), YouTubeAuth(Server().http)) { clock }
        assertFalse(session.signedIn.value)
        assertFailsWith<NotSignedIn> { session.accessToken() }
    }

    @Test
    fun `signing in keeps the login`() = runTest {
        val store = MemoryStore()
        val session = YouTubeSession(store, YouTubeAuth(Server().http)) { clock }
        session.signIn(CLIENT, Tokens("A", "R", clock + 1000))
        assertTrue(session.signedIn.value)
        assertEquals("R", store.login?.tokens?.refreshToken)
    }

    @Test
    fun `tokens stay out of printed text`() {
        assertFalse("secret" in login(0).toString() || "R1" in login(0).tokens.toString())
    }
}
