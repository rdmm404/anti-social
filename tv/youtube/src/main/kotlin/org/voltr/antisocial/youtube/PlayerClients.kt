package org.voltr.antisocial.youtube

/*
 * The clients that ask YouTube's /player for a video's streams, and their order. Copied from
 * SmartTube's MediaServiceCore: service/internal/FormatInfoWrapper.kt (the order),
 * innertube/utils/Constants.kt (the fields). Resync them when a client stops working
 * (docs/plans/youtube-sign-in.md).
 *
 * Copyright (c) 2020-present yuliskov. MIT License:
 * https://github.com/yuliskov/MediaServiceCore/blob/master/LICENSE
 */

/** One way of asking /player. Only clients that answer without a PoToken are here. */
internal data class PlayerClient(
    /** For logs: SmartTube's name for it. */
    val label: String,
    /** `clientName`. */
    val name: String,
    /** The number for the `X-YouTube-Client-Name` header. */
    val nameId: String,
    val version: String,
    val userAgent: String,
    val osName: String? = null,
    val osVersion: String? = null,
    val deviceMake: String? = null,
    val deviceModel: String? = null,
    val androidSdkVersion: Int? = null,
    val referer: String? = null,
)

internal object PlayerClients {
    /**
     * Signed in, 15 of 15 from a bot-checked IP on 2026-12-19: plain stream URLs, no PoToken and
     * no SABR. SmartTube lists it second, behind TV, because it makes TV's PoToken.
     */
    val TV_SAMSUNG = PlayerClient(
        label = "TV_SAMSUNG",
        name = "TVHTML5",
        nameId = "7",
        version = "5.20260707",
        userAgent = "Mozilla/5.0 (SMART-TV; Linux; Tizen 2.4.0) AppleWebKit/538.1 (KHTML, like Gecko) Version/2.4.0 TV Safari/538.1",
        osName = "Tizen",
        osVersion = "2.4.0",
        deviceMake = "Samsung",
        deviceModel = "UKS9800",
        referer = "https://www.youtube.com/tv",
    )

    val VISIONOS = PlayerClient(
        label = "VISIONOS",
        name = "VISIONOS",
        nameId = "101",
        version = "1.02",
        userAgent = "Mozilla/5.0 (Macintosh; Intel Mac OS X 15_7_3) AppleWebKit/605.1.15 (KHTML, like Gecko) Version/26.0 Safari/605.1.15",
        osName = "visionOS",
        osVersion = "26.5.23O471",
        deviceMake = "Apple",
        deviceModel = "RealityDevice17,1",
    )

    // "Made for kids" videos aren't available with this client. A version above 1.65 may get SABR only.
    val ANDROID_VR = PlayerClient(
        label = "ANDROID_VR",
        name = "ANDROID_VR",
        nameId = "28",
        version = "1.65.10",
        userAgent = "com.google.android.apps.youtube.vr.oculus/1.65.10 (Linux; U; Android 12L; eureka-user Build/SQ3A.220605.009.A1) gzip",
        osName = "Android",
        osVersion = "12",
        deviceMake = "Oculus",
        deviceModel = "Quest 3",
        androidSdkVersion = 32,
    )

    /**
     * SmartTube's order, less what needs a PoToken:
     * - TV (`TVHTML5` 7.x, Fire TV user agent) and TV_DOWNGRADED (`TVHTML5` 5.x, old Cobalt):
     *   signed in they answer "The page needs to be reloaded", because they need a TV PoToken
     *   from BotGuard (2026-12-19). SmartTube makes one; we don't.
     * - WEB, WEB_EMBEDDED, WEB_SAFARI, MWEB, IOS, GEO: need a web or GVS PoToken for the streams.
     */
    val ORDER = listOf(TV_SAMSUNG, VISIONOS, ANDROID_VR)
}
