package com.tubeflow.app

import com.tubeflow.app.download.DownloadState
import com.tubeflow.app.download.ProgressParser
import org.junit.Assert.assertEquals
import org.junit.Test

class ProgressParserTest {

    @Test
    fun parsesStandardYtDlpDownloadLine() {
        val line = "[download]  68.4% of  342.10MiB at   14.80MiB/s ETA 00:18"
        val p = ProgressParser.parseLine(line)
        assertEquals(68.4f, p.percent ?: -1f, 0.01f)
        assertEquals("342.10MiB", p.totalSize)
        assertEquals("14.80MiB/s", p.speed)
        assertEquals("00:18", p.eta)
        assertEquals(DownloadState.DOWNLOADING, p.stage)
    }

    @Test
    fun parsesMergerStageLine() {
        val p = ProgressParser.parseLine("[Merger] Merging formats into \"video.mp4\"")
        assertEquals(DownloadState.MERGING, p.stage)
        assertEquals("Merging with FFmpeg", p.stageLabel)
    }

    @Test
    fun parsesExtractAudioStageLine() {
        val p = ProgressParser.parseLine("[ExtractAudio] Destination: song.mp3")
        assertEquals(DownloadState.MERGING, p.stage)
        assertEquals("Converting to MP3", p.stageLabel)
    }

    @Test
    fun formatsEtaProperly() {
        assertEquals("01:05", ProgressParser.formatEta(65))
        assertEquals("1:02:03", ProgressParser.formatEta(3723))
    }
}
