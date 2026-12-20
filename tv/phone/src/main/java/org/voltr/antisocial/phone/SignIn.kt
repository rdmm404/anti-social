package org.voltr.antisocial.phone

import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.ClipboardManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import androidx.browser.customtabs.CustomTabColorSchemeParams
import androidx.browser.customtabs.CustomTabsClient
import androidx.browser.customtabs.CustomTabsIntent
import androidx.browser.customtabs.CustomTabsServiceConnection
import androidx.browser.customtabs.CustomTabsSession
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import org.voltr.antisocial.core.ApiError
import org.voltr.antisocial.core.PairingStarted
import org.voltr.antisocial.core.SignInState
import androidx.compose.foundation.clickable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue

sealed interface PairingState {
    data object Idle : PairingState
    data object Starting : PairingState
    /** The approval page is open in a Custom Tab, at [url]. */
    data class Waiting(val url: String) : PairingState
    data class Failed(val message: String) : PairingState
}

/**
 * Joins this phone to the account (ADR 0004). Unlike the TV it shows no code: it opens the
 * approval page in a Custom Tab, where the browser's signed-in session approves it, and claims
 * its token the way the TV does. The activity is paused behind the tab, so this polls from the
 * app's own scope.
 */
class Pairing(private val services: Services) {
    private val _state = MutableStateFlow<PairingState>(PairingState.Idle)
    val state: StateFlow<PairingState> = _state.asStateFlow()
    private var job: Job? = null

