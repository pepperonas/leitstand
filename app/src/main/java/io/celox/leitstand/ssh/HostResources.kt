package io.celox.leitstand.ssh

import java.util.Locale
import kotlin.math.roundToInt

/** One process entry aggregated by command name, normalized to 0..100% of total machine CPU. */
data class TopProcess(
    val name: String,
    /** Percentage of total machine CPU capacity (0..100). */
    val cpuPercent: Float,
)

/** Kernel `/proc/stat` totals used to compute exact delta CPU % across consecutive Linux samples. */
data class LinuxCpuTicks(val busy: Long, val total: Long)

/** What kind of drive the home folder lives on. */
enum class DriveKind { Ssd, Hdd, Unknown }

data class Traffic(val received: Long, val sent: Long)
data class Swap(val used: Long, val total: Long)

/** One live resource snapshot of a POSIX (macOS or Linux) SSH host. */
data class HostResourceSnapshot(
    val os: String,
    val arch: String,
    val cores: Int,
    /** Overall CPU utilization in 0..100. */
    val cpuPercent: Float,
    val ramUsedBytes: Long,
    val ramTotalBytes: Long,
    val diskUsedBytes: Long,
    val diskTotalBytes: Long,
    val loadAvg: Triple<Float, Float, Float>?,
    val uptimeSeconds: Long?,
    val topProcesses: List<TopProcess>,
    internal val linuxTicks: LinuxCpuTicks? = null,
    /** Read once per host with [HostResources.DRIVE_COMMAND] (it takes ~0.2 s on a Mac). */
    val drive: DriveKind = DriveKind.Unknown,
    val swap: Swap? = null,
    val traffic: Map<String, Traffic> = emptyMap(),
    val processCount: Int? = null,
) {
    val ramPercent: Float
        get() = if (ramTotalBytes > 0L) ((ramUsedBytes.toDouble() / ramTotalBytes.toDouble()) * 100.0).toFloat().coerceIn(0f, 100f) else 0f

    val diskPercent: Float
        get() = if (diskTotalBytes > 0L) ((diskUsedBytes.toDouble() / diskTotalBytes.toDouble()) * 100.0).toFloat().coerceIn(0f, 100f) else 0f

    val osLabel: String
        get() = when {
            os.equals("Darwin", ignoreCase = true) -> "macOS"
            os.isNotBlank() -> os
            else -> "SSH"
        }.let { base -> if (arch.isNotBlank()) "$base · $arch" else base }
}

/** Rolling live telemetry state of one host for compact gauges and expanded sparklines. */
sealed interface HostTelemetryState {
    data object Loading : HostTelemetryState
    data class Live(
        val latest: HostResourceSnapshot,
        /** Up to [HostResources.HISTORY_POINTS] recent CPU % values (oldest first). */
        val cpuHistory: List<Float>,
        /** Up to [HostResources.HISTORY_POINTS] recent RAM % values (oldest first). */
        val ramHistory: List<Float>,
        val sampledNanos: Long = System.nanoTime(),
        val bytesPerSecond: Map<String, Traffic> = emptyMap(),
    ) : HostTelemetryState
    data class Error(val cause: Throwable?) : HostTelemetryState
}

object HostResources {
    const val HISTORY_POINTS = 30
    const val TIMEOUT_MS = 5_000L
    // Only while the host list is on screen (a probe costs the host ~10 ms CPU, ~70 ms wall).
    const val EXPANDED_POLL_MS = 1_000L
    const val COLLAPSED_POLL_MS = 2_000L

