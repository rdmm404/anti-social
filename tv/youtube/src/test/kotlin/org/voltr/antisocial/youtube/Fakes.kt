package org.voltr.antisocial.youtube

import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.Interceptor
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.voltr.antisocial.core.LoginStore
import org.voltr.antisocial.core.Tokens
import org.voltr.antisocial.core.YouTubeAuth
import org.voltr.antisocial.core.YouTubeLogin
import org.voltr.antisocial.core.YouTubeSession
import java.io.File
import java.nio.file.Files
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/** An engine that knows just enough of the solver's scripts to answer them. */
internal class FakeJs : JsRuntimeFactory {
    /** How often a player was parsed. */
    @Volatile var preparations = 0
    @Volatile var engines = 0
    @Volatile var closed = 0
    /** Holds a preparation until counted down. */
    var preparing = CountDownLatch(0)
    val preparationStarted = CountDownLatch(1)
    /** Every thread an engine was used from, and the priority it parsed a player at. */
    val threads = CopyOnWriteArrayList<Thread>()
    @Volatile var preparingAt = 0
    /** The player script the engine holds the solvers of. */
    @Volatile var loaded = ""
    /** The player loaded at each answer. */
    val answered = CopyOnWriteArrayList<String>()
    /** Which loaded players fail to answer. */
    @Volatile var broken: (String) -> Boolean = { false }
    @Volatile var signatureFails = false
    /** The kinds of challenge asked about, and in how many calls. */
    val solves = CopyOnWriteArrayList<String>()
    @Volatile var requests = 0

    override fun create(): JsRuntime {
        engines++
        threads += Thread.currentThread()
        return object : JsRuntime {
            private val globals = HashMap<String, String>()

            override fun execute(script: String): String {
                threads += Thread.currentThread()
                if (script.trimStart().startsWith("var webPreprocessedPlayer;")) {
                    preparations++
                    preparingAt = Thread.currentThread().priority
                    preparationStarted.countDown()
                    check(preparing.await(10, TimeUnit.SECONDS))
                    return """{"type":"result"}"""
                }
                if (script.startsWith("var webSolverFactory")) {
                    val player = globals.getValue("webPreprocessedPlayer")
                    check(player.startsWith("prepared ")) { "not a player" }
                    loaded = player.removePrefix("prepared ")
                }
                if (script.startsWith("JSON.stringify(webSolveLoaded(")) {
                    val asked = Json.parseToJsonElement(script.substringAfter('(').substringAfter('(').substringBefore("));"))
                        .jsonArray.map { it.jsonObject }
                    if (broken(loaded)) return """{"type":"result","responses":[{"type":"error","error":"broken"}]}"""
                    answered += loaded
                    val responses = asked.joinToString(",") { request ->
                        val type = request.getValue("type").jsonPrimitive.content
                        solves += type
                        if (type == "sig" && signatureFails) return@joinToString """{"type":"error","error":"no sig"}"""
                        val answers = request.getValue("challenges").jsonArray.joinToString(",") {
                            val challenge = it.jsonPrimitive.content
                            "\"$challenge\":\"$challenge-solved\""
                        }
                        """{"type":"result","data":{$answers}}"""
                    }
                    requests++
                    return """{"type":"result","responses":[$responses]}"""
                }
                return ""
            }
            override fun setGlobal(name: String, value: String) {
                globals[name] = value
            }
            override fun takeGlobal(name: String) = "prepared " + globals.getValue("webPlayerSource")
            override fun clearGlobal(name: String) = Unit
            override fun close() {
                threads += Thread.currentThread()
                closed++
            }
        }
    }
}

private const val PLAYER = """{
  "playabilityStatus": {"status": "OK"},
  "videoDetails": {"videoId": "abcdefghijk", "channelId": "UCplayer", "lengthSeconds": "61"},
  "streamingData": {"adaptiveFormats": [
    {"mimeType": "video/mp4; codecs=\"avc1.640028\"", "url": "https://v.example/video?n=scrambled", "height": 1080,
     "initRange": {"start": "0", "end": "1"}, "indexRange": {"start": "2", "end": "3"}},
    {"mimeType": "audio/mp4; codecs=\"mp4a.40.2\"", "url": "https://v.example/audio?n=scrambled",
     "initRange": {"start": "0", "end": "1"}, "indexRange": {"start": "2", "end": "3"}}
  ]}
}"""

