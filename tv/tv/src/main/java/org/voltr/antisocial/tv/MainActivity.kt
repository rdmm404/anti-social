package org.voltr.antisocial.tv

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import org.voltr.antisocial.core.SessionState
import org.voltr.antisocial.core.stayReady

class MainActivity : ComponentActivity() {
    private val services by lazy { servicesFor(this) }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent { Root(services) }
    }
}

/** Signing in comes first: without a device token the server answers nothing. */
@Composable
private fun Root(services: Services) {
    var signedIn by remember { mutableStateOf(services.signedIn) }
    val budget = services.budget
    val youtubeSignedIn by services.youtubeSession.signedIn.collectAsState()
    if (!signedIn || budget.signedOut) {
        Box(Modifier.fillMaxSize().background(Palette.background)) {
            SignInScreen(services) {
                signedIn = true
            }
        }
    } else if (!youtubeSignedIn) {
        Box(Modifier.fillMaxSize().background(Palette.background)) {
            YouTubeSignInScreen(services)
        }
    } else {
        App(services)
    }
}

sealed interface Route {
    data object Search : Route
    data class SearchResults(val query: String) : Route
    data object Channels : Route
    data class Channel(val id: String) : Route
    data object Playlists : Route
    data class PlaylistPage(val id: Int) : Route
    data object History : Route
    data class Watch(val id: String, val listId: Int? = null) : Route
}

/** A place in the back stack. It keeps what it loaded and where focus was, so Back is instant. */
class Entry(val route: Route) {
    var data by mutableStateOf<Any?>(null)
    var focusIndex = 0
}

@Composable
private fun App(services: Services) {
    val budget = services.budget
    val stack = remember { mutableStateListOf(Entry(Route.Search)) }
    val lifecycle = LocalLifecycleOwner.current.lifecycle

    LaunchedEffect(Unit) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            while (true) {
                budget.refresh()
                delay(STATUS_POLL_MS)
            }
        }
    }

    LaunchedEffect(Unit) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            // Off the main thread: the first use also sets the YouTube code up.
            withContext(Dispatchers.Default) { services.youtube.stayReady() }
        }
    }

    val open: (Route) -> Unit = { stack.add(Entry(it)) }
    // Sections sit directly above home, so Back always leads home and then out of the app.
    val openSection: (Route) -> Unit = { route ->
        val home = stack.first()
        stack.clear()
        stack.add(home)
        if (route != Route.Search) stack.add(Entry(route))
    }
    // The home search box sends Up here; left to geometry, its width lands on the wrong tab.
    val searchTab = remember { FocusRequester() }
    val firstChoice = remember { FocusRequester() }
    val entry = stack.last()
    BackHandler(enabled = stack.size > 1) { stack.removeAt(stack.lastIndex) }

    Box(Modifier.fillMaxSize().background(Palette.background)) {
        val route = entry.route
        if (route is Route.Watch) {
            androidx.compose.runtime.key(entry) {
                PlayerScreen(
                    services = services,
                    entry = entry,
                    route = route,
                    onBack = { stack.removeAt(stack.lastIndex) },
                    onNext = { next ->
                        stack.removeAt(stack.lastIndex)
                        open(next)
                    },
                    onChannel = { id -> open(Route.Channel(id)) },
                )
            }
        } else {
            Column(Modifier.fillMaxSize()) {
                // Outside key(entry): recreating the bar would drop focus from the tab just pressed.
                val gated = route != Route.History && budget.status?.state.let { it != null && it != SessionState.OPEN }
                TopBar(
                    route,
                    budget,
                    searchTab,
                    // Left to geometry, Down lands on the biggest choice.
                    below = if (gated && budget.status?.state == SessionState.CHOOSE) firstChoice else FocusRequester.Default,
                    openSection,
                )
                Box(Modifier.fillMaxSize().padding(horizontal = Unit5 * 8)) {
                    val state = budget.status?.state
                    if (gated) {
                        // Browsing only exists inside a session, and the page returns when one opens.
                        // Outside key(entry) so that pressing a tab doesn't move focus to a choice,
                        // where a second press would start a session nobody asked for.
                        SessionGate(budget, Modifier.padding(top = Unit5 * 4), firstChoice)
                        // The gate has nothing to land on unless it's asking the question.
                        LaunchedEffect(state) { if (state != SessionState.CHOOSE) searchTab.requestFocus() }
                    } else if (route == Route.Search && state == null) {
                        // Nothing yet, rather than a search box that may be about to vanish.
                        LaunchedEffect(Unit) { searchTab.requestFocus() }
                    } else {
                        androidx.compose.runtime.key(entry) {
                            when (route) {
                                Route.Search -> HomeScreen(budget, searchTab, open)
                                is Route.SearchResults -> SearchResultsScreen(services, entry, route.query, open)
                                Route.Channels -> ChannelsScreen(services, entry, open)
                                is Route.Channel -> ChannelScreen(services, entry, route.id, open)
                                Route.Playlists -> PlaylistsScreen(services, entry, open)
                                is Route.PlaylistPage -> PlaylistScreen(services, entry, route.id, open)
                                Route.History -> HistoryScreen(services, entry, open)
                                is Route.Watch -> Unit
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun TopBar(
    current: Route,
    budget: Budget,
    searchTab: FocusRequester,
    below: FocusRequester,
    openSection: (Route) -> Unit,
) {
    val active = when (current) {
        Route.Search, is Route.SearchResults -> Route.Search
        Route.Channels, is Route.Channel -> Route.Channels
        Route.Playlists, is Route.PlaylistPage -> Route.Playlists
        Route.History -> Route.History
        is Route.Watch -> null
    }
    Row(
        Modifier.fillMaxWidth().padding(horizontal = Unit5 * 8, vertical = Unit5 * 3),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(Unit5),
    ) {
        Label("anti-social", Type.strong, maxLines = 1)
        Spacer(Modifier.width(Unit5 * 4))
        val tabs = listOf(
            Route.Search to "search",
            Route.Channels to "channels",
            Route.Playlists to "playlists",
            Route.History to "history",
        )
        tabs.forEachIndexed { index, (route, name) ->
            Focusable(
                { openSection(route) },
                Modifier
                    .focusProperties {
                        down = below
                        if (index == 0) left = FocusRequester.Cancel
                        if (index == tabs.lastIndex) right = FocusRequester.Cancel
                    }
                    .then(if (route == Route.Search) Modifier.focusRequester(searchTab) else Modifier),
            ) {
                Label(
                    name,
                    if (route == active) Type.strong.copy(color = Palette.accent) else Type.muted,
                    Modifier.padding(horizontal = Unit5 * 2, vertical = Unit5),
                    maxLines = 1,
                )
            }
        }
        Spacer(Modifier.weight(1f))
        BudgetClock(budget.status, budget.serverDown)
    }
}

private const val STATUS_POLL_MS = 5_000L
