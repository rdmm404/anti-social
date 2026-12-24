package org.voltr.antisocial.youtube

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.withContext
import org.schabi.newpipe.extractor.InfoItem
import org.schabi.newpipe.extractor.NewPipe
import org.schabi.newpipe.extractor.ServiceList
import org.schabi.newpipe.extractor.channel.ChannelInfo
import org.schabi.newpipe.extractor.channel.tabs.ChannelTabInfo
import org.schabi.newpipe.extractor.channel.tabs.ChannelTabs
import org.schabi.newpipe.extractor.comments.CommentsInfo
import org.schabi.newpipe.extractor.comments.CommentsInfoItem
import org.schabi.newpipe.extractor.exceptions.AgeRestrictedContentException
import org.schabi.newpipe.extractor.exceptions.ContentNotAvailableException
import org.schabi.newpipe.extractor.exceptions.GeographicRestrictionException
import org.schabi.newpipe.extractor.exceptions.PaidContentException
import org.schabi.newpipe.extractor.exceptions.PrivateContentException
import org.schabi.newpipe.extractor.exceptions.ReCaptchaException
import org.schabi.newpipe.extractor.localization.ContentCountry
import org.schabi.newpipe.extractor.localization.DateWrapper
import org.schabi.newpipe.extractor.localization.Localization
import org.schabi.newpipe.extractor.playlist.PlaylistInfo
import org.schabi.newpipe.extractor.search.SearchInfo
import org.schabi.newpipe.extractor.services.youtube.linkHandler.YoutubeSearchQueryHandlerFactory
import org.schabi.newpipe.extractor.stream.Description
import org.schabi.newpipe.extractor.stream.StreamInfoItem
import org.schabi.newpipe.extractor.stream.StreamType
import org.voltr.antisocial.core.ChannelPage
import org.voltr.antisocial.core.Comment
import org.voltr.antisocial.core.PlaybackReport
import org.voltr.antisocial.core.Tracking
import org.voltr.antisocial.core.Streams
import org.voltr.antisocial.core.Video
import org.voltr.antisocial.core.VideoDetails
import org.voltr.antisocial.core.YouTube
import org.voltr.antisocial.core.YouTubeAuth
import org.voltr.antisocial.core.YouTubeError
import org.voltr.antisocial.core.YouTubePlaylist
import org.voltr.antisocial.core.YouTubeSession
import org.voltr.antisocial.core.chooseVideoTracks
import org.voltr.antisocial.core.cleanTitle
import java.io.File
import java.net.URLEncoder
import java.io.IOException
import java.time.Duration
import java.time.Instant
import java.time.ZoneId
import java.util.Locale
import java.util.logging.Level
import java.util.logging.Logger
import kotlin.math.roundToLong

private val VIDEO_ID = Regex("^[\\w-]{11}$")
private val CHANNEL_ID = Regex("^(UC[\\w-]{20,}|@[\\w.-]+)$")
private val PLAYLIST_ID = Regex("^[\\w-]{10,}$")
private const val SEARCH_RESULTS = 20
private const val COMMENT_LIMIT = 50
private val N_PARAM = Regex("""[?&]n=([^&]+)""")

/** On Android this lands in logcat under the tag NewPipeYouTube. */
private val LOG: Logger = Logger.getLogger("NewPipeYouTube")

/**
 * The language lists are asked for. YouTube swaps a title for its translation into the language
 * of the request, and has no way to ask for the original, so lists are asked for in Zulu, which
 * next to nobody translates into (PipePipe's trick). The video page needs none of this: its
 * title is always the original. Dates come back in Zulu too, so they're written out again here.
 */
private val ORIGINAL_TITLES = Localization("zu")

/**
 * YouTube through NewPipeExtractor, which tracks YouTube's changes the way yt-dlp does.
 * Everything that knows how YouTube works lives in this module, so it's fixed in one place.
 */
