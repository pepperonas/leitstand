package io.celox.leitstand.ui.usage

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class QuotaFlowTest {
    @Test fun wavesPreserveAreaAndStayWithinBounds() {
        for (f in listOf(0f, .01f, .05f, .2f, .5f, .8f, .99f, 1f)) {
            for (time in 0..60) {
                val edges = (0 until 32).map { waveEdge(f, it / 32f, time.toFloat(), .036f) }
                assertTrue(edges.all { it in 0f..1f })
                assertEquals(f, edges.average().toFloat(), .00001f)
                assertEquals(f, waveEdge(f, .7f, time.toFloat(), 0f), 0f)
            }
        }
    }
}
