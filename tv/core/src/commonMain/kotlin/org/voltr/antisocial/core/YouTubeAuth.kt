package org.voltr.antisocial.core

import io.ktor.client.HttpClient
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.contentType
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlin.random.Random
import kotlin.time.Clock

/*
 * Signing in to YouTube the way its TV apps do (ADR 0005, docs/plans/youtube-sign-in.md): an
 * OAuth device flow with the client ID that youtube.com/tv serves. Copied from SmartTube's
 * MediaServiceCore (auth/V2/AuthApi.java, AuthApiHelper.java, app/models/AppInfo.java and
 * ClientData.java).
 *
 * Copyright (c) 2020-present yuliskov. MIT License:
 * https://github.com/yuliskov/MediaServiceCore/blob/master/LICENSE
 */

/** The TV app's OAuth client, read from youtube.com/tv so a rotated ID doesn't break us. */
data class YouTubeClient(val id: String, val secret: String)

/** The code the owner approves at [verificationUrl], and what the app polls with. */
data class DeviceCode(
    val userCode: String,
    val deviceCode: String,
    val verificationUrl: String,
    val intervalSeconds: Int,
    val expiresInSeconds: Int,
)

/** What youtube.com/tv tells a TV client: where its scripts are, and the visitor to speak as. */
data class TvPage(val playerUrl: String, val visitorData: String, val clientScriptUrl: String?)

/** One answer from the token endpoint while waiting for the owner. */
sealed interface TokenPoll {
    data object Pending : TokenPoll
    data object SlowDown : TokenPoll
    data class Granted(val tokens: Tokens) : TokenPoll
    /** The owner said no, or the code expired, or YouTube refused. Not worth polling again. */
    data class Refused(val reason: String) : TokenPoll
}

/** [accessToken] lasts about an hour. [refreshToken] stays until the owner removes the device. */
@Serializable
data class Tokens(val accessToken: String, val refreshToken: String, val expiresAtMillis: Long) {
    // Never printed: a stray log line or crash report must not carry these.
    override fun toString() = "Tokens(…)"
}

/** What the device keeps between runs: the tokens and the OAuth client they belong to. */
@Serializable
data class YouTubeLogin(val clientId: String, val clientSecret: String, val tokens: Tokens) {
    override fun toString() = "YouTubeLogin(…)"
}

/** The YouTube sign-in failed or isn't there. The message is safe to show. */
class YouTubeSignInError(message: String, cause: Throwable? = null) : Exception(message, cause)

/** The device has no YouTube session. The apps show the sign-in screen. */
class NotSignedIn : YouTubeError("Sign in to YouTube to play videos.")

/** Fire TV's YouTube app, which is what youtube.com/tv serves its scripts to. */
const val TV_PAGE_USER_AGENT =
    "Mozilla/5.0 (Linux armeabi-v7a; Android 7.1.2; Fire OS 6.0) Cobalt/22.lts.3.306369-gold (unlike Gecko) v8/8.8.278.8-jit gles Starboard/13, Amazon_ATV_mediatek8695_2019/NS6294 (Amazon, AFTMM, Wireless) com.amazon.firetv.youtube/22.3.r2.v66.0"

private const val TV_URL = "https://www.youtube.com/tv"
private const val CODE_URL = "https://www.youtube.com/o/oauth2/device/code"
private const val TOKEN_URL = "https://www.youtube.com/o/oauth2/token"
private const val SCOPE = "http://gdata.youtube.com https://www.googleapis.com/auth/youtube-paid-content"
private const val DEVICE_GRANT = "http://oauth.net/grant_type/device/1.0"

