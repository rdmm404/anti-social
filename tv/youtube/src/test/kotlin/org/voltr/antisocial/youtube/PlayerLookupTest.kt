package org.voltr.antisocial.youtube

import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import org.voltr.antisocial.core.NotSignedIn
import java.io.IOException
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

private fun json(text: String): JsonObject = Json.parseToJsonElement(text).jsonObject

private val PLAYS = json("""
{
  "playabilityStatus": {"status": "OK"},
  "videoDetails": {"videoId": "abcdefghijk", "title": "A title", "author": "Chan", "channelId": "UCxyz",
    "lengthSeconds": "61", "shortDescription": "About it", "viewCount": "1234", "isLive": false},
  "microformat": {"playerMicroformatRenderer": {"publishDate": "2024-03-05T10:00:00-07:00"}},
  "streamingData": {"adaptiveFormats": [
    {"itag": 137, "url": "https://rr1.googlevideo.com/v1", "mimeType": "video/mp4; codecs=\"avc1.640028\"",
      "bitrate": 4000000, "width": 1920, "height": 1080, "fps": 30,
      "initRange": {"start": "0", "end": "739"}, "indexRange": {"start": "740", "end": "1500"}},
    {"itag": 135, "url": "https://rr1.googlevideo.com/v2", "mimeType": "video/mp4; codecs=\"avc1.4d401f\"",
      "bitrate": 1000000, "width": 854, "height": 480, "fps": 30,
      "initRange": {"start": "0", "end": "700"}, "indexRange": {"start": "701", "end": "1400"}},
    {"itag": 248, "url": "https://rr1.googlevideo.com/vp9", "mimeType": "video/webm; codecs=\"vp9\"", "height": 1080},
    {"itag": 140, "url": "https://rr1.googlevideo.com/a1", "mimeType": "audio/mp4; codecs=\"mp4a.40.2\"",
      "bitrate": 130000, "averageBitrate": 128000, "audioSampleRate": "44100", "audioChannels": 2,
      "initRange": {"start": "0", "end": "631"}, "indexRange": {"start": "632", "end": "1000"},
      "audioTrack": {"id": "en.4", "audioIsDefault": true}},
    {"itag": 140, "url": "https://rr1.googlevideo.com/a-drc", "mimeType": "audio/mp4; codecs=\"mp4a.40.2\"",
      "bitrate": 130000, "isDrc": true, "initRange": {"start": "0", "end": "631"}, "indexRange": {"start": "632", "end": "1000"}},
    {"itag": 140, "url": "https://rr1.googlevideo.com/a-dub", "mimeType": "audio/mp4; codecs=\"mp4a.40.2\"",
      "bitrate": 999999, "initRange": {"start": "0", "end": "631"}, "indexRange": {"start": "632", "end": "1000"},
      "audioTrack": {"id": "es.4", "audioIsDefault": false}}
  ]}
}""")

private val BOT_CHECK = json("""
{"playabilityStatus": {"status": "LOGIN_REQUIRED", "reason": "Sign in to confirm you're not a bot"}}""")

/** OK, but the streams are only SABR: no plain URLs to play. */
private val NO_URLS = json("""
{"playabilityStatus": {"status": "OK"}, "videoDetails": {"videoId": "abcdefghijk", "title": "t"},
 "streamingData": {"serverAbrStreamingUrl": "https://sabr", "adaptiveFormats": [
   {"itag": 137, "signatureCipher": "s=abc&url=x", "mimeType": "video/mp4; codecs=\"avc1.640028\"", "height": 1080}]}}""")

private val A = PlayerClients.TV_SAMSUNG
private val B = PlayerClients.VISIONOS
private val C = PlayerClients.ANDROID_VR

class PlayerLookupTest {
    private fun lookup(vararg answers: Pair<PlayerClient, Any>): Pair<PlayerLookup, MutableList<String>> {
        val calls = mutableListOf<String>()
        val byClient = answers.toMap()
        return PlayerLookup(answers.map { it.first }) { client, _, _ ->
            calls += client.label
            when (val answer = byClient.getValue(client)) {
                is JsonObject -> answer
                is Throwable -> throw answer
                else -> error("bad canned answer")
            }
        } to calls
    }

    @Test
    fun `the first client that plays is used and the rest are not asked`() = runTest {
        val (lookup, calls) = lookup(A to PLAYS, B to PLAYS)
        assertEquals(A, lookup.firstPlayable("abcdefghijk", TvContext.Info("visitor==", 1)).client)
        assertEquals(listOf("TV_SAMSUNG"), calls)
    }

    @Test
    fun `first unplayable, second plays`() = runTest {
        val (lookup, calls) = lookup(A to BOT_CHECK, B to PLAYS, C to PLAYS)
        val played = lookup.firstPlayable("abcdefghijk", TvContext.Info("visitor==", 1))
        assertEquals(B, played.client)
        assertEquals(listOf("TV_SAMSUNG", "VISIONOS"), calls)
        assertEquals("A title", played.info.details?.title)
        // The next video starts at the client that worked, not at the one that failed.
        calls.clear()
        assertEquals(B, lookup.firstPlayable("abcdefghijk", TvContext.Info("visitor==", 1)).client)
        assertEquals(listOf("VISIONOS"), calls)
    }

    @Test
    fun `a client that says OK but gives nothing to play is skipped`() = runTest {
        val (lookup, _) = lookup(A to NO_URLS, B to PLAYS)
        assertEquals(B, lookup.firstPlayable("abcdefghijk", TvContext.Info("visitor==", 1)).client)
    }