class NewPipeYouTube internal constructor(
    /** Whether the device decodes AV1 in hardware. Without it, nothing above 1080p is offered. */
    private val av1: Boolean,
    /** The device's YouTube sign-in, which stream lookups are made with (ADR 0005). */
    private val session: YouTubeSession,
    auth: YouTubeAuth = YouTubeAuth(),
    /** The JavaScript engine the `n` solver runs in. */
    js: JsRuntimeFactory,
    /** Where the solver keeps the player it prepared, so it's parsed once and not at each start. */
    solverDir: File,
    /** For /player, /next and the player script. */
    private val playerHttp: okhttp3.OkHttpClient,
) : YouTube {
    constructor(av1: Boolean, session: YouTubeSession, auth: YouTubeAuth = YouTubeAuth(), js: JsRuntimeFactory, solverDir: File) :
        this(av1, session, auth, js, solverDir, defaultPlayerHttp())

    private val players = SolverCache(solverDir)
    private val scripts = PlayerScripts(players, ::fetchText)
    private val tv = TvContext(auth, scripts)
    private val lookup = PlayerLookup(
        PlayerClients.ORDER,
        PlayerRequests(session, playerHttp).let { requests -> { client, id, info -> requests.fetch(client, id, info) } },
    )
    private val solver = NSolver(js, players, fetchPlayer = scripts::source)
    private val reports = ReportRequests(session, playerHttp)

    /** For what a caller doesn't wait for. */
    private val background = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    /**
     * [urls] as they can be downloaded: their `n` parameter unscrambled, and the signature added
     * to those with one in [ciphers], by the solver of the player they were made for.
     */
    private fun unscramble(urls: List<String>, ciphers: Map<String, Cipher>, playerUrl: String): Map<String, String> {
        val challenges = urls.mapNotNull { N_PARAM.find(it)?.groupValues?.get(1) }.distinct()
        val signatures = urls.mapNotNull { ciphers[it]?.s }.distinct()
        if (challenges.isEmpty() && signatures.isEmpty()) return urls.associateWith { it }
        Timing.log("unscramble: ${urls.size} urls, ${challenges.size} distinct n, ${signatures.size} signatures")
        val solved = try {
            solver.solve(playerUrl, challenges, signatures)
        } catch (e: SolverError) {
            throw YouTubeError("Couldn't unscramble YouTube's stream addresses.", e)
        }
        return urls.associateWith { url ->
            val fast = N_PARAM.find(url)?.let { m -> url.replaceRange(m.groups[1]!!.range, solved.n.getValue(m.groupValues[1])) } ?: url
            val cipher = ciphers[url] ?: return@associateWith fast
            "$fast&${cipher.parameter}=${URLEncoder.encode(solved.sig.getValue(cipher.s), "UTF-8")}"
        }
    }

    init {
        initialize()
    }

    override suspend fun search(query: String): List<Video> = Timing.timedSuspend("search (total)") { searchTimed(query) }

    private suspend fun searchTimed(query: String): List<Video> = extract {
        val handler = ServiceList.YouTube.searchQHFactory.fromQuery(
            query.take(200),
            listOf(YoutubeSearchQueryHandlerFactory.VIDEOS),
            "",
        )
        val extractor = ServiceList.YouTube.getSearchExtractor(handler).apply {
            forceLocalization(ORIGINAL_TITLES)
            Timing.timed("search fetchPage") { fetchPage() }
        }
        SearchInfo.getInfo(extractor).relatedItems.toVideos().take(SEARCH_RESULTS)
    }

    override suspend fun channel(id: String): ChannelPage = extract {
        if (!CHANNEL_ID.matches(id)) throw YouTubeError("Not a channel id.")
        val url = if (id.startsWith("@")) "https://www.youtube.com/$id" else "https://www.youtube.com/channel/$id"
        // The channel's first answer already holds its videos tab, so it's the one to ask in Zulu.
        val info = ChannelInfo.getInfo(ServiceList.YouTube.getChannelExtractor(url).apply {
            forceLocalization(ORIGINAL_TITLES)
            fetchPage()
        })
        val videosTab = info.tabs.firstOrNull { ChannelTabs.VIDEOS in it.contentFilters }
            ?: return@extract ChannelPage(id, info.name, emptyList())
        val extractor = ServiceList.YouTube.getChannelTabExtractor(videosTab).apply {
            forceLocalization(ORIGINAL_TITLES)
            fetchPage()
        }
        val tab = ChannelTabInfo.getInfo(extractor)
        ChannelPage(id, info.name, tab.relatedItems.toVideos(fallbackChannel = info.name, fallbackChannelId = channelIdOf(info.url)))
    }

    override suspend fun streams(videoId: String): Streams = Timing.timedSuspend("streams (total)") {
        try {
            streamsTimed(videoId)
        } finally {
            // A new player's script is held from the TV page for the solver: 2.5 MB to let go of
            // however this ends.
            scripts.drop()
        }
    }

    private suspend fun streamsTimed(videoId: String): Streams = extract {
        if (!VIDEO_ID.matches(videoId)) throw YouTubeError("Not a video id.")
        // /player has the streams but no title or channel for the signed-in TV client; /next has
        // them. It's asked at once, and nothing that plays the video waits for it.
        val next = background.async {
            try {
                Timing.timedSuspend("/next") { parseNext(nextRequests.fetch(videoId)) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                // Errors too: the screens await this, and nothing there expects it to fail.
                LOG.log(Level.WARNING, "Couldn't get the details of $videoId from /next: ${e.javaClass.simpleName}: ${e.message}")
                null
            }
        }
        // Read once: /player is asked with this player's timestamp, and its addresses are
        // unscrambled with the same player, even if YouTube has moved to another meanwhile.
        val page = Timing.timedSuspend("tv.get (total)") { tv.get() }
        val (client, info) = try {
            Timing.timedSuspend("lookup.firstPlayable (all clients)") { lookup.firstPlayable(videoId, page) }
        } catch (e: NoPlayableClient) {
            LOG.warning("No YouTube client played $videoId: ${e.failures.joinToString("; ")}")
            throw YouTubeError(e.message, e)
        }
        if (info.live) throw YouTubeError("Live streams aren't supported.")
        fun describe(from: NextDetails?) =
            mergeDetails(info.details, from, videoId).let { it.copy(title = cleanTitle(it.title)) }
        fun checked(details: VideoDetails) =
            details.also { if (it.title.isBlank()) LOG.warning("No title for $videoId from /player or /next") }

        val chosen = chooseVideoTracks(info.video, maxHeight = if (av1) 2160 else 1080)
        val audio = info.audio
        if (chosen.isEmpty() || audio == null) throw YouTubeError("No playable format for this video.")

        // The streams' `n` parameter is scrambled; unscrambled they download at full speed. Some
        // videos' addresses need their signature solved too.
        val solved = Timing.timedSuspend("unscramble (total)") {
            unscramble(chosen.map { it.url } + audio.url, info.ciphers, page.playerUrl)
        }
        fun fast(url: String) = solved.getValue(url)
        // Often /next has answered by now, and then nothing is left to arrive.
        val answered = next.isCompleted
        Streams(
            details = if (answered) checked(describe(next.await())) else describe(null),
            fullDetails = if (answered) null else background.async { checked(describe(next.await())) },
            video = chosen.map { it.copy(url = fast(it.url)) },
            audio = audio.copy(url = fast(audio.url)),
            headers = mapOf("User-Agent" to client.userAgent),
            tracking = info.tracking?.let { tracking ->
                // Without a length nothing gets recorded.
                val length = info.details?.durationSeconds?.takeIf { it > 0 } ?: return@let null
                Tracking(videoId, tracking.ei, tracking.vm, tracking.of, length, page.visitorData)
            },
        )
    }

    override suspend fun report(report: PlaybackReport) = withContext(Dispatchers.IO) { reports.send(report) }

    override suspend fun warmUp() = getReady(fresh = false)

    override suspend fun checkPlayer() = getReady(fresh = true)

    /**
     * Does ahead of a video what it would otherwise wait for: the TV page, and the player
     * loaded into the solver. A [fresh] look is the periodic one, which leaves the engine alone
     * unless the player is one it hasn't prepared. A video asked for meanwhile shares this
     * work: the page behind [TvContext]'s lock, the player on the solver's thread.
     */
    private suspend fun getReady(fresh: Boolean): Unit = withContext(Dispatchers.IO) {
        if (!session.signedIn.value) return@withContext
        try {
            val playerUrl = tv.get(fresh).playerUrl
            if (!fresh || !solver.isPrepared(playerUrl)) {
                Timing.timed("warm up: prepare the solver") { solver.prepare(playerUrl) }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            // Nobody asked for this: whatever failed is tried again when a video is opened.
            LOG.log(Level.WARNING, "Couldn't get ready to play: ${e.javaClass.simpleName}: ${e.message}")
        } finally {
            scripts.drop()
        }
    }

    override suspend fun comments(videoId: String): List<Comment> = extract {
        if (!VIDEO_ID.matches(videoId)) throw YouTubeError("Not a video id.")
        val info = CommentsInfo.getInfo(ServiceList.YouTube, "https://www.youtube.com/watch?v=$videoId")
        if (info.isCommentsDisabled) return@extract emptyList()
        info.relatedItems.filterIsInstance<CommentsInfoItem>().take(COMMENT_LIMIT).map {
            Comment(
                author = it.uploaderName.orEmpty(),
                text = plainText(it.commentText),
                `when` = it.textualUploadDate.orEmpty(),
                likes = it.likeCount.toLong().coerceAtLeast(0),
                pinned = it.isPinned,
            )
        }
    }

    override suspend fun playlist(id: String, limit: Int): YouTubePlaylist = extract {
        if (!PLAYLIST_ID.matches(id)) throw YouTubeError("Not a playlist id.")
        val url = "https://www.youtube.com/playlist?list=$id"
        val extractor = ServiceList.YouTube.getPlaylistExtractor(url).apply {
            forceLocalization(ORIGINAL_TITLES)
            fetchPage()
        }
        val info = PlaylistInfo.getInfo(extractor)
        val items = info.relatedItems.toMutableList()
        var page = info.nextPage
        while (page != null && items.size < limit) {
            val more = extractor.getPage(page)
            items += more.items
            page = if (more.hasNextPage()) more.nextPage else null
        }
        // A playlist keeps its Shorts: they play as regular videos.
        val videos = items.toVideos(allowShorts = true).distinctBy { it.id }.take(limit)
        YouTubePlaylist(cleanTitle(info.name), videos)
    }

    private fun fetchText(url: String): String {
        val request = okhttp3.Request.Builder().url(url).header("User-Agent", org.voltr.antisocial.core.TV_PAGE_USER_AGENT).build()
        return playerHttp.newCall(request).execute().use { response ->
            if (!response.isSuccessful) throw IOException("HTTP ${response.code}")
            response.body.string().also { Timing.log("fetchText ${url.substringBefore('?').takeLast(40)}: ${it.length} chars") }
        }
    }

    private val nextRequests by lazy { NextRequests(playerHttp) }

    private suspend fun <T> extract(block: suspend () -> T): T = withContext(Dispatchers.IO) {
        try {
            block()
        } catch (e: YouTubeError) {
            throw e
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            throw explain(e)
        } catch (e: LinkageError) {
            throw explain(e)
        }
    }

    /**
     * What the screen says for a failure, keeping the failure as its cause. The screen shows one
     * line; the whole failure goes to logcat (`adb logcat -s NewPipeYouTube`).
     */
    private fun explain(e: Throwable): YouTubeError {
        LOG.log(Level.WARNING, "YouTube request failed", e)
        val message = when (e) {
            is AgeRestrictedContentException -> "YouTube only shows this video to signed-in adults."
            is GeographicRestrictionException -> "This video isn't available in this country."
            is PrivateContentException -> "This video is private."
            is PaidContentException -> "This video is for paying members only."
            is ContentNotAvailableException -> "YouTube says this isn't available."
            is ReCaptchaException -> "YouTube is asking this connection to prove it's human. Try again later."
            // Named, because a DNS blocker (UnknownHostException) and a timeout need different fixes.
            is IOException -> "Can't reach YouTube (${e.javaClass.simpleName})."
            // A Java API this Android lacks: a bug to fix here, but no reason to crash the app.
            is LinkageError -> "This device is missing something the YouTube code needs (${e.javaClass.simpleName})."
            else -> "YouTube wouldn't give us this (${e.javaClass.simpleName})."
        }
        return YouTubeError(message, e)
    }

    companion object {
        private fun defaultPlayerHttp() = okhttp3.OkHttpClient.Builder()
            .connectTimeout(15, java.util.concurrent.TimeUnit.SECONDS)
            .readTimeout(60, java.util.concurrent.TimeUnit.SECONDS)
            .build()

        @Volatile private var initialized = false

        private fun initialize() {
            if (initialized) return
            synchronized(this) {
                if (initialized) return
                val locale = Locale.getDefault()
                NewPipe.init(
                    OkHttpDownloader(),
                    Localization(locale.language.ifEmpty { "en" }, locale.country.ifEmpty { null }),
                    ContentCountry(locale.country.ifEmpty { "US" }),
                )
                initialized = true
            }
        }
    }
}

/** "https://www.youtube.com/channel/UC…" -> "UC…" */
internal fun channelIdOf(url: String?): String? =
    url?.substringAfter("/channel/", "")?.substringBefore('/')?.substringBefore('?')?.takeIf { it.isNotEmpty() }

internal fun List<InfoItem>.toVideos(
    fallbackChannel: String? = null,
    fallbackChannelId: String? = null,
    allowShorts: Boolean = false,
): List<Video> =
    filterIsInstance<StreamInfoItem>()
        .filter { it.streamType == StreamType.VIDEO_STREAM || (allowShorts && it.streamType == StreamType.NONE) }
        .filter { allowShorts || (!it.isShortFormContent && !it.url.contains("/shorts/")) }
        .mapNotNull { item ->
            val id = videoIdOf(item.url) ?: return@mapNotNull null
            Video(
                id = id,
                title = cleanTitle(item.name),
                channel = item.uploaderName ?: fallbackChannel,
                channelId = channelIdOf(item.uploaderUrl) ?: fallbackChannelId,
                duration = item.duration.takeIf { it > 0 }?.toInt(),
                views = item.viewCount.takeIf { it >= 0 },
                uploaded = item.uploadDate?.let { runCatching { agoText(it.instant) }.getOrNull() }
                    ?: item.textualUploadDate?.let(::zuluAgoText),
            )
        }

/** The id in a watch?v= or /shorts/ URL. */
internal fun videoIdOf(url: String): String? {
    val id = if (url.contains("/shorts/")) url.substringAfter("/shorts/") else url.substringAfter("v=", "")
    return id.take(11).takeIf { VIDEO_ID.matches(it) }
}

/**
 * "3 weeks ago", from the moment YouTube's own "3 weeks ago" was read as. That moment is only
 * as exact as YouTube's words were, so this rounds the same way they did.
 */
internal fun agoText(then: Instant, now: Instant = Instant.now()): String {
    val minutes = Duration.between(then, now).toMinutes().coerceAtLeast(0)
    val days = minutes / (60 * 24)
    val (count, unit) = when {
        minutes < 1 -> return "just now"
        minutes < 60 -> minutes to "minute"
        days < 1 -> minutes / 60 to "hour"
        days < 7 -> days to "day"
        days < 28 -> days / 7 to "week"
        days < 350 -> (days / 30.4).roundToLong().coerceAtLeast(1) to "month"
        else -> (days / 365.0).roundToLong().coerceAtLeast(1) to "year"
    }
    return "$count $unit${if (count == 1L) "" else "s"} ago"
}

/** The Zulu words for each unit of time: the forms YouTube was seen to use, and PipePipe's list of them. */
private val ZULU_UNITS = mapOf(
    "second" to setOf("amasekhondi", "isekhondi", "emasekhondini", "umzuzwana", "imizuzwana", "emizuzwaneni"),
    "minute" to setOf("amaminithi", "iminithi", "emaminithini", "umzuzu", "imizuzu", "emizuzwini"),
    "hour" to setOf("amahora", "ihora", "emahoreni"),
    "day" to setOf("izinsuku", "usuku", "osukwini", "ezinsukwini"),
    "week" to setOf("amaviki", "iviki", "emavikini", "isonto", "amasonto", "emasontweni"),
    "month" to setOf("inyanga", "izinyanga", "ezinyangeni"),
    "year" to setOf("iminyaka", "unyaka", "eminyakeni"),
)
private val ZULU_WORD = Regex("""\p{L}+""")
private val NUMBER = Regex("""\d+""")

/**
 * "2 days ago" from YouTube's Zulu "ezinsukwini ezingu-2 ezedlule." NewPipeExtractor knows only
 * some of the Zulu forms, and leaves the date of anything worded another way empty. Null when
 * the words aren't a count of a known unit.
 */
internal fun zuluAgoText(words: String): String? {
    val count = NUMBER.find(words)?.value?.toLongOrNull() ?: return null
    val unit = ZULU_WORD.findAll(words.lowercase())
        .firstNotNullOfOrNull { word -> ZULU_UNITS.entries.firstOrNull { word.value in it.value }?.key }
        ?: return null
    return "$count $unit${if (count == 1L) "" else "s"} ago"
}

private fun isoDate(date: DateWrapper): String? =
    runCatching { date.instant.atZone(ZoneId.systemDefault()).toLocalDate().toString() }.getOrNull()

private val BREAK = Regex("""<br\s*/?>""", RegexOption.IGNORE_CASE)
private val ANCHOR = Regex("""<a\s[^>]*?href="([^"]*)"[^>]*>(.*?)</a>""", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))
private val TAG = Regex("""<[^>]+>""")
private val TIMESTAMP = Regex("""^(?:\d{1,2}:)?\d{1,2}:\d{2}$""")
private val ENTITY = Regex("""&(#x[0-9a-fA-F]+|#\d+|amp|lt|gt|quot|apos|nbsp);""")

/**
 * A description or comment as plain text. YouTube's HTML shortens links and wraps timestamps,
 * hashtags and mentions in links: links get their full address back, the rest keep their words,
 * so the app can make its own links of them.
 */
internal fun plainText(description: Description?): String {
    if (description == null) return ""
    if (description.type() != Description.Type.HTML) return description.content().orEmpty().trim()
    var text = description.content().orEmpty().replace(BREAK, "\n")
    text = ANCHOR.replace(text) { match ->
        val href = unescape(match.groupValues[1])
        val words = unescape(match.groupValues[2].replace(TAG, "")).trim()
        val keepWords = TIMESTAMP.matches(words) || words.startsWith("#") || words.startsWith("@") ||
            !href.startsWith("http")
        // Escaped again, since every entity is undone below.
        (if (keepWords) words else href).replace("&", "&amp;")
    }
    return unescape(text.replace(TAG, "")).trim()
}

private fun unescape(text: String): String = ENTITY.replace(text) { match ->
    when (val name = match.groupValues[1]) {
        "amp" -> "&"
        "lt" -> "<"
        "gt" -> ">"
        "quot" -> "\""
        "apos" -> "'"
        "nbsp" -> " "
        else -> {
            val code = if (name.startsWith("#x")) name.drop(2).toIntOrNull(16) else name.drop(1).toIntOrNull()
            code?.let { String(Character.toChars(it)) } ?: match.value
        }
    }
}

/** 10-bit AV1 and VP9 profile 2 are how YouTube serves HDR. */
internal fun isHdr(codecs: String): Boolean =
    (codecs.startsWith("av01") && codecs.split('.').getOrNull(3) == "10") || codecs.startsWith("vp09.02")
