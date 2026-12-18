package io.celox.leitstand.ssh

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class HostResourcesTest {

    @Test
    fun parsesDarwinSnapshotAndApfsDiskOccupancy() {
        val raw = """
            OS	Darwin	arm64
            NOW	1797332293
            CORES	10
            MEMTOTAL	17179869184
            LOAD	{ 3.49 4.51 5.02 }
            BOOT	{ sec = 1797285102, usec = 122894 } Mon Dec 14 22:51:42 2026
            VM	Mach Virtual Memory Statistics: (page size of 16384 bytes)
            VM	Pages active:                                 197228.
            VM	Pages wired down:                             217926.
            VM	Pages occupied by compressor:                 184846.
            DF	/dev/disk3s5   482797652 200000000  282797652    42%    /System/Volumes/Data
            CPUSUM	284.0
            TOP	190.0	com.apple.Virtualization.VirtualMachine
            TOP	64.0	agy
            TOP	30.0	claude
        """.trimIndent()

        val snap = HostResources.parse(raw)
        assertNotNull(snap)
        snap!!
        assertEquals("macOS · arm64", snap.osLabel)
        assertEquals(10, snap.cores)
        assertEquals(28.4f, snap.cpuPercent, 0.1f)
        // (197228 + 217926 + 184846) * 16384 = 600_000 * 16384 = 9_830_400_000
        assertEquals(9_830_400_000L, snap.ramUsedBytes)
        assertEquals(17_179_869_184L, snap.ramTotalBytes)
        assertEquals(57.2f, snap.ramPercent, 0.2f)
        assertEquals(41.4f, snap.diskPercent, 0.2f)
        assertEquals(47_191L, snap.uptimeSeconds)
        assertEquals("13h 6m", HostResources.formatUptime(snap.uptimeSeconds!!))
        assertEquals(3.49f, snap.loadAvg!!.first, 0.01f)
        assertEquals(listOf("VirtualMachine", "agy", "claude"), snap.topProcesses.map { it.name })
        assertEquals(19.0f, snap.topProcesses.first().cpuPercent, 0.1f)
    }

    @Test
    fun parsesLinuxProcStatDeltaAndMemAvailable() {
        val sample1 = """
            OS	Linux	x86_64
            CORES	8
            LOAD	1.20 0.85 0.60 2/412 9981
            UPTIME	176400.42 999999.00
            STAT	cpu  1000 0 500 8500 0 0 0 0 0 0
            MEM	MemTotal:       32768000 kB
            MEM	MemAvailable:   12288000 kB
            DF	/dev/nvme0n1p2  104857600 41943040 62914560 40% /
            CPUSUM	120.0
            TOP	80.0	/usr/bin/codex
        """.trimIndent()
        val first = HostResources.parse(sample1)!!
        assertEquals("Linux · x86_64", first.osLabel)
        assertEquals(15.0f, first.cpuPercent, 0.1f) // initial ps fallback: 120 / 8 = 15%
        assertEquals(62.5f, first.ramPercent, 0.1f) // (32768000 - 12288000) / 32768000
        assertEquals("2d 1h", HostResources.formatUptime(first.uptimeSeconds!!))

        val sample2 = sample1.replace(
            "STAT\tcpu  1000 0 500 8500 0 0 0 0 0 0",
            "STAT\tcpu  1600 0 700 8700 0 0 0 0 0 0", // +800 busy out of +1000 total = 80%
        )
        val second = HostResources.parse(sample2, first.linuxTicks)!!
        assertEquals(80.0f, second.cpuPercent, 0.1f)
    }

    @Test
    fun emptyOrUnrecognizedOutputReturnsNullAndHistoryCapsAtThirty() {
        assertNull(HostResources.parse(""))
        assertNull(HostResources.parse("hello world"))

        val base = HostResourceSnapshot(
            os = "Darwin", arch = "arm64", cores = 8, cpuPercent = 10f,
            ramUsedBytes = 8L shl 30, ramTotalBytes = 16L shl 30,
            diskUsedBytes = 100L shl 30, diskTotalBytes = 250L shl 30,
            loadAvg = null, uptimeSeconds = 120L, topProcesses = emptyList(),
        )
        var live: HostTelemetryState.Live? = null
        for (i in 1..40) {
            live = HostResources.advance(live, base.copy(cpuPercent = i.toFloat()))
        }
        assertEquals(HostResources.HISTORY_POINTS, live!!.cpuHistory.size)
        assertEquals(11f, live.cpuHistory.first(), 0.01f)
        assertEquals(40f, live.cpuHistory.last(), 0.01f)
        assertTrue(HostResources.formatBytes(16L shl 30).contains("16.0 GB"))
    }

    @Test fun driveKindFromBothSystems() {
        assertEquals(DriveKind.Ssd, HostResources.parseDrive("Yes\n"))
        assertEquals(DriveKind.Hdd, HostResources.parseDrive("No"))
        assertEquals(DriveKind.Ssd, HostResources.parseDrive("0\n"))
        assertEquals(DriveKind.Hdd, HostResources.parseDrive(" 1 "))
        assertEquals(DriveKind.Unknown, HostResources.parseDrive(""))
        assertEquals(DriveKind.Unknown, HostResources.parseDrive("Info not available"))
    }

    /** The command exactly as the app sends it runs in sh; on this Mac (all SSD) it says so. */
    @Test fun driveCommandRunsInSh() {
        val p = ProcessBuilder("sh", "-c", HostResources.DRIVE_COMMAND).redirectErrorStream(true).start()
        val out = p.inputStream.bufferedReader().readText()
        assertEquals(out, 0, p.waitFor())
        if (System.getProperty("os.name").startsWith("Mac")) assertEquals(out, DriveKind.Ssd, HostResources.parseDrive(out))
    }

    @Test
    fun liveProbeRunsInSh() {
        val process = ProcessBuilder("sh", "-c", HostResources.PROBE_COMMAND).start()
        val snapshot = HostResources.parse(process.inputStream.bufferedReader().readText())!!
        assertEquals(0, process.waitFor())
        assertTrue(snapshot.cores > 0)
        assertTrue(snapshot.ramTotalBytes > 0)
        assertTrue(snapshot.diskTotalBytes > 0)
        assertTrue((snapshot.processCount ?: 0) > 0)
    }

    @Test
    fun macNetworkProbeReadsBytesWithAndWithoutHardwareAddress() {
        val cmd = HostResources.PROBE_COMMAND.replace("uname -s", "echo Darwin")
            .replace("netstat -ibn", """printf "en0 1500 <Link#1> aa:bb:cc:dd:ee:ff 80 0 12345 30 0 1234 0\nutun2 1400 <Link#2> 40 0 8910 20 0 4321 0\n" """)
        val process = ProcessBuilder("sh", "-c", cmd).start()
        val snapshot = HostResources.parse(process.inputStream.bufferedReader().readText())!!
        assertEquals(0, process.waitFor())
        assertEquals(Traffic(12345, 1234), snapshot.traffic["en0"])
        assertEquals(Traffic(8910, 4321), snapshot.traffic["utun2"])
    }

    @Test
    fun swapAndPerInterfaceRatesUseElapsedTimeAndIgnoreResets() {
        val raw = "OS\tDarwin\tarm64\nSWAP\ttotal = 3072.00M used = 1604.56M free = 1467.44M\nCOUNT\t432\n"
        val first = HostResources.parse(raw + "NET\ten0\t100\t200")!!
        assertEquals(432, first.processCount)
        assertEquals(3072L * 1048576, first.swap!!.total)
        val a = HostResources.advance(null, first, 0)
        val second = HostResources.parse(raw + "NET\ten0\t2148\t600\nNET\tutun1\t100\t0")!!
        val b = HostResources.advance(a, second, 2_000_000_000)
        assertEquals(mapOf("en0" to Traffic(1024, 200)), b.bytesPerSecond)
        assertTrue(HostResources.advance(b, first, 3_000_000_000).bytesPerSecond.isEmpty())
        assertTrue(HostResources.advance(a, second, 20_000_000_000).bytesPerSecond.isEmpty())
        val linux = HostResources.parse("OS\tLinux\tx86_64\nMEM\tSwapTotal: 1024 kB\nMEM\tSwapFree: 256 kB")!!
        assertEquals(Swap(768L * 1024, 1024L * 1024), linux.swap)
    }
}
