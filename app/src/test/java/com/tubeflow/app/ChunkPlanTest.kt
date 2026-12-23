package com.tubeflow.app.fast

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ChunkPlanTest {

    @Test
    fun buildChunksCoversEntireFileWithoutGapsOrOverlaps() {
        val total = 5L * 1024L * 1024L + 123L
        val chunkSize = ChunkPlan.VIDEO_CHUNK_BYTES
        val chunks = ChunkPlan.buildChunks(total, chunkSize)

        assertEquals(3, chunks.size)
        assertEquals(0L, chunks[0].start)
        assertEquals(chunkSize - 1L, chunks[0].end)
        assertEquals(chunkSize, chunks[1].start)
        assertEquals(2L * chunkSize - 1L, chunks[1].end)
        assertEquals(2L * chunkSize, chunks[2].start)
        assertEquals(total - 1L, chunks[2].end)
        assertEquals(total, chunks.sumOf { it.size })
    }

    @Test
    fun checkpointRoundtripMatchesExactTotalAndChunkSize() {
        val encoded = ChunkPlan.encodeCompleted(10_000_000L, ChunkPlan.AUDIO_CHUNK_BYTES, listOf(4, 1, 2, 1))
        val decoded = ChunkPlan.decodeCompleted(encoded, 10_000_000L, ChunkPlan.AUDIO_CHUNK_BYTES)
        assertEquals(setOf(1, 2, 4), decoded)

        // Mismatched total or chunk size must invalidate stale checkpoints safely
        assertTrue(ChunkPlan.decodeCompleted(encoded, 9_000_000L, ChunkPlan.AUDIO_CHUNK_BYTES).isEmpty())
        assertTrue(ChunkPlan.decodeCompleted(encoded, 10_000_000L, ChunkPlan.VIDEO_CHUNK_BYTES).isEmpty())
    }

    @Test
    fun parallelThresholdsRespectMediaTypeAndThreadCount() {
        assertFalse(ChunkPlan.shouldUseParallel(2L * 1024L * 1024L, isAudio = false, threads = 3))
        assertTrue(ChunkPlan.shouldUseParallel(4L * 1024L * 1024L, isAudio = false, threads = 3))
        assertTrue(ChunkPlan.shouldUseParallel(1L * 1024L * 1024L, isAudio = true, threads = 2))
        assertFalse(ChunkPlan.shouldUseParallel(10L * 1024L * 1024L, isAudio = false, threads = 1))
    }
}
