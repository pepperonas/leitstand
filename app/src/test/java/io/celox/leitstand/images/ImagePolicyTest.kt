package io.celox.leitstand.images

import io.celox.leitstand.images.ImagePolicy.Plan
import org.junit.Assert.assertEquals
import org.junit.Test

class ImagePolicyTest {
    private val mb = 1024L * 1024

    @Test fun smallPngIsKept() = assertEquals(Plan.Keep, ImagePolicy.plan(true, mb, 1440, 3120))
    @Test fun pngAtTheLimitIsKept() = assertEquals(Plan.Keep, ImagePolicy.plan(true, 8 * mb, 100, 100))
    @Test fun bigPngIsReencodedKeepingAspect() =
        assertEquals(Plan.Reencode(923, 2000), ImagePolicy.plan(true, 9 * mb, 1440, 3120))
    @Test fun largeJpegIsScaledToLongEdge() =
        assertEquals(Plan.Reencode(2000, 1500), ImagePolicy.plan(false, 3 * mb, 4000, 3000))
    @Test fun smallJpegIsNeverUpscaled() =
        assertEquals(Plan.Reencode(800, 600), ImagePolicy.plan(false, mb, 800, 600))
    @Test fun smallPngAlwaysKeptEvenIfHuge() = assertEquals(Plan.Keep, ImagePolicy.plan(true, mb, 9000, 9000))
}
