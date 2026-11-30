package com.fundamentalanalysis.app.data

import com.fundamentalanalysis.app.data.remote.dto.StockMetricsDto
import com.fundamentalanalysis.app.ui.components.surveillanceName
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** F&O and surveillance flags: read from the analytics part, absent for older datasets. */
class MarketFlagsTest {
    private fun decode(json: String) = DatasetFiles.json.decodeFromString(StockMetricsDto.serializer(), json).toDomain(null)

    @Test fun `flags are read from the analytics row`() {
        val m = decode("""{"symbol":"AAA","fno":true,"fnoExit":true,"surveillance":["ASM LT 1","IRP"]}""")
        assertEquals(true, m.fno)
        assertTrue(m.fnoExit)
        assertEquals(listOf("ASM LT 1", "IRP"), m.surveillance)
    }

    @Test fun `a dataset without flags leaves them unknown`() {
        val m = decode("""{"symbol":"AAA"}""")
        assertNull(m.fno)
        assertFalse(m.fnoExit)
        assertEquals(emptyList<String>(), m.surveillance)
    }

    @Test fun `surveillance tags are spelled out`() {
        assertEquals("Long-term additional surveillance (ASM), stage 1", surveillanceName("ASM LT 1"))
        assertEquals("Graded surveillance (GSM), stage 0", surveillanceName("GSM 0"))
        assertEquals("Insolvency resolution process (IRP)", surveillanceName("IRP"))
    }
}
