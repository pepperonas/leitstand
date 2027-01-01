package io.celox.leitstand.backup

import io.celox.leitstand.images.RemoteImage
import java.time.Instant
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter

/** Where backups lie on a computer, and the script that puts one there. */
object RemoteBackups {
    const val DIR = ".local/share/leitstand/backup"
    const val KEEP = 3
    val NAME = Regex("leitstand-([a-z0-9-]{1,40})-(\\d{8}-\\d{6})\\.json")
    private val stamp = DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss").withZone(ZoneOffset.UTC)

    fun fileName(phone: String, at: Instant) = "leitstand-$phone-${stamp.format(at)}.json"

    /** When the backup called [name] was made; null if it is none. */
    fun time(name: String): Instant? = NAME.matchEntire(name)?.let { runCatching { Instant.from(stamp.parse(it.groupValues[2])) }.getOrNull() }
    fun phone(name: String): String? = NAME.matchEntire(name)?.groupValues?.get(1)

    /**
     * Like [io.celox.leitstand.images.RemoteImages.command]: a complete file gets its name, readable only by the user,
     * and of this phone's backups the newest [KEEP] stay. Another phone's are left alone.
     */
    fun command(name: String, bytes: Long): String {
        val phone = requireNotNull(phone(name)) { "Not a backup name" }
        val script = listOf(
            "umask 077; d=\"\$HOME/$DIR\"; mkdir -p \"\$d\" && chmod 700 \"\$d\" || exit 1",
            "t=\"\$d/tmp-\$\$\"",
            "cat > \"\$t\" && [ \"\$(wc -c <\"\$t\" | tr -d ' ')\" = $bytes ] && mv \"\$t\" \"\$d/$name\" || { rm -f \"\$t\"; exit 1; }",
            "cd \"\$d\" && ls | grep -E '^leitstand-$phone-[0-9]{8}-[0-9]{6}[.]json\$' | sort -r | tail -n +${KEEP + 1} | while read -r f; do rm -f \"./\$f\"; done",
            "printf '%s\\n%s\\n' \"\$d/$name\" \"\$(wc -c < \"\$d/$name\" | tr -d ' ')\"",
        ).joinToString("; ")
        return "sh -c '" + script.replace("'", "'\\''") + "'"
    }

    fun parseResult(stdout: String): RemoteImage? {
        val lines = stdout.split("\n").filter { it.isNotEmpty() }.takeLast(2)
        val bytes = lines.getOrNull(1)?.toLongOrNull() ?: return null
        return RemoteImage(lines[0], bytes).takeIf { NAME.matches(it.path.substringAfterLast('/')) }
    }
}
