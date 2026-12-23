package com.tubeflow.app.fast

import android.content.Context
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.io.RandomAccessFile
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicReference

class PauseSignal : RuntimeException("Download paused")
class CancelSignal : RuntimeException("Download cancelled")

/**
 * Anti-throttle bounded-chunk parallel HTTP Range downloader with instant Pause/Resume (<50ms)
 * and direct bundled FFmpeg muxing/MP3 conversion without Python startup overhead.
 */
object ResumableDownloader {

    data class TransferMetrics(
        val bytesDownloaded: Long,
        val totalBytes: Long,
        val bytesPerSec: Long
    )

    private data class ProbeResult(
        val supportsRange: Boolean,
        val totalBytes: Long
    )

    private const val CONNECT_TIMEOUT_MS = 15_000
    private const val READ_TIMEOUT_MS = 20_000
    private const val MAX_CHUNK_RETRIES = 3
    private const val SPEED_INTERVAL_MS = 1_000L
    private const val EMIT_INTERVAL_MS = 350L

    /**
     * Downloads [streamUrl] into [destPartFile] using bounded HTTP Range chunks and parallel workers
     * to bypass YouTube's single-connection CDN throttling. Seamlessly falls back to single-stream
     * resume if Range isn't supported or when resuming a legacy v1.3.0 partial file.
     */
    fun downloadResumable(
        streamUrl: String,
        destPartFile: File,
        isAudio: Boolean = false,
        parallelConnections: Int = if (isAudio) 2 else 3,
        shouldPause: () -> Boolean,
        shouldCancel: () -> Boolean,
        onProgress: (TransferMetrics) -> Unit
    ) {
        destPartFile.parentFile?.mkdirs()
        if (shouldCancel()) throw CancelSignal()
        if (shouldPause()) throw PauseSignal()

        val checkpointFile = ChunkPlan.checkpointFileFor(destPartFile)
        val chunkSize = ChunkPlan.defaultChunkSize(isAudio)
        val safeThreads = parallelConnections.coerceIn(1, 6)

        // Preserve any legacy non-chunked partial file from v1.3.0 or earlier without restarting it
        if (destPartFile.exists() && destPartFile.length() > 0L && !checkpointFile.exists()) {
            downloadSingleStream(streamUrl, destPartFile, shouldPause, shouldCancel, onProgress)
            return
        }

        // Fast resume path: reuse saved totalBytes from checkpoint without an extra probe request
        val cachedTotalBytes = readTotalBytesFromCheckpoint(checkpointFile, chunkSize)
        val probe = if (cachedTotalBytes > 0L) {
            ProbeResult(supportsRange = true, totalBytes = cachedTotalBytes)
        } else {
            probeRangeSupport(streamUrl)
        }

        val useChunked = probe.supportsRange && probe.totalBytes > chunkSize
        if (!useChunked) {
            runCatching { checkpointFile.delete() }
            downloadSingleStream(streamUrl, destPartFile, shouldPause, shouldCancel, onProgress)
            return
        }

        val workerCount = if (ChunkPlan.shouldUseParallel(probe.totalBytes, isAudio, safeThreads)) {
            safeThreads
        } else {
            1
        }

        downloadChunkedParallel(
            streamUrl = streamUrl,
            destPartFile = destPartFile,
            checkpointFile = checkpointFile,
            totalBytes = probe.totalBytes,
            chunkSize = chunkSize,
            workerCount = workerCount,
            shouldPause = shouldPause,
            shouldCancel = shouldCancel,
            onProgress = onProgress
        )
    }

    private fun readTotalBytesFromCheckpoint(checkpointFile: File, expectedChunkSize: Long): Long {
        if (!checkpointFile.exists()) return -1L
        return runCatching {
            val parts = checkpointFile.readText().trim().split('|')
            if (parts.size < 3) return -1L
            val savedTotal = parts[0].toLongOrNull() ?: return -1L
            val savedChunk = parts[1].toLongOrNull() ?: return -1L
            if (savedTotal > 0L && savedChunk == expectedChunkSize) savedTotal else -1L
        }.getOrDefault(-1L)
    }