    /**
     * Dependency-free POSIX probe for macOS (`Darwin`) and Linux. Completes in ~50 ms without
     * `top -l 2` delays and emits tab-separated, locale-independent (`LC_ALL=C`) records.
     */
    const val PROBE_COMMAND: String =
        "LC_ALL=C sh -c '" +
            "os=\$(uname -s 2>/dev/null); arch=\$(uname -m 2>/dev/null); " +
            "printf \"OS\\t%s\\t%s\\n\" \"\$os\" \"\$arch\"; " +
            "printf \"NOW\\t%s\\n\" \"\$(date +%s 2>/dev/null)\"; " +
            "if [ \"\$os\" = \"Darwin\" ]; then " +
            "printf \"CORES\\t%s\\n\" \"\$(sysctl -n hw.logicalcpu 2>/dev/null)\"; " +
            "printf \"MEMTOTAL\\t%s\\n\" \"\$(sysctl -n hw.memsize 2>/dev/null)\"; " +
            "printf \"LOAD\\t%s\\n\" \"\$(sysctl -n vm.loadavg 2>/dev/null)\"; " +
            "printf \"BOOT\\t%s\\n\" \"\$(sysctl -n kern.boottime 2>/dev/null)\"; " +
            "sysctl -n vm.swapusage 2>/dev/null | sed \"s/^/SWAP\\t/\"; " +
            "netstat -ibn 2>/dev/null | awk '\"'\"'\$3 ~ /^<Link/ && \$1 !~ /^(lo[0-9]+\$)|[*]\$/ {printf \"NET\\t%s\\t%s\\t%s\\n\",\$1,\$(NF-4),\$(NF-1)}'\"'\"' ; " +
            "vm_stat 2>/dev/null | sed \"s/^/VM\\t/\"; " +
            "df -Pk . 2>/dev/null | tail -n 1 | sed \"s/^/DF\\t/\"; " +
            "ps -Aceo %cpu=,comm= 2>/dev/null | awk '\"'\"'{ c=\$1+0; sub(/^[ \\t]*[0-9.]+[ \\t]+/, \"\"); sum+=c; if (c>=0.3) by[\$0]+=c } END { printf \"COUNT\\t%d\\n\", NR; printf \"CPUSUM\\t%.1f\\n\", sum; for (k in by) if (by[k]>=0.5) printf \"TOP\\t%.1f\\t%s\\n\", by[k], k }'\"'\"'; " +
            "else " +
            "printf \"CORES\\t%s\\n\" \"\$(nproc 2>/dev/null || grep -c \"^processor\" /proc/cpuinfo 2>/dev/null || echo 1)\"; " +
            "[ -r /proc/loadavg ] && printf \"LOAD\\t%s\\n\" \"\$(cat /proc/loadavg)\"; " +
            "[ -r /proc/uptime ] && printf \"UPTIME\\t%s\\n\" \"\$(cat /proc/uptime)\"; " +
            "[ -r /proc/stat ] && head -n 1 /proc/stat | sed \"s/^/STAT\\t/\"; " +
            "awk '\"'\"'NR>2 && \$1!=\"lo:\" {printf \"NET\\t%s\\t%s\\t%s\\n\",substr(\$1,1,length(\$1)-1),\$2,\$10}'\"'\"' /proc/net/dev 2>/dev/null; " +
            "[ -r /proc/meminfo ] && grep -E \"^(MemTotal|MemAvailable|MemFree|Buffers|Cached|SwapTotal|SwapFree):\" /proc/meminfo | sed \"s/^/MEM\\t/\"; " +
            "df -Pk . 2>/dev/null | tail -n 1 | sed \"s/^/DF\\t/\"; " +
            "ps -eo pcpu=,comm= 2>/dev/null | awk '\"'\"'{ c=\$1+0; sub(/^[ \\t]*[0-9.]+[ \\t]+/, \"\"); sum+=c; if (c>=0.3) by[\$0]+=c } END { printf \"COUNT\\t%d\\n\", NR; printf \"CPUSUM\\t%.1f\\n\", sum; for (k in by) if (by[k]>=0.5) printf \"TOP\\t%.1f\\t%s\\n\", by[k], k }'\"'\"'; " +
            "fi'"

    /**
     * Whether the drive of the home folder is a solid-state drive: `Yes`/`No` from `diskutil` on
     * macOS, `0`/`1` (rotational) from `lsblk` on Linux. Too slow for every poll, so run once.
     */
    const val DRIVE_COMMAND: String =
        "LC_ALL=C sh -c 'if [ \"\$(uname -s 2>/dev/null)\" = Darwin ]; then " +
            "diskutil info / 2>/dev/null | sed -n \"s/^ *Solid State: *//p\"; " +
            "else d=\$(df -P . 2>/dev/null | tail -n 1 | cut -d \" \" -f 1); " +
            "lsblk -ndo ROTA \"\$d\" 2>/dev/null || true; fi'"