private val BASE_JS = listOf(
    Regex("""id="base-js" src="(.*?)""""),
    Regex("""\.src = '(.*?m=base)'"""), // Cobalt path
    Regex("""\.src = '(.*?)'; .\.id = 'base-js'"""), // newer Cobalt path
)
private val PLAYER_URL = Regex(""""player_url":"(.*?)"""")
private val VISITOR_DATA = Regex(""""visitorData":"(.*?)"""")

// The first match is the Android TV client. Later ones carry other client IDs, which YouTube rejects.
private val CLIENT_ID = Regex("""clientId:"([-\w]+\.apps\.googleusercontent\.com)",\n?[$\w]+:"(\w+)"""")

private val SIGNATURE_TIMESTAMP = Regex("""(?:signatureTimestamp|sts)\s*:\s*(\d{5})""")

private val lenient = Json { ignoreUnknownKeys = true }

/** The requests of the TV sign-in, one call each. [YouTubeSession] and [YouTubeSignInFlow] drive them. */
class YouTubeAuth(private val http: HttpClient = defaultHttpClient()) {

    /** youtube.com/tv as a TV sees it. */
    suspend fun tvPage(): TvPage {
        val page = getText(TV_URL)
        val playerUrl = PLAYER_URL.find(page)?.groupValues?.get(1)?.let(::tidyUrl)
            ?: throw YouTubeSignInError("YouTube's TV page has changed: no player script.")
        val visitor = VISITOR_DATA.find(page)?.groupValues?.get(1)
            ?: throw YouTubeSignInError("YouTube's TV page has changed: no visitor data.")
        val script = BASE_JS.firstNotNullOfOrNull { it.find(page)?.groupValues?.get(1) }?.let(::tidyUrl)
        return TvPage(playerUrl, visitor, script)
    }

    /** The TV app's OAuth client ID and secret. */
    suspend fun client(page: TvPage? = null): YouTubeClient {
        val page = page ?: tvPage()
        val script = page.clientScriptUrl
            ?: throw YouTubeSignInError("YouTube's TV page has changed: no sign-in script.")
        val match = CLIENT_ID.find(getText(script))
            ?: throw YouTubeSignInError("YouTube's TV sign-in script has changed: no client ID.")
        return YouTubeClient(match.groupValues[1], match.groupValues[2])
    }

    /** Asks for a code to show the owner. */
    suspend fun requestCode(client: YouTubeClient): DeviceCode {
        val reply = postJson(CODE_URL, buildJsonObject {
            put("client_id", client.id)
            put("device_id", randomDeviceId())
            put("model_name", "ytlr::")
            put("scope", SCOPE)
        })
        fun text(name: String) = reply[name]?.jsonPrimitive?.contentOrNull
        return DeviceCode(
            userCode = text("user_code") ?: throw YouTubeSignInError("YouTube didn't give a sign-in code."),
            deviceCode = text("device_code") ?: throw YouTubeSignInError("YouTube didn't give a sign-in code."),
            verificationUrl = text("verification_url") ?: "https://www.google.com/device",
            intervalSeconds = reply["interval"]?.jsonPrimitive?.intOrNull ?: 5,
            expiresInSeconds = reply["expires_in"]?.jsonPrimitive?.intOrNull ?: 1800,
        )
    }

    /** The number YouTube's player script checks stream URLs against (`signatureTimestamp`). */
    suspend fun signatureTimestamp(page: TvPage): Int {
        val script = getText(page.playerUrl)
        return SIGNATURE_TIMESTAMP.find(script)?.groupValues?.get(1)?.toIntOrNull()
            ?: throw YouTubeSignInError("YouTube's TV player script has changed: no signature timestamp.")
    }

    /** One look at whether the owner has approved [code] yet. */
    suspend fun poll(client: YouTubeClient, code: DeviceCode, now: Long = nowMillis()): TokenPoll {
        val reply = postJson(TOKEN_URL, buildJsonObject {
            put("code", code.deviceCode)
            put("client_id", client.id)
            put("client_secret", client.secret)
            put("grant_type", DEVICE_GRANT)
        })
        return when (val error = reply["error"]?.jsonPrimitive?.contentOrNull) {
            "authorization_pending" -> TokenPoll.Pending
            "slow_down" -> TokenPoll.SlowDown
            "access_denied" -> TokenPoll.Refused("Sign-in was declined.")
            "expired_token" -> TokenPoll.Refused("The code expired.")
            null -> {
                val access = reply["access_token"]?.jsonPrimitive?.contentOrNull
                val refresh = reply["refresh_token"]?.jsonPrimitive?.contentOrNull
                if (access == null || refresh == null) TokenPoll.Refused("YouTube didn't give a token.")
                else TokenPoll.Granted(Tokens(access, refresh, now + expiresIn(reply) * 1000L))
            }
            else -> TokenPoll.Refused("YouTube refused the sign-in ($error).")
        }
    }

    /**
     * A new access token for [refreshToken]. [RefreshResult.Revoked] means the owner removed the
     * device (or YouTube dropped the grant), which signs the app out.
     */
    suspend fun refresh(client: YouTubeClient, tokens: Tokens, now: Long = nowMillis()): RefreshResult {
        val reply = postJson(TOKEN_URL, buildJsonObject {
            put("refresh_token", tokens.refreshToken)
            put("client_id", client.id)
            put("client_secret", client.secret)
            put("grant_type", "refresh_token")
        })
        val access = reply["access_token"]?.jsonPrimitive?.contentOrNull
        if (access != null) {
            // YouTube keeps the same refresh token, and sends a new one only if it rotates it.
            val refresh = reply["refresh_token"]?.jsonPrimitive?.contentOrNull ?: tokens.refreshToken
            return RefreshResult.Fresh(Tokens(access, refresh, now + expiresIn(reply) * 1000L))
        }
        return when (val error = reply["error"]?.jsonPrimitive?.contentOrNull) {
            "invalid_grant" -> RefreshResult.Revoked
            "invalid_client", "unauthorized_client" -> RefreshResult.WrongClient
            else -> throw YouTubeSignInError("YouTube wouldn't renew the sign-in (${error ?: "no token"}).")
        }
    }

    private fun expiresIn(reply: JsonObject) = reply["expires_in"]?.jsonPrimitive?.intOrNull ?: 3600

    private suspend fun getText(url: String): String =
        try {
            http.get(url) { header("User-Agent", TV_PAGE_USER_AGENT) }.bodyAsText()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            throw YouTubeSignInError("Can't reach YouTube (${e::class.simpleName}).", e)
        }

    /** Errors come with a JSON body and a 4xx status; both are read the same way. */
    private suspend fun postJson(url: String, body: JsonObject): JsonObject =
        try {
            val text = http.post(url) {
                contentType(ContentType.Application.Json)
                header("User-Agent", TV_PAGE_USER_AGENT)
                setBody(body.toString())
            }.bodyAsText()
            lenient.parseToJsonElement(text).jsonObject
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            throw YouTubeSignInError("Can't reach YouTube (${e::class.simpleName}).", e)
        }
}

sealed interface RefreshResult {
    data class Fresh(val tokens: Tokens) : RefreshResult
    data object Revoked : RefreshResult
    /** The client ID or secret changed: read them again. */
    data object WrongClient : RefreshResult
}

internal fun nowMillis(): Long = Clock.System.now().toEpochMilliseconds()

/** The scripts' paths come relative, with escaped slashes. */
private fun tidyUrl(url: String): String {
    val clean = url.replace("\\/", "/")
    return if (clean.startsWith("http")) clean else "https://www.youtube.com$clean"
}

private fun randomDeviceId(): String {
    val hex = "0123456789abcdef"
    return buildString {
        repeat(32) { i ->
            if (i == 8 || i == 12 || i == 16 || i == 20) append('-')
            append(hex[Random.nextInt(16)])
        }
    }
}

/** Where the device keeps its login. The apps encrypt it with the Android Keystore. */
interface LoginStore {
    fun load(): YouTubeLogin?
    fun save(login: YouTubeLogin)
    fun clear()
}

/**
 * The device's YouTube session: hands out an access token, renewing it shortly before it
 * expires, and goes signed-out when YouTube says the device was removed.
 */
class YouTubeSession(
    private val store: LoginStore,
    private val auth: YouTubeAuth = YouTubeAuth(),
    private val now: () -> Long = ::nowMillis,
) {
    private val lock = Mutex()
    private var login: YouTubeLogin? = runCatching { store.load() }.getOrNull()

    private val _signedIn = MutableStateFlow(login != null)
    val signedIn: StateFlow<Boolean> = _signedIn

    fun signIn(client: YouTubeClient, tokens: Tokens) {
        val next = YouTubeLogin(client.id, client.secret, tokens)
        store.save(next)
        login = next
        _signedIn.value = true
    }

    fun signOut() {
        store.clear()
        login = null
        _signedIn.value = false
    }

    /** A valid access token. Throws [NotSignedIn] when there's no session, or it was revoked. */
    suspend fun accessToken(): String = lock.withLock {
        val current = login ?: throw NotSignedIn()
        if (now() < current.tokens.expiresAtMillis - REFRESH_BEFORE_MILLIS) return current.tokens.accessToken
        renew(current).tokens.accessToken
    }

    /** For when YouTube answers 401 to a token that looked fine. */
    suspend fun renewNow(): String = lock.withLock {
        val current = login ?: throw NotSignedIn()
        renew(current).tokens.accessToken
    }

    private suspend fun renew(current: YouTubeLogin): YouTubeLogin {
        var client = YouTubeClient(current.clientId, current.clientSecret)
        var result = auth.refresh(client, current.tokens, now())
        if (result == RefreshResult.WrongClient) {
            // The TV app's client ID rotated: read the new one and try once more.
            client = auth.client()
            result = auth.refresh(client, current.tokens, now())
        }
        return when (result) {
            is RefreshResult.Fresh -> {
                val next = YouTubeLogin(client.id, client.secret, result.tokens)
                store.save(next)
                login = next
                next
            }
            RefreshResult.Revoked, RefreshResult.WrongClient -> {
                signOut()
                throw NotSignedIn()
            }
        }
    }

    private companion object {
        const val REFRESH_BEFORE_MILLIS = 5 * 60 * 1000L
    }
}

sealed interface SignInState {
    data object Idle : SignInState
    data object Starting : SignInState
    /** The owner approves [code] at its URL. The flow keeps polling. */
    data class ShowCode(val code: DeviceCode) : SignInState
    data class Failed(val message: String) : SignInState
}

/**
 * One run of the code flow, for both apps: read the TV client, get a code, show it (state), poll
 * until it's approved, and hand the tokens to the [session].
 */
class YouTubeSignInFlow(
    private val auth: YouTubeAuth,
    private val session: YouTubeSession,
    private val onCode: (DeviceCode) -> Unit = {},
) {
    private val _state = MutableStateFlow<SignInState>(SignInState.Idle)
    val state: StateFlow<SignInState> = _state

    /** Runs until signed in or failed; cancelling it abandons the code. */
    suspend fun run() {
        _state.value = SignInState.Starting
        try {
            val client = auth.client()
            val code = auth.requestCode(client)
            _state.value = SignInState.ShowCode(code)
            onCode(code)
            val tokens = awaitApproval(client, code)
            session.signIn(client, tokens)
            _state.value = SignInState.Idle
        } catch (e: YouTubeSignInError) {
            _state.value = SignInState.Failed(e.message ?: "Couldn't sign in to YouTube.")
        }
    }

    /** Polls every `interval` seconds, slower when YouTube says so, until approval or expiry. */
    internal suspend fun awaitApproval(client: YouTubeClient, code: DeviceCode): Tokens {
        var every = code.intervalSeconds.coerceAtLeast(1) * 1000L
        var waited = 0L
        val limit = code.expiresInSeconds * 1000L
        while (waited < limit) {
            delay(every)
            waited += every
            when (val poll = try {
                auth.poll(client, code)
            } catch (e: YouTubeSignInError) {
                // A blip while waiting doesn't lose the code; the next poll tries again.
                TokenPoll.Pending
            }) {
                TokenPoll.Pending -> Unit
                TokenPoll.SlowDown -> every += 5000
                is TokenPoll.Granted -> return poll.tokens
                is TokenPoll.Refused -> throw YouTubeSignInError(poll.reason)
            }
        }
        throw YouTubeSignInError("The code expired.")
    }
}
