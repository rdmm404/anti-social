package org.voltr.antisocial.youtube

import okhttp3.OkHttpClient
import okhttp3.RequestBody.Companion.toRequestBody
import org.schabi.newpipe.extractor.downloader.Downloader
import org.schabi.newpipe.extractor.downloader.Request
import org.schabi.newpipe.extractor.downloader.Response
import org.schabi.newpipe.extractor.exceptions.ReCaptchaException
import java.util.concurrent.TimeUnit

/** How NewPipeExtractor reaches YouTube. */
internal class OkHttpDownloader(
    private val client: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(30, TimeUnit.SECONDS)
        .build(),
) : Downloader() {
    override fun execute(request: Request): Response {
        val body = request.dataToSend()?.toRequestBody()
        val builder = okhttp3.Request.Builder()
            .url(request.url())
            .method(request.httpMethod(), body)
            .header("User-Agent", USER_AGENT)
        request.headers().forEach { (name, values) ->
            builder.removeHeader(name)
            values.forEach { builder.addHeader(name, it) }
        }
        val started = System.nanoTime()
        client.newCall(builder.build()).execute().use { response ->
            val headersMs = (System.nanoTime() - started) / 1_000_000
            if (response.code == 429) {
                throw ReCaptchaException("YouTube is asking for a captcha", request.url())
            }
            val text = response.body.string()
            Timing.log("newpipe ${request.httpMethod()} ${java.net.URI(request.url()).path}: headers $headersMs ms, " +
                "body ${(System.nanoTime() - started) / 1_000_000} ms, ${text.length} chars")
            return Response(
                response.code,
                response.message,
                response.headers.toMultimap(),
                text,
                response.request.url.toString(),
            )
        }
    }

    private companion object {
        // What NewPipe sends: a desktop Firefox, which YouTube's web pages expect.
        const val USER_AGENT = "Mozilla/5.0 (Windows NT 10.0; Win64; x64; rv:140.0) Gecko/20100101 Firefox/140.0"
    }
}