    /** [DriveKind] from the output of [DRIVE_COMMAND]. */
    fun parseDrive(stdout: String): DriveKind = when (stdout.trim().lineSequence().firstOrNull()?.trim()?.lowercase()) {
        "yes", "0" -> DriveKind.Ssd
        "no", "1" -> DriveKind.Hdd
        else -> DriveKind.Unknown
    }

    /** Appends [snapshot] to [previous], keeping up to [HISTORY_POINTS] sparkline samples. */
    fun advance(previous: HostTelemetryState.Live?, snapshot: HostResourceSnapshot, nowNanos: Long = System.nanoTime()): HostTelemetryState.Live {
        val cpu = ((previous?.cpuHistory ?: emptyList()) + snapshot.cpuPercent).takeLast(HISTORY_POINTS)
        val ram = ((previous?.ramHistory ?: emptyList()) + snapshot.ramPercent).takeLast(HISTORY_POINTS)
        val seconds = previous?.let { (nowNanos - it.sampledNanos) / 1e9 } ?: 0.0
        val rates = mutableMapOf<String, Traffic>()
        if (previous != null && seconds in 0.1..10.0) {
            for ((name, current) in snapshot.traffic) {
                val prior = previous.latest.traffic[name] ?: continue
                val rx = current.received - prior.received
                val tx = current.sent - prior.sent
                if (rx >= 0 && tx >= 0) rates[name] = Traffic((rx / seconds).toLong(), (tx / seconds).toLong())
            }
        }
        return HostTelemetryState.Live(snapshot, cpu, ram, nowNanos, rates)
    }