    private fun probeRangeSupport(streamUrl: String): ProbeResult {
        return runCatching {
            val conn = (URL(streamUrl).openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = CONNECT_TIMEOUT_MS
                readTimeout = READ_TIMEOUT_MS
                instanceFollowRedirects = true
                setRequestProperty("User-Agent", NewPipeDownloader.USER_AGENT)
                setRequestProperty("Accept", "*/*")
                setRequestProperty("Accept-Encoding", "identity")
                setRequestProperty("Range", "bytes=0-0")
                setRequestProperty("Connection", "close")
            }
            try {
                val code = conn.responseCode
                if (code == 206) {
                    val total = parseTotalFromContentRange(conn.getHeaderField("Content-Range")) ?: -1L
                    ProbeResult(supportsRange = total > 0L, totalBytes = total)
                } else {
                    val len = conn.contentLengthLong
                    ProbeResult(supportsRange = false, totalBytes = if (len > 0L) len else -1L)
                }
            } finally {
                conn.disconnect()
            }
        }.getOrElse {
            ProbeResult(supportsRange = false, totalBytes = -1L)
        }
    }

    private fun downloadChunkedParallel(
        streamUrl: String,
        destPartFile: File,
        checkpointFile: File,
        totalBytes: Long,
        chunkSize: Long,
        workerCount: Int,
        shouldPause: () -> Boolean,
        shouldCancel: () -> Boolean,
        onProgress: (TransferMetrics) -> Unit
    ) {
        val chunks = ChunkPlan.buildChunks(totalBytes, chunkSize)
        val completedIndices = ConcurrentHashMap.newKeySet<Int>()

        if (checkpointFile.exists() && destPartFile.exists()) {
            val saved = runCatching {
                ChunkPlan.decodeCompleted(checkpointFile.readText(), totalBytes, chunkSize)
            }.getOrDefault(emptySet())
            completedIndices.addAll(saved.filter { it in chunks.indices })
        }

        // Pre-allocate target file to exact length so parallel RandomAccessFile writes are disjoint
        if (!destPartFile.exists() || destPartFile.length() != totalBytes) {
            if (!destPartFile.exists() || destPartFile.length() == 0L || completedIndices.isEmpty()) {
                completedIndices.clear()
                RandomAccessFile(destPartFile, "rw").use { it.setLength(totalBytes) }
            }
        }

        val pendingQueue = ConcurrentLinkedQueue<ByteChunk>()
        var initialDoneBytes = 0L
        for (c in chunks) {
            if (completedIndices.contains(c.index)) {
                initialDoneBytes += c.size
            } else {
                pendingQueue.add(c)
            }
        }

        val saveLock = Any()
        fun persistCheckpoint() {
            synchronized(saveLock) {
                runCatching {
                    val tmp = File(checkpointFile.parentFile, "${checkpointFile.name}.tmp")
                    tmp.writeText(ChunkPlan.encodeCompleted(totalBytes, chunkSize, completedIndices))
                    if (!tmp.renameTo(checkpointFile)) {
                        checkpointFile.writeText(ChunkPlan.encodeCompleted(totalBytes, chunkSize, completedIndices))
                        tmp.delete()
                    }
                }
            }
        }

        if (pendingQueue.isEmpty()) {
            runCatching { checkpointFile.delete() }
            onProgress(TransferMetrics(totalBytes, totalBytes, 0L))
            return
        }

        persistCheckpoint()

        val downloadedAtomic = AtomicLong(initialDoneBytes)
        val speedWindowBytes = AtomicLong(0L)
        val progressLock = Any()
        var speedSampleStartMs = System.currentTimeMillis()
        var currentSpeedBps = 0L
        var lastEmitMs = 0L

        fun reportDelta(delta: Long, force: Boolean = false) {
            if (delta > 0L) {
                downloadedAtomic.addAndGet(delta)
                speedWindowBytes.addAndGet(delta)
            }
            val now = System.currentTimeMillis()
            var emitSnapshot: TransferMetrics? = null
            synchronized(progressLock) {
                val sampleElapsedMs = now - speedSampleStartMs
                if (sampleElapsedMs >= SPEED_INTERVAL_MS) {
                    val windowBytes = speedWindowBytes.getAndSet(0L)
                    val instantBps = (windowBytes * 1_000L) / sampleElapsedMs
                    currentSpeedBps = if (currentSpeedBps == 0L) {
                        instantBps
                    } else {
                        ((instantBps * 0.65) + (currentSpeedBps * 0.35)).toLong()
                    }
                    speedSampleStartMs = now
                }
                if (force || now - lastEmitMs >= EMIT_INTERVAL_MS) {
                    lastEmitMs = now
                    emitSnapshot = TransferMetrics(
                        bytesDownloaded = downloadedAtomic.get().coerceAtMost(totalBytes),
                        totalBytes = totalBytes,
                        bytesPerSec = currentSpeedBps
                    )
                }
            }
            emitSnapshot?.let(onProgress)
        }

        reportDelta(0L, force = true)

        val aborted = AtomicBoolean(false)
        val firstFailure = AtomicReference<Throwable?>(null)
        val executor = Executors.newFixedThreadPool(workerCount.coerceAtMost(pendingQueue.size))

        fun failWith(t: Throwable) {
            if (firstFailure.compareAndSet(null, t)) {
                aborted.set(true)
            }
        }

        try {
            val futures = (0 until workerCount.coerceAtMost(pendingQueue.size)).map {
                executor.submit {
                    val buffer = ByteArray(64 * 1024)
                    while (!aborted.get()) {
                        if (shouldCancel()) {
                            failWith(CancelSignal())
                            return@submit
                        }
                        if (shouldPause()) {
                            failWith(PauseSignal())
                            return@submit
                        }
                        val chunk = pendingQueue.poll() ?: return@submit
                        try {
                            downloadOneChunk(
                                streamUrl = streamUrl,
                                destPartFile = destPartFile,
                                chunk = chunk,
                                buffer = buffer,
                                aborted = aborted,
                                shouldPause = shouldPause,
                                shouldCancel = shouldCancel,
                                onBytes = { delta -> reportDelta(delta) }
                            )
                            completedIndices.add(chunk.index)
                            persistCheckpoint()
                        } catch (p: PauseSignal) {
                            persistCheckpoint()
                            failWith(p)
                            return@submit
                        } catch (c: CancelSignal) {
                            failWith(c)
                            return@submit
                        } catch (t: Throwable) {
                            failWith(t)
                            return@submit
                        }
                    }
                }
            }
            futures.forEach { f ->
                runCatching { f.get() }
            }
        } finally {
            executor.shutdownNow()
            runCatching { executor.awaitTermination(2L, TimeUnit.SECONDS) }
        }

        val err = firstFailure.get()
        if (err != null) {
            if (err is PauseSignal) persistCheckpoint()
            throw err
        }

        if (shouldCancel()) throw CancelSignal()
        if (shouldPause()) {
            persistCheckpoint()
            throw PauseSignal()
        }

        // Verify all chunks completed before cleaning checkpoint sidecar
        if (completedIndices.size < chunks.size) {
            persistCheckpoint()
            throw IOException("Incomplete chunked download (${completedIndices.size}/${chunks.size})")
        }
        runCatching { checkpointFile.delete() }
        onProgress(TransferMetrics(totalBytes, totalBytes, 0L))
    }

