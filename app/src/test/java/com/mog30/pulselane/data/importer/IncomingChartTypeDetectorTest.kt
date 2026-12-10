package com.mog30.pulselane.data.importer

import org.junit.Assert.assertEquals
import org.junit.Test

class IncomingChartTypeDetectorTest {

    @Test
    fun detectsSupportedExtensionsCaseInsensitively() {
        assertEquals(ImportFileType.SCP, ImportFileTypeDetector.detectFromFileName("pack.scp"))
        assertEquals(ImportFileType.SCP, ImportFileTypeDetector.detectFromFileName("My.Pack.SCP"))
        assertEquals(ImportFileType.USC, ImportFileTypeDetector.detectFromFileName("chart.v2.usc"))
        assertEquals(ImportFileType.SUS, ImportFileTypeDetector.detectFromFileName("expert.SUS"))
    }

    @Test
    fun returnsUnknownForUnsupportedOrNullNames() {
        assertEquals(ImportFileType.UNKNOWN, ImportFileTypeDetector.detectFromFileName("song.mp3"))
        assertEquals(ImportFileType.UNKNOWN, ImportFileTypeDetector.detectFromFileName(""))
        assertEquals(ImportFileType.UNKNOWN, ImportFileTypeDetector.detectFromFileName(null))
    }
}