    @Test
    fun `a client that fails to answer is skipped`() = runTest {
        val (lookup, _) = lookup(A to IOException("HTTP 500"), B to PLAYS)
        assertEquals(B, lookup.firstPlayable("abcdefghijk", TvContext.Info("visitor==", 1)).client)
    }

    @Test
    fun `none play`() = runTest {
        val (lookup, calls) = lookup(A to BOT_CHECK, B to NO_URLS, C to BOT_CHECK)
        val error = assertFailsWith<NoPlayableClient> { lookup.firstPlayable("abcdefghijk", TvContext.Info("visitor==", 1)) }
        assertEquals(listOf("TV_SAMSUNG", "VISIONOS", "ANDROID_VR"), calls)
        assertEquals("YouTube won't play this video: Sign in to confirm you're not a bot", error.message)
        assertEquals(3, error.failures.size)
        assertTrue(error.failures[0].startsWith("TV_SAMSUNG: LOGIN_REQUIRED"))
    }

    @Test
    fun `no answer from any client is a network problem`() = runTest {
        val (lookup, _) = lookup(A to IOException("timeout"), B to IOException("timeout"))
        assertFailsWith<IOException> { lookup.firstPlayable("abcdefghijk", TvContext.Info("visitor==", 1)) }
    }

    @Test
    fun `being signed out stops the loop`() = runTest {
        val (lookup, calls) = lookup(A to NotSignedIn(), B to PLAYS)
        assertFailsWith<NotSignedIn> { lookup.firstPlayable("abcdefghijk", TvContext.Info("visitor==", 1)) }
        assertEquals(listOf("TV_SAMSUNG"), calls)
    }
}

class ParsePlayerTest {
    @Test
    fun `details and tracks come out of the answer`() {
        val info = parsePlayer(PLAYS)
        assertTrue(info.playable)
        val details = info.details!!
        assertEquals("abcdefghijk", details.id)
        assertEquals("Chan", details.channel)
        assertEquals("UCxyz", details.channelId)
        assertEquals(61, details.durationSeconds)
        assertEquals(1234L, details.views)
        assertEquals("2024-03-05", details.uploaded)
        assertEquals("About it", details.description)
        // Only MP4 video with ranges: the webm is left out.
        assertEquals(listOf(1080, 480), info.video.map { it.height })
        val top = info.video.first()
        assertEquals("avc1.640028", top.codecs)
        assertEquals(0L..739L, top.init)
        assertEquals(740L..1500L, top.index)
    }

    @Test
    fun `audio is the original language without compression`() {
        val audio = parsePlayer(PLAYS).audio!!
        assertEquals("https://rr1.googlevideo.com/a1", audio.url)
        assertEquals(44100, audio.sampleRate)
        assertEquals(632L..1000L, audio.index)
    }

    @Test
    fun `a sabr-only answer, or a cipher without ranges, has nothing to play`() {
        val info = parsePlayer(NO_URLS)
        assertEquals("OK", info.status)
        assertTrue(!info.playable)
    }

    @Test
    fun `a ciphered format is read, with its signature left to solve`() {
        val info = parsePlayer(json("""
            {"playabilityStatus": {"status": "OK"}, "streamingData": {"adaptiveFormats": [
              {"mimeType": "video/mp4; codecs=\"avc1.640028\"", "height": 1080,
               "signatureCipher": "s=a%3Db%26c&sp=sig&url=https%3A%2F%2Fv.example%2Fv%3Fn%3Dx",
               "initRange": {"start": "0", "end": "1"}, "indexRange": {"start": "2", "end": "3"}},
              {"mimeType": "audio/mp4; codecs=\"mp4a.40.2\"", "signatureCipher": "s=q&url=https%3A%2F%2Fv.example%2Fa",
               "initRange": {"start": "0", "end": "1"}, "indexRange": {"start": "2", "end": "3"}}
            ]}}"""))
        assertTrue(info.playable)
        assertEquals("https://v.example/v?n=x", info.video.single().url)
        assertEquals(Cipher("a=b&c", "sig"), info.ciphers.getValue(info.video.single().url))
        assertEquals(Cipher("q", "signature"), info.ciphers.getValue(info.audio!!.url))
    }

    @Test
    fun `a bot check is not playable and keeps its reason`() {
        val info = parsePlayer(BOT_CHECK)
        assertEquals("LOGIN_REQUIRED", info.status)
        assertEquals("Sign in to confirm you're not a bot", info.reason)
    }
}

class PlayerBodyTest {
    @Test
    fun `the samsung request carries the tv fields`() {
        val body = PlayerRequests(
            session = org.voltr.antisocial.core.YouTubeSession(object : org.voltr.antisocial.core.LoginStore {
                override fun load() = null
                override fun save(login: org.voltr.antisocial.core.YouTubeLogin) = Unit
                override fun clear() = Unit
            }),
            http = okhttp3.OkHttpClient(),
        ).body(PlayerClients.TV_SAMSUNG, "abcdefghijk", TvContext.Info("visitor==", 20448))
        val client = body["context"]!!.jsonObject["client"]!!.jsonObject
        assertEquals("\"TVHTML5\"", client["clientName"].toString())
        assertEquals("\"5.20260707\"", client["clientVersion"].toString())
        assertEquals("\"Tizen\"", client["osName"].toString())
        assertEquals("\"UKS9800\"", client["deviceModel"].toString())
        assertEquals("\"visitor==\"", client["visitorData"].toString())
        assertEquals("20448", body["playbackContext"]!!.jsonObject["contentPlaybackContext"]!!.jsonObject["signatureTimestamp"].toString())
    }
}