    private fun downloadOneChunk(
        streamUrl: String,
        destPartFile: File,
        chunk: ByteChunk,
        buffer: ByteArray,
        aborted: AtomicBoolean,
        shouldPause: () -> Boolean,
        shouldCancel: () -> Boolean,
        onBytes: (Long) -> Unit
    ) {
        var chunkWritten = 0L
        var lastError: IOException? = null

        for (attempt in 1..MAX_CHUNK_RETRIES) {
            if (aborted.get()) throw PauseSignal()
            if (shouldCancel()) throw CancelSignal()
            if (shouldPause()) throw PauseSignal()

            val rangeStart = chunk.start + chunkWritten
            if (rangeStart > chunk.end) return

            var attemptRead = 0L
            val conn = (URL(streamUrl).openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = CONNECT_TIMEOUT_MS
                readTimeout = READ_TIMEOUT_MS
                instanceFollowRedirects = true
                setRequestProperty("User-Agent", NewPipeDownloader.USER_AGENT)
                setRequestProperty("Accept", "*/*")
                setRequestProperty("Accept-Encoding", "identity")
                setRequestProperty("Range", "bytes=$rangeStart-${chunk.end}")
                setRequestProperty("Connection", "close")
            }

            try {
                val code = conn.responseCode
                if (code == 403 || code == 410 || code == 404) {
                    throw IOException("HTTP $code ${conn.responseMessage.orEmpty()}")
                }
                if (code != 206) {
                    throw IOException("HTTP $code (expected 206 for range $rangeStart-${chunk.end})")
                }

                conn.inputStream.use { input ->
                    RandomAccessFile(destPartFile, "rw").use { raf ->
                        raf.seek(rangeStart)
                        while (chunkWritten < chunk.size) {
                            if (shouldCancel()) throw CancelSignal()
                            if (shouldPause() || aborted.get()) throw PauseSignal()

                            val remaining = (chunk.size - chunkWritten).coerceAtMost(buffer.size.toLong()).toInt()
                            val read = input.read(buffer, 0, remaining)
                            if (read == -1) break
                            raf.write(buffer, 0, read)
                            chunkWritten += read
                            attemptRead += read
                            onBytes(read.toLong())
                        }
                    }
                }

                if (chunkWritten >= chunk.size) return
                lastError = IOException("Short chunk read ($chunkWritten/${chunk.size})")
            } catch (p: PauseSignal) {
                // Roll back partially written progress inside this incomplete chunk from meter on pause
                if (attemptRead > 0L) onBytes(-attemptRead)
                throw p
            } catch (c: CancelSignal) {
                throw c
            } catch (e: IOException) {
                val msg = e.message.orEmpty()
                if (msg.contains("HTTP 403") || msg.contains("HTTP 410") || msg.contains("HTTP 404")) {
                    if (attemptRead > 0L) onBytes(-attemptRead)
                    throw e
                }
                lastError = e
                if (attempt < MAX_CHUNK_RETRIES) {
                    Thread.sleep(300L * attempt)
                }
            } finally {
                conn.disconnect()
            }
        }

        // Subtract any partial un-checkpointed bytes from the UI total before propagating failure
        if (chunkWritten in 1 until chunk.size) {
            onBytes(-chunkWritten)
        }
        throw (lastError ?: IOException("Chunk ${chunk.index} failed after $MAX_CHUNK_RETRIES retries"))
    }

