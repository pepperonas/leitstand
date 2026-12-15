package io.celox.leitstand

import android.content.Intent
import android.os.Parcel
import org.junit.Assert.assertThrows
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith

/** The exported activity reads its extra from intents any app can send: a bad bundle must not crash it. */
@RunWith(AndroidJUnit4::class)
class SessionIdFromTest {
    /** An intent as the system hands it over: marshalled and read back, extras unparcelled lazily. */
    private fun throughParcel(intent: Intent): Intent {
        val p = Parcel.obtain()
        try {
            intent.writeToParcel(p, 0)
            p.setDataPosition(0)
            return Intent.CREATOR.createFromParcel(p)
        } finally {
            p.recycle()
        }
    }

    @Test fun readsTheSessionId() {
        val i = throughParcel(Intent().putExtra(MainActivity.EXTRA_SESSION_ID, "s1"))
        assertEquals("s1", sessionIdFrom(i))
    }

    @Test fun readsMirrorTargetAndSurvivesPoisonedBundle() {
        val i = throughParcel(
            Intent()
                .putExtra(MainActivity.EXTRA_MIRROR_HOST_ID, 4L)
                .putExtra(MainActivity.EXTRA_MIRROR_TAB_ID, "w0t1:99"),
        )
        assertEquals(4L to "w0t1:99", mirrorTargetFrom(i))
        assertNull(mirrorTargetFrom(null))
        assertNull(mirrorTargetFrom(Intent().putExtra(MainActivity.EXTRA_MIRROR_HOST_ID, 4L)))
        assertNull(mirrorTargetFrom(poisoned()))
    }

    @Test fun noIntentNoExtraIsNull() {
        assertNull(sessionIdFrom(null))
        assertNull(sessionIdFrom(Intent()))
    }

    @Test fun extrasThatThrowWhenReadCountAsAbsent() {
        val evil = object : Intent() {
            override fun getStringExtra(name: String?): String? = throw android.os.BadParcelableException("poisoned")
        }
        assertNull(sessionIdFrom(evil))
    }

    /**
     * A marshalled intent whose extras map carries an unknown value type code (as a hostile app
     * can send): the platform throws as soon as the extras are first read.
     */
    private fun poisoned(): Intent {
        val marker = 0x5EEDBEEF
        val p = Parcel.obtain()
        val bytes = try {
            Intent().putExtra(MainActivity.EXTRA_SESSION_ID, "s1").putExtra("x", marker).writeToParcel(p, 0)
            p.marshall()
        } finally {
            p.recycle()
        }
        // Robolectric's parcel stores every int as a serialized java.lang.Integer (big-endian value,
        // 12 bytes of framing in between): the value's type code is the Integer just before it.
        val buf = java.nio.ByteBuffer.wrap(bytes)
        val at = (0..bytes.size - 4).first { buf.getInt(it) == marker }
        check(buf.getInt(at - 16) == 1) { "layout changed: no VAL_INTEGER before the marker" }
        buf.putInt(at - 16, 0x7FFF)
        val q = Parcel.obtain()
        try {
            q.unmarshall(bytes, 0, bytes.size)
            q.setDataPosition(0)
            return Intent.CREATOR.createFromParcel(q)
        } finally {
            q.recycle()
        }
    }

    @Test fun aBundleThatCannotBeUnparcelledCountsAsAbsent() {
        val i = poisoned()
        assertThrows(RuntimeException::class.java) { poisoned().getStringExtra(MainActivity.EXTRA_SESSION_ID) }
        assertNull(sessionIdFrom(i))
    }

    @Test fun theActivityStartsWithAPoisonedIntent() {
        val ctx = androidx.test.core.app.ApplicationProvider.getApplicationContext<android.content.Context>()
        val i = poisoned().setClass(ctx, MainActivity::class.java)
        androidx.test.core.app.ActivityScenario.launch<MainActivity>(i).use { scenario ->
            assertEquals(androidx.lifecycle.Lifecycle.State.RESUMED, scenario.state)
        }
    }
}