    /**
     * Parses [stdout] from [PROBE_COMMAND]. Returns null if the output carries no recognizable
     * telemetry (e.g. an empty fake exec response in unrelated unit tests).
     */
    fun parse(stdout: String, previousTicks: LinuxCpuTicks? = null): HostResourceSnapshot? {
        if (stdout.isBlank()) return null
        var os = ""
        var arch = ""
        var nowEpoch: Long? = null
        var bootEpoch: Long? = null
        var uptimeSec: Long? = null
        var cores = 1
        var memTotal = 0L
        var cpuSum = 0f
        val traffic = mutableMapOf<String, Traffic>()
        var swapTotal: Long? = null
        var swapFree: Long? = null
        var processCount: Int? = null
        var seenAny = false

        // Darwin vm_stat
        var vmPageSize = 4096L
        var vmActive = 0L
        var vmWired = 0L
        var vmCompressed = 0L

        // Linux /proc/meminfo (in KiB)
        var linuxMemTotalKb = 0L
        var linuxMemAvailKb: Long? = null
        var linuxMemFreeKb = 0L
        var linuxBuffersKb = 0L
        var linuxCachedKb = 0L

        var linuxTicks: LinuxCpuTicks? = null
        var loadAvg: Triple<Float, Float, Float>? = null
        var diskUsed = 0L
        var diskTotal = 0L
        val rawTop = mutableListOf<Pair<String, Float>>()

        for (rawLine in stdout.lineSequence()) {
            val line = rawLine.trimEnd()
            if (line.isEmpty()) continue
            val tab = line.indexOf('\t')
            if (tab <= 0) continue
            val tag = line.substring(0, tab)
            val rest = line.substring(tab + 1)
            when (tag) {
                "OS" -> {
                    val parts = rest.split('\t')
                    os = parts.getOrElse(0) { "" }.trim()
                    arch = parts.getOrElse(1) { "" }.trim()
                    if (os.isNotEmpty()) seenAny = true
                }
                "COUNT" -> processCount = rest.toIntOrNull()?.takeIf { it > 0 }
                "NET" -> {
                    val cols = rest.split('\t')
                    if (cols.size != 3 || cols[0].isBlank()) continue
                    val rx = cols[1].toLongOrNull() ?: continue
                    val tx = cols[2].toLongOrNull() ?: continue
                    if (rx >= 0 && tx >= 0 && (rx > 0 || tx > 0)) traffic[cols[0]] = Traffic(rx, tx)
                }
                "SWAP" -> {
                    fun bytes(key: String) = Regex("""$key\s*=\s*([0-9.]+)M""").find(rest)
                        ?.groupValues?.get(1)?.toDoubleOrNull()?.let { (it * 1048576).toLong() }
                    swapTotal = bytes("total")
                    swapFree = bytes("free")
                }
                "NOW" -> nowEpoch = rest.trim().toLongOrNull()
                "CORES" -> cores = (rest.trim().toIntOrNull() ?: 1).coerceAtLeast(1).also { seenAny = true }
                "MEMTOTAL" -> memTotal = rest.trim().toLongOrNull() ?: 0L
                "LOAD" -> {
                    val nums = Regex("""\d+(?:\.\d+)?""").findAll(rest).mapNotNull { it.value.toFloatOrNull() }.toList()
                    if (nums.size >= 3) loadAvg = Triple(nums[0], nums[1], nums[2])
                }
                "BOOT" -> {
                    val m = Regex("""sec\s*=\s*(\d+)""").find(rest)
                    bootEpoch = m?.groupValues?.get(1)?.toLongOrNull()
                }
                "UPTIME" -> {
                    val first = rest.trim().split(Regex("""\s+""")).firstOrNull()
                    uptimeSec = first?.toDoubleOrNull()?.toLong()
                }
                "VM" -> {
                    Regex("""page size of (\d+) bytes""").find(rest)?.groupValues?.get(1)?.toLongOrNull()?.let { vmPageSize = it }
                    val kv = rest.split(':', limit = 2)
                    if (kv.size == 2) {
                        val v = kv[1].trim().trimEnd('.').toLongOrNull() ?: 0L
                        when (kv[0].trim()) {
                            "Pages active" -> vmActive = v
                            "Pages wired down" -> vmWired = v
                            "Pages occupied by compressor" -> vmCompressed = v
                        }
                    }
                }
                "MEM" -> {
                    val kv = rest.split(':', limit = 2)
                    if (kv.size == 2) {
                        val v = Regex("""\d+""").find(kv[1])?.value?.toLongOrNull() ?: 0L
                        when (kv[0].trim()) {
                            "MemTotal" -> linuxMemTotalKb = v
                            "MemAvailable" -> linuxMemAvailKb = v
                            "MemFree" -> linuxMemFreeKb = v
                            "Buffers" -> linuxBuffersKb = v
                            "SwapTotal" -> swapTotal = v * 1024
                            "SwapFree" -> swapFree = v * 1024
                            "Cached" -> linuxCachedKb = v
                        }
                    }
                }
                "STAT" -> {
                    // cpu  user nice system idle iowait irq softirq steal ...
                    val cols = rest.trim().split(Regex("""\s+"""))
                    if (cols.firstOrNull() == "cpu" && cols.size >= 5) {
                        val nums = cols.drop(1).mapNotNull { it.toLongOrNull() }
                        if (nums.size >= 4) {
                            val idle = nums[3] + (nums.getOrElse(4) { 0L })
                            val total = nums.sum()
                            val busy = (total - idle).coerceAtLeast(0L)
                            linuxTicks = LinuxCpuTicks(busy = busy, total = total)
                        }
                    }
                }
                "DF" -> {
                    // Filesystem 1024-blocks Used Available Capacity Mounted-on
                    val cols = rest.trim().split(Regex("""\s+"""))
                    if (cols.size >= 5) {
                        val totalKb = cols[1].toLongOrNull() ?: 0L
                        val usedKb = cols[2].toLongOrNull() ?: 0L
                        val availKb = cols[3].toLongOrNull()
                        if (totalKb > 0L) {
                            diskTotal = totalKb * 1024L
                            // On APFS / shared pools, total - avail reflects true container occupancy.
                            val effectiveUsedKb = if (availKb != null && availKb in 0..totalKb) totalKb - availKb else usedKb
                            diskUsed = (effectiveUsedKb * 1024L).coerceIn(0L, diskTotal)
                        }
                    }
                }
                "CPUSUM" -> {
                    cpuSum = rest.trim().toFloatOrNull() ?: 0f
                    seenAny = true
                }
                "TOP" -> {
                    val sub = rest.indexOf('\t')
                    if (sub > 0) {
                        val pct = rest.substring(0, sub).trim().toFloatOrNull() ?: 0f
                        val name = cleanProcessName(rest.substring(sub + 1).trim())
                        if (name.isNotEmpty() && pct > 0f) rawTop += name to pct
                    }
                }
            }
        }
        if (!seenAny) return null

        val cpuPercent = when {
            linuxTicks != null && previousTicks != null && linuxTicks.total > previousTicks.total -> {
                val dBusy = (linuxTicks.busy - previousTicks.busy).coerceAtLeast(0L)
                val dTotal = (linuxTicks.total - previousTicks.total).coerceAtLeast(1L)
                ((dBusy.toDouble() / dTotal.toDouble()) * 100.0).toFloat().coerceIn(0f, 100f)
            }
            else -> (cpuSum / cores.toFloat()).coerceIn(0f, 100f)
        }

        val (ramUsed, ramTotal) = if (os.equals("Darwin", ignoreCase = true)) {
            val used = ((vmActive + vmWired + vmCompressed) * vmPageSize).coerceIn(0L, memTotal.coerceAtLeast(0L))
            used to memTotal
        } else {
            val total = linuxMemTotalKb * 1024L
            val availKb = linuxMemAvailKb ?: (linuxMemFreeKb + linuxBuffersKb + linuxCachedKb)
            val used = ((linuxMemTotalKb - availKb).coerceAtLeast(0L) * 1024L).coerceIn(0L, total)
            used to total
        }

        val resolvedUptime = uptimeSec ?: if (nowEpoch != null && bootEpoch != null && nowEpoch >= bootEpoch) {
            nowEpoch - bootEpoch
        } else null

        val top = rawTop
            .groupBy({ it.first }, { it.second })
            .map { (name, vals) -> TopProcess(name, (vals.sum() / cores.toFloat()).coerceIn(0f, 100f)) }
            .sortedByDescending { it.cpuPercent }
            .take(10)

        return HostResourceSnapshot(
            os = os,
            arch = arch,
            cores = cores,
            cpuPercent = cpuPercent,
            ramUsedBytes = ramUsed,
            ramTotalBytes = ramTotal,
            diskUsedBytes = diskUsed,
            diskTotalBytes = diskTotal,
            loadAvg = loadAvg,
            uptimeSeconds = resolvedUptime,
            topProcesses = top,
            linuxTicks = linuxTicks,
            traffic = traffic,
            processCount = processCount,
            swap = if (swapTotal != null && swapFree != null && swapFree in 0..swapTotal)
                Swap(swapTotal - swapFree, swapTotal) else null,
        )
    }

