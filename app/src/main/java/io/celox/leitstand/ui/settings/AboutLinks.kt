package io.celox.leitstand.ui.settings

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import androidx.core.net.toUri
import java.net.URLEncoder

/**
 * One third-party component the app ships, and the licence its own metadata states. [noticeAsset]:
 * the bundled licence text (with its copyright line) for licences that require the notice to ship.
 */
data class OpenSourceNotice(val name: String, val license: String, val url: String, val noticeAsset: String? = null)

/** Everything the About card links to, in one place (pinned by AboutLinksTest). */
object AboutLinks {
    const val AUTHOR = "Martin Pfeffer"
    const val WEBSITE_LABEL = "celox.io"
    const val WEBSITE_URL = "https://celox.io"
    const val PRODUCT_LABEL = "leitstand.celox.io"
    const val PRODUCT_URL = "https://leitstand.celox.io"
    const val REPO_URL = "https://github.com/pepperonas/leitstand"
    /** The first line of LICENSE in the repository. */
    const val LICENSE_NAME = "MIT License"
    const val LICENSE_URL = "$REPO_URL/blob/main/LICENSE"
    const val CHANGELOG_URL = "$REPO_URL/blob/main/CHANGELOG.md"
    const val DONATE_EMAIL = "martin.pfeffer@celox.io"

    /**
     * Licences as each component's own metadata states them (checked 2026-12-15): POMs of termlib
     * 0.4.0, sshj 0.41.2 (and its asn-one), Bouncy Castle 1.84, SLF4J 2.0.x, commonmark-java 0.33.0
     * (BSD-2-Clause, LICENSE.txt of the tag commonmark-parent-0.33.0), Material Components
     * 1.14.0, AndroidX/Compose, Kotlin; libvterm (inside termlib's native library) from
     * termlib's lib/src/main/cpp/libvterm/LICENSE. MIT-style licences require the notice to ship:
     * their texts are bundled under assets/licenses/ and shown when the row is tapped.
     */
    val OPEN_SOURCE = listOf(
        OpenSourceNotice("termlib", "Apache-2.0", "https://github.com/connectbot/termlib"),
        OpenSourceNotice("libvterm", "MIT", "https://www.leonerd.org.uk/code/libvterm/", "licenses/libvterm.txt"),
        OpenSourceNotice("sshj", "Apache-2.0", "https://github.com/hierynomus/sshj"),
        OpenSourceNotice(
            "Bouncy Castle", "Bouncy Castle Licence (MIT-style)", "https://www.bouncycastle.org/licence.html",
            "licenses/bouncycastle.txt",
        ),
        OpenSourceNotice("SLF4J", "MIT", "https://www.slf4j.org/license.html", "licenses/slf4j.txt"),
        OpenSourceNotice("commonmark-java", "BSD-2-Clause", "https://github.com/commonmark/commonmark-java", "licenses/commonmark.txt"),
        OpenSourceNotice("AndroidX, Jetpack Compose", "Apache-2.0", "https://developer.android.com/jetpack/androidx"),
        OpenSourceNotice("Material Components for Android", "Apache-2.0", "https://github.com/material-components/material-components-android"),
        OpenSourceNotice("Kotlin, kotlinx.coroutines", "Apache-2.0", "https://github.com/JetBrains/kotlin"),
    )

    /** PayPal donation link — the same form Pegel, Brutus and Flipper the Ripper use. */
    fun donateUrl(itemName: String = "Leitstand", email: String = DONATE_EMAIL): String =
        "https://www.paypal.com/donate/?business=$email&currency_code=EUR&item_name=" +
            URLEncoder.encode(itemName, "UTF-8").replace("+", "%20")
}

/** Opens [url] in the browser; false when the phone has nothing to open it with. */
fun Context.openUrl(url: String): Boolean = try {
    startActivity(Intent(Intent.ACTION_VIEW, url.toUri()).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    true
} catch (_: ActivityNotFoundException) {
    false
}
