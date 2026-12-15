package io.celox.leitstand.keys

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test
import java.util.Base64

class OpenSshFormatTest {
    private fun fixture(name: String) =
        checkNotNull(javaClass.getResource("/fixtures/keys/$name")) { name }.readText()

    private fun blobOf(pubLine: String): ByteArray =
        Base64.getDecoder().decode(pubLine.trim().split(" ")[1])

    /** Expected values are the output of `ssh-keygen -lf <fixture>.pub` (see fixtures README). */
    @Test
    fun fingerprintMatchesSshKeygen() {
        assertEquals(
            "SHA256:5L3867BWu9Eq02Yvk8RuPlNA4EUtxNBTPnB6DkcIGlA",
            OpenSshFormat.fingerprintSha256(blobOf(fixture("ed25519.pub"))),
        )
        assertEquals(
            "SHA256:fXzJG34jIYWtpfuh44UcnEq82o73uhecva+ierKjumY",
            OpenSshFormat.fingerprintSha256(blobOf(fixture("rsa3072.pub"))),
        )
    }

    @Test
    fun fingerprintHasNoPadding() {
        assertFalse(OpenSshFormat.fingerprintSha256(byteArrayOf(1, 2, 3)).endsWith("="))
    }
}