    fun start(activity: Activity) {
        job?.cancel()
        job = services.scope.launch {
            _state.value = PairingState.Starting
            val started = try {
                services.api.startPairing(Build.MODEL.ifBlank { "Phone" })
            } catch (e: ApiError) {
                _state.value = PairingState.Failed(e.message ?: "Can't reach the anti-social server.")
                return@launch
            }
            val url = services.api.pairUrl(started.code)
            _state.value = PairingState.Waiting(url)
            openApprovalSheet(activity, url)
            val token = try {
                waitForApproval(started)
            } catch (e: ApiError) {
                _state.value = PairingState.Failed(e.message ?: "Pairing failed.")
                return@launch
            }
            if (token == null) {
                _state.value = PairingState.Failed("That approval page expired. Start again.")
                return@launch
            }
            services.signIn(token)
            services.budget.refresh()
            _state.value = PairingState.Idle
            // Back from the Custom Tab to the app. singleTask clears the tab off the top.
            services.context.startActivity(
                Intent(services.context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            )
        }
    }

    /** Polls until the code is approved (the token), or until it expires (null). */
    private suspend fun waitForApproval(pairing: PairingStarted): String? {
        val every = pairing.pollEvery.coerceAtLeast(1) * 1000L
        while (true) {
            delay(every)
            try {
                services.api.claimPairing(pairing.secret)?.let { return it }
            } catch (e: ApiError) {
                if (e.code == 404) return null
                // A blip mid-wait doesn't lose the pairing; the next poll tries again.
                if (!e.unreachable) throw e
            }
        }
    }
}

private fun tabBuilder(session: CustomTabsSession? = null): CustomTabsIntent.Builder {
    val colors = CustomTabColorSchemeParams.Builder()
        .setToolbarColor(0xFF181825.toInt())
        .setNavigationBarColor(0xFF181825.toInt())
        .build()
    return (if (session != null) CustomTabsIntent.Builder(session) else CustomTabsIntent.Builder())
        .setColorScheme(CustomTabsIntent.COLOR_SCHEME_DARK)
        .setDefaultColorSchemeParams(colors)
        .setShowTitle(true)
}

/**
 * The approval page as a tall sheet over the app (a partial Custom Tab). Behind a full-screen
 * tab Android freezes the app, so it would stop polling, and it may not bring itself back to the
 * front. Under a sheet the app stays visible and does both. A browser without partial tabs gets
 * a full one, and the app picks up its token as soon as it's back in front.
 */
fun openApprovalSheet(activity: Activity, url: String, heightFraction: Double = 0.9) {
    val browser = CustomTabsClient.getPackageName(activity, null)
    if (browser == null) {
        openCustomTab(activity, url)
        return
    }
    val connection = object : CustomTabsServiceConnection() {
        override fun onCustomTabsServiceConnected(name: ComponentName, client: CustomTabsClient) {
            client.warmup(0)
            val session = client.newSession(null)
            val height = (activity.resources.displayMetrics.heightPixels * heightFraction).toInt()
            val intent = tabBuilder(session)
                .setInitialActivityHeightPx(height, CustomTabsIntent.ACTIVITY_HEIGHT_FIXED)
                .setToolbarCornerRadiusDp(1)
                .build()
            try {
                intent.launchUrl(activity, Uri.parse(url))
            } catch (e: ActivityNotFoundException) {
                // Nothing can show the page.
            }
        }

        override fun onServiceDisconnected(name: ComponentName) = Unit
    }
    // Bound from the application, so the binding outlives the activity behind the sheet.
    if (!CustomTabsClient.bindCustomTabsService(activity.applicationContext, browser, connection)) openCustomTab(activity, url)
}

/** A page of the anti-social server, in the browser's own session, styled like the app. */
fun openCustomTab(context: Context, url: String) {
    val intent = tabBuilder().build()
    try {
        intent.launchUrl(context, Uri.parse(url))
    } catch (e: ActivityNotFoundException) {
        // No browser at all. Nothing else can show the page.
    }
}

@Composable
fun SignInScreen(services: Services) {
    val state by services.pairing.state.collectAsState()
    val activity = LocalContext.current as Activity
    Column(
        Modifier.fillMaxSize().safeDrawingPadding().padding(Unit5 * 4),
        verticalArrangement = Arrangement.spacedBy(Unit5 * 4),
    ) {
        Label("anti-social", Type.h1)
        Panel {
            Label("Pair this phone", Type.h2)
            Label(
                "The approval page opens in your browser. Sign in there if you need to, approve, " +
                    "and you're brought back here.",
                Type.muted,
            )
            when (val current = state) {
                PairingState.Idle -> ActionButton("Pair", { services.pairing.start(activity) }, primary = true)
                PairingState.Starting -> Label("Starting…", Type.muted)
                is PairingState.Waiting -> {
                    Label("Waiting for approval…", Type.muted)
                    ActionButton("Open the approval page again", { openApprovalSheet(activity, current.url) })
                }
                is PairingState.Failed -> {
                    Label(current.message, Type.problem)
                    ActionButton("Try again", { services.pairing.start(activity) }, primary = true)
                }
            }
        }
        Label(BuildConfig.SERVER_URL, Type.muted)
    }
}

/** The activation page with the code filled in: google.com/device carries `user_code` through to its form. */
private fun activationUrl(verificationUrl: String, userCode: String): String =
    verificationUrl + (if ('?' in verificationUrl) "&" else "?") + "user_code=" + java.net.URLEncoder.encode(userCode, "UTF-8")

private fun copyCode(context: Context, userCode: String) {
    val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
    clipboard.setPrimaryClip(ClipData.newPlainText("YouTube sign-in code", userCode))
}

/**
 * Signs this phone in to YouTube with the TV code flow (ADR 0005). It shows the code, copies it,
 * and opens google.com/device as a sheet below it with the code already filled in, where the
 * owner is usually signed in to Google already. Tapping the code copies it again. The app keeps
 * polling and goes on by itself once the code is approved.
 */
@Composable
fun YouTubeSignInScreen(services: Services) {
    val state by services.youtubeSignIn.state.collectAsState()
    val activity = LocalContext.current as Activity
    var copied by remember { mutableStateOf(false) }
    LaunchedEffect(copied) { if (copied) { delay(2_000); copied = false } }
    Column(
        Modifier.fillMaxSize().safeDrawingPadding().padding(Unit5 * 4),
        verticalArrangement = Arrangement.spacedBy(Unit5 * 4),
    ) {
        Label("anti-social", Type.h1)
        Panel {
            Label("Sign in to YouTube", Type.h2)
            Label(
                "YouTube needs this phone signed in to play videos. You'll get a code to approve " +
                    "with your Google account.",
                Type.muted,
            )
            when (val current = state) {
                is SignInState.ShowCode -> {
                    val code = current.code
                    val open = {
                        // Copied first, so it can be pasted if the page didn't take the one in its address.
                        copyCode(activity, code.userCode)
                        openApprovalSheet(activity, activationUrl(code.verificationUrl, code.userCode), heightFraction = SHEET_FRACTION)
                    }
                    // The sheet leaves the code at the top of the screen in view.
                    LaunchedEffect(code.deviceCode) { open() }
                    Label("Enter this code at ${code.verificationUrl}:", Type.body)
                    Label(
                        code.userCode,
                        Type.h1.copy(fontSize = 32.sp, lineHeight = 40.sp, letterSpacing = 0.1.em),
                        Modifier.clickable { copyCode(activity, code.userCode); copied = true },
                    )
                    Label(if (copied) "Copied" else "Tap the code to copy it. Waiting for approval…", Type.muted)
                    ActionButton("Open the page again", open)
                }
                SignInState.Starting -> Label("Getting a code…", Type.muted)
                is SignInState.Failed -> {
                    Label(current.message, Type.problem)
                    ActionButton("Try again", { services.startYouTubeSignIn() }, primary = true)
                }
                SignInState.Idle -> ActionButton("Sign in", { services.startYouTubeSignIn() }, primary = true)
            }
        }
    }
}

private const val SHEET_FRACTION = 0.6