    private fun cleanProcessName(raw: String): String {
        val base = raw.substringAfterLast('/')
            .removePrefix("com.apple.Virtualization.")
            .removePrefix("com.apple.")
        return if (base.length > 26) base.take(25) + "…" else base
    }

    fun formatRate(bytes: Long): String = when {
        bytes < 1024 -> "$bytes B/s"
        bytes < 1048576 -> String.format(Locale.US, "%.1f KiB/s", bytes / 1024.0)
        else -> String.format(Locale.US, "%.1f MiB/s", bytes / 1048576.0)
    }

    fun formatBytes(bytes: Long): String {
        if (bytes <= 0L) return "0 GB"
        val gb = bytes.toDouble() / (1024.0 * 1024.0 * 1024.0)
        return if (gb >= 100.0) String.format(Locale.US, "%.0f GB", gb)
        else if (gb >= 10.0) String.format(Locale.US, "%.1f GB", gb)
        else if (gb >= 1.0) String.format(Locale.US, "%.1f GB", gb)
        else String.format(Locale.US, "%d MB", (bytes / (1024L * 1024L)).coerceAtLeast(1L))
    }

    fun formatUptime(seconds: Long): String {
        val s = seconds.coerceAtLeast(0L)
        val days = s / 86_400L
        val hours = (s % 86_400L) / 3_600L
        val mins = (s % 3_600L) / 60L
        return when {
            days > 0L -> "${days}d ${hours}h"
            hours > 0L -> "${hours}h ${mins}m"
            else -> "${mins}m"
        }
    }

    fun formatPercent(pct: Float): String = "${pct.roundToInt().coerceIn(0, 100)}%"
}