private val TRACKED = PLAYER.dropLast(1) + """, "playbackTracking": {"videostatsWatchtimeUrl":
    {"baseUrl": "https://s.youtube.com/api/stats/watchtime?ei=e&vm=v&of=o"}}}"""

private const val NEXT = """{"contents": {"twoColumnWatchNextResults": {"results": {"results": {"contents": [
  {"videoPrimaryInfoRenderer": {"title": {"simpleText": "A title"}}},
  {"videoSecondaryInfoRenderer": {"owner": {"videoOwnerRenderer": {"title": {"runs": [{"text": "A channel"}]}}},
    "attributedDescription": {"content": "A description"}}}
]}}}}}"""

/** The same video with both addresses ciphered, or only the sound's when [mixed]. */
private fun ciphered(mixed: Boolean): String {
    fun cipher(track: String) = "\"signatureCipher\": \"s=SIG%3D$track&sp=sig&url=" +
        "https%3A%2F%2Fv.example%2F$track%3Fn%3Dscrambled\""
    val audio = PLAYER.replace("\"url\": \"https://v.example/audio?n=scrambled\"", cipher("audio"))
    return if (mixed) audio else audio.replace("\"url\": \"https://v.example/video?n=scrambled\"", cipher("video"))
}

/** YouTube, as far as opening a video goes: the TV page, the player script, /player and /next. */
internal fun fakeScript(timestamp: Int) = "var a={signatureTimestamp:$timestamp}"

internal class FakeYouTube(val dir: File = Files.createTempDirectory("youtube").toFile()) {
    @Volatile var player = "one"
    @Volatile var nextFails = false
    @Volatile var tvFails = false
    @Volatile var scriptFails = false
    @Volatile var unplayable = false
    /** Null for plain addresses; else whether only the sound's is ciphered. */
    @Volatile var cipheredMixed: Boolean? = null
    /** Whether /player's answer says how to report the playback. */
    @Volatile var tracked = false
    /** Holds /next until counted down. */
    var next = CountDownLatch(0)
    val asked = CopyOnWriteArrayList<String>()
    val js = FakeJs()
    /** The timestamp each /player request was asked with. */
    val timestamps = CopyOnWriteArrayList<Int>()
    /** Run while /player is being asked, once. */
    var duringPlayer: (() -> Unit)? = null

    fun timestampOf(player: String) = 20000 + player.hashCode().mod(1000)

    fun count(path: String) = asked.count { it == path }
    fun downloads() = asked.count { "/s/player/" in it }

    private val http = OkHttpClient.Builder().addInterceptor(Interceptor { chain ->
        val url = chain.request().url.encodedPath
        asked += url
        var code = 200
        val body = when {
            "/s/player/" in url && scriptFails -> throw java.io.IOException("offline")
            "/s/player/" in url -> fakeScript(timestampOf(url.substringAfter("/s/player/").substringBefore('/')))
            url.endsWith("/player") -> {
                val body = okio.Buffer().also { chain.request().body!!.writeTo(it) }.readUtf8()
                timestamps += Regex(""""signatureTimestamp":(\d+)""").find(body)!!.groupValues[1].toInt()
                duringPlayer?.also { duringPlayer = null }?.invoke()
                if (unplayable) """{"playabilityStatus": {"status": "UNPLAYABLE"}}""" else cipheredMixed?.let(::ciphered) ?: if (tracked) TRACKED else PLAYER
            }
            url.endsWith("/next") -> {
                check(next.await(10, TimeUnit.SECONDS))
                if (nextFails) code = 500
                NEXT
            }
            else -> error("unexpected $url")
        }
        Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1).code(code).message("")
            .body(body.toResponseBody("application/json".toMediaType())).build()
    }).build()

    private val auth = YouTubeAuth(HttpClient(MockEngine {
        asked += "/tv"
        if (tvFails) throw java.io.IOException("offline")
        respond("""<script>{"player_url":"/s/player/$player/tv.js","visitorData":"v"}</script>""")
    }))

    var signedIn = true

    /** A new one over the same folder is the app restarted. */
    fun app(): NewPipeYouTube {
        val store = object : LoginStore {
            override fun load() = YouTubeLogin("id", "secret", Tokens("access", "refresh", Long.MAX_VALUE)).takeIf { signedIn }
            override fun save(login: YouTubeLogin) = Unit
            override fun clear() = Unit
        }
        return NewPipeYouTube(false, YouTubeSession(store, auth), auth, js, dir, http)
    }
}
