package com.tubeflow.app.fast

import org.schabi.newpipe.extractor.downloader.Downloader
import org.schabi.newpipe.extractor.downloader.Request
import org.schabi.newpipe.extractor.downloader.Response
import org.schabi.newpipe.extractor.exceptions.ReCaptchaException
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL

/**
 * Lightweight zero-dependency HttpURLConnection implementation of NewPipeExtractor's Downloader.
 * Avoids OkHttp version conflicts while delivering fast native extraction.
 */
class NewPipeDownloader : Downloader() {

    @Throws(IOException::class, ReCaptchaException::class)
    override fun execute(request: Request): Response {
        val url = request.url()
        val method = request.httpMethod()
        val headers = request.headers()
        val body = request.dataToSend()

        val conn = (URL(url).openConnection() as HttpURLConnection).apply {
            requestMethod = method
            connectTimeout = 12_000
            readTimeout = 15_000
            instanceFollowRedirects = true
            setRequestProperty("User-Agent", USER_AGENT)
            setRequestProperty("Accept-Language", "en-US,en;q=0.9")

            headers.forEach { (key, values) ->
                if (values.isNotEmpty()) {
                    setRequestProperty(key, values.joinToString(", "))
                }
            }
            if (body != null && body.isNotEmpty()) {
                doOutput = true
                setFixedLengthStreamingMode(body.size)
            }
        }

        return try {
            if (body != null && body.isNotEmpty()) {
                conn.outputStream.use { it.write(body) }
            }

            val code = conn.responseCode
            val message = conn.responseMessage ?: ""
            if (code == 429) {
                throw ReCaptchaException("reCaptcha Challenge requested", url)
            }

            val stream = if (code in 200..299) conn.inputStream else conn.errorStream
            val responseBody = stream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }.orEmpty()

            val responseHeaders = mutableMapOf<String, List<String>>()
            conn.headerFields.forEach { (k, v) ->
                if (k != null && v != null) responseHeaders[k] = v
            }

            Response(code, message, responseHeaders, responseBody, conn.url.toString())
        } finally {
            conn.disconnect()
        }
    }

    companion object {
        const val USER_AGENT =
            "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36"
    }
}
