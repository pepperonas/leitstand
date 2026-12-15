package io.celox.leitstand.ui.settings

import org.junit.Assert.assertEquals
import org.junit.Test

class UpdateStatusTest {

    @Test
    fun `what the status line says`() {
        assertEquals(UpdateStatus.Off, updateStatus(enabled = false, latestSeen = "v9.9.9", checkedAt = 5, installed = "0.3.0"))
        assertEquals(UpdateStatus.NeverChecked, updateStatus(true, null, 0, "0.3.0"))
        assertEquals(UpdateStatus.Available("9.9.9", 5), updateStatus(true, "v9.9.9", 5, "0.3.0"))
        assertEquals(UpdateStatus.Current(5), updateStatus(true, "v0.3.0", 5, "0.3.0"))
        // A pre-release out there is not "available".
        assertEquals(UpdateStatus.Current(5), updateStatus(true, "v9.9.9-rc.1", 5, "0.3.0"))
    }
}