    private fun downloadSingleStream(
        streamUrl: String,
        destPartFile: File,
        shouldPause: () -> Boolean,
        shouldCancel: () -> Boolean,
        onProgress: (TransferMetrics) -> Unit
    ) {
        var existingBytes = if (destPartFile.exists()) destPartFile.length() else 0L

        val conn = (URL(streamUrl).openConnection() as HttpURLConnection).apply {
            requestMethod = "GET"
            connectTimeout = CONNECT_TIMEOUT_MS
            readTimeout = READ_TIMEOUT_MS
            instanceFollowRedirects = true
            setRequestProperty("User-Agent", NewPipeDownloader.USER_AGENT)
            setRequestProperty("Accept", "*/*")
            setRequestProperty("Accept-Encoding", "identity")
            if (existingBytes > 0L) {
                setRequestProperty("Range", "bytes=$existingBytes-")
            }
        }

        try {
            val code = conn.responseCode
            if (code == 416 && existingBytes > 0L) {
                onProgress(TransferMetrics(existingBytes, existingBytes, 0L))
                return
            }
            if (code !in 200..299) {
                throw IOException("HTTP $code ${conn.responseMessage.orEmpty()}")
            }

            val append = (code == 206 && existingBytes > 0L)
            if (!append) existingBytes = 0L

            val contentLength = conn.contentLengthLong
            val totalBytes = when {
                append && contentLength > 0L -> existingBytes + contentLength
                !append && contentLength > 0L -> contentLength
                else -> parseTotalFromContentRange(conn.getHeaderField("Content-Range")) ?: -1L
            }

            var downloaded = existingBytes
            var speedSampleStartMs = System.currentTimeMillis()
            var speedSampleBytes = 0L
            var currentSpeedBps = 0L
            var lastEmitMs = 0L

            val buffer = ByteArray(64 * 1024)
            conn.inputStream.use { input ->
                FileOutputStream(destPartFile, append).use { out ->
                    while (true) {
                        if (shouldCancel()) {
                            out.flush()
                            throw CancelSignal()
                        }
                        if (shouldPause()) {
                            out.flush()
                            throw PauseSignal()
                        }

                        val read = input.read(buffer)
                        if (read == -1) break
                        out.write(buffer, 0, read)
                        downloaded += read
                        speedSampleBytes += read

                        val now = System.currentTimeMillis()
                        val sampleElapsedMs = now - speedSampleStartMs
                        if (sampleElapsedMs >= SPEED_INTERVAL_MS) {
                            val instantBps = (speedSampleBytes * 1_000L) / sampleElapsedMs
                            currentSpeedBps = if (currentSpeedBps == 0L) {
                                instantBps
                            } else {
                                ((instantBps * 0.65) + (currentSpeedBps * 0.35)).toLong()
                            }
                            speedSampleStartMs = now
                            speedSampleBytes = 0L
                        }

                        if (now - lastEmitMs >= EMIT_INTERVAL_MS) {
                            lastEmitMs = now
                            onProgress(TransferMetrics(downloaded, totalBytes, currentSpeedBps))
                        }
                    }
                    out.flush()
                }
            }

            onProgress(TransferMetrics(downloaded, if (totalBytes > 0) totalBytes else downloaded, 0L))
        } finally {
            conn.disconnect()
        }
    }

