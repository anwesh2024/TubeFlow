package com.tubeflow.app.fast

import java.io.File

data class ByteChunk(
    val index: Int,
    val start: Long,
    val end: Long
) {
    val size: Long get() = (end - start) + 1L
}

/**
 * Pure-Kotlin chunk planner and checkpoint codec for bounded parallel HTTP Range downloads.
 * Zero Android dependencies so it can be thoroughly verified via JUnit.
 */
object ChunkPlan {
    const val VIDEO_CHUNK_BYTES: Long = 2L * 1024L * 1024L   // 2 MB
    const val AUDIO_CHUNK_BYTES: Long = 512L * 1024L         // 512 KB
    const val MIN_VIDEO_PARALLEL_BYTES: Long = 4L * 1024L * 1024L
    const val MIN_AUDIO_PARALLEL_BYTES: Long = 1L * 1024L * 1024L

    fun defaultChunkSize(isAudio: Boolean): Long =
        if (isAudio) AUDIO_CHUNK_BYTES else VIDEO_CHUNK_BYTES

    fun shouldUseParallel(totalBytes: Long, isAudio: Boolean, threads: Int): Boolean {
        if (threads <= 1 || totalBytes <= 0L) return false
        val threshold = if (isAudio) MIN_AUDIO_PARALLEL_BYTES else MIN_VIDEO_PARALLEL_BYTES
        return totalBytes >= threshold
    }

    fun buildChunks(totalBytes: Long, chunkSizeBytes: Long): List<ByteChunk> {
        if (totalBytes <= 0L || chunkSizeBytes <= 0L) return emptyList()
        val result = ArrayList<ByteChunk>()
        var offset = 0L
        var idx = 0
        while (offset < totalBytes) {
            val end = minOf(offset + chunkSizeBytes - 1L, totalBytes - 1L)
            result.add(ByteChunk(idx, offset, end))
            offset = end + 1L
            idx++
        }
        return result
    }

    fun encodeCompleted(totalBytes: Long, chunkSizeBytes: Long, completed: Collection<Int>): String {
        val sorted = completed.distinct().sorted()
        return "$totalBytes|$chunkSizeBytes|${sorted.joinToString(",")}"
    }

    fun decodeCompleted(raw: String, expectedTotalBytes: Long, expectedChunkSize: Long): Set<Int> {
        val parts = raw.trim().split('|')
        if (parts.size < 3) return emptySet()
        val savedTotal = parts[0].toLongOrNull() ?: return emptySet()
        val savedChunk = parts[1].toLongOrNull() ?: return emptySet()
        if (savedTotal != expectedTotalBytes || savedChunk != expectedChunkSize) return emptySet()
        if (parts[2].isBlank()) return emptySet()
        return parts[2].split(',')
            .mapNotNull { it.trim().toIntOrNull() }
            .filter { it >= 0 }
            .toSet()
    }

    fun checkpointFileFor(partFile: File): File = File(partFile.parentFile, "${partFile.name}.chunks")
}