    /**
     * Runs bundled libffmpeg.so directly via ProcessBuilder (zero Python startup!).
     * Matches the exact LD_LIBRARY_PATH configured by youtubedl-android.
     */
    fun muxVideoAndAudio(
        context: Context,
        videoFile: File,
        audioFile: File,
        outputFile: File
    ) {
        val args = listOf(
            "-y",
            "-i", videoFile.absolutePath,
            "-i", audioFile.absolutePath,
            "-c:v", "copy",
            "-c:a", "aac",
            "-shortest",
            "-movflags", "+faststart",
            outputFile.absolutePath
        )
        val copyArgs = listOf(
            "-y",
            "-i", videoFile.absolutePath,
            "-i", audioFile.absolutePath,
            "-c", "copy",
            "-movflags", "+faststart",
            outputFile.absolutePath
        )
        val ok = runCatching { runFfmpeg(context, copyArgs) }.isSuccess
        if (!ok || !outputFile.exists() || outputFile.length() == 0L) {
            runCatching { outputFile.delete() }
            runFfmpeg(context, args)
        }
    }

    fun convertToMp3(
        context: Context,
        audioFile: File,
        outputMp3: File,
        bitrate: String
    ) {
        val safeBitrate = bitrate.ifBlank { "320k" }.lowercase()
        val args = listOf(
            "-y",
            "-i", audioFile.absolutePath,
            "-vn",
            "-c:a", "libmp3lame",
            "-b:a", safeBitrate,
            outputMp3.absolutePath
        )
        runFfmpeg(context, args)
    }

    private fun runFfmpeg(context: Context, args: List<String>) {
        val bin = File(context.applicationInfo.nativeLibraryDir, "libffmpeg.so")
        if (!bin.exists()) {
            throw IOException("FFmpeg binary not found in nativeLibraryDir")
        }
        val baseDir = File(context.noBackupFilesDir, "youtubedl-android/packages")
        val ffmpegLib = File(baseDir, "ffmpeg/usr/lib").absolutePath
        val pythonLib = File(baseDir, "python/usr/lib").absolutePath

        val cmd = ArrayList<String>(args.size + 1)
        cmd.add(bin.absolutePath)
        cmd.addAll(args)

        val pb = ProcessBuilder(cmd).apply {
            redirectErrorStream(true)
            val env = environment()
            val existing = env["LD_LIBRARY_PATH"].orEmpty()
            env["LD_LIBRARY_PATH"] = listOf(ffmpegLib, pythonLib, existing)
                .filter { it.isNotBlank() }
                .joinToString(":")
        }

        val proc = pb.start()
        val log = proc.inputStream.bufferedReader().use { it.readText() }
        val exit = proc.waitFor()
        if (exit != 0) {
            val tail = log.lineSequence().lastOrNull { it.isNotBlank() } ?: "FFmpeg exit $exit"
            throw IOException(tail.take(220))
        }
    }

    private fun parseTotalFromContentRange(header: String?): Long? {
        if (header.isNullOrBlank()) return null
        val slash = header.lastIndexOf('/')
        if (slash < 0 || slash == header.lastIndex) return null
        return header.substring(slash + 1).trim().toLongOrNull()
    }
}
