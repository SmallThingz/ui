package smallthingz.ui.components

import android.app.Activity
import android.app.Application
import android.graphics.Matrix
import android.view.View
import android.widget.ImageView
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [35], qualifiers = "mdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class NativeProductMarkHostTest {
    @Test fun commonMarkRetainsLauncherArtworkWithoutAnyBrandAdapter() {
        val controller = Robolectric.buildActivity(Activity::class.java).setup().visible()
        val activity = controller.get()
        try {
            val light = NativeColorScheme.fallback(false)
            val dark = NativeColorScheme.fallback(true)
            val mark = NativeProductMarkView(activity)
            activity.setContentView(mark)
            mark.measure(exact(96), exact(96))
            mark.layout(0, 0, 96, 96)
            assertEquals("Common mark must allocate only its own artwork", 1, mark.childCount)
            val image = mark.getChildAt(0) as ImageView
            val launcher = NativeProductIdentity.Launcher(android.R.drawable.ic_menu_camera)
            mark.bind(launcher, light)
            // Initially GONE artwork needs its normal next layout after the bind makes it visible.
            mark.measure(exact(96), exact(96))
            mark.layout(0, 0, 96, 96)
            val retained = requireNotNull(image.drawable)
            assertTrue("Laid-out artwork must have a real slot", image.width > 0 && image.height > 0)
            assertTrue("Fixture drawable must have intrinsic bounds", retained.intrinsicWidth > 0 && retained.intrinsicHeight > 0)
            assertEquals(View.VISIBLE, image.visibility)
            assertEquals(ImageView.ScaleType.FIT_CENTER, image.scaleType)
            assertNull(image.imageTintList)
            assertNull(image.colorFilter)
            mark.bind(launcher, dark)
            assertSame("Palette-only change must not reload launcher artwork", retained, image.drawable)
            assertNull(image.colorFilter)

            val artworkBounds = NativeLauncherArtworkBounds(.2f,.2f,.8f,.8f)
            mark.bind(launcher.copy(artworkBounds = artworkBounds, circularOutline = true), dark)
            assertSame(retained, image.drawable)
            assertEquals(ImageView.ScaleType.MATRIX, image.scaleType)
            assertTrue(mark.clipToOutline)

            // A retained mark must re-fit after a real size change, without an identity rebind.
            mark.measure(exact(128), exact(80))
            mark.layout(0, 0, 128, 80)
            assertEquals(128, image.width)
            assertEquals(80, image.height)
            val expectedFit = requireNotNull(nativeLauncherArtworkTransform(artworkBounds,
                retained.intrinsicWidth, retained.intrinsicHeight, image.width, image.height))
            val actualMatrix = FloatArray(9).also(image.imageMatrix::getValues)
            assertEquals(expectedFit.scale, actualMatrix[Matrix.MSCALE_X], .00001f)
            assertEquals(expectedFit.scale, actualMatrix[Matrix.MSCALE_Y], .00001f)
            assertEquals(expectedFit.translateX, actualMatrix[Matrix.MTRANS_X], .00001f)
            assertEquals(expectedFit.translateY, actualMatrix[Matrix.MTRANS_Y], .00001f)
            assertSame(retained, image.drawable)

            val monochrome = NativeProductIdentity.Monochrome(android.R.drawable.ic_menu_camera)
            mark.bind(monochrome, dark)
            assertEquals(ImageView.ScaleType.FIT_CENTER, image.scaleType)
            assertNotNull(image.colorFilter)
            assertFalse(mark.clipToOutline)
            mark.bind(launcher, light)
            assertNull(image.colorFilter)
            assertNull(image.imageTintList)
            assertSame(image, mark.getChildAt(0))
        } finally {
            controller.pause().stop().destroy()
        }
    }

    @Test fun sharedLauncherBoundsAndFitAreValidated() {
        val bounds = NativeLauncherArtworkBounds(.1f,.2f,.9f,.6f)
        val fit = requireNotNull(nativeLauncherArtworkTransform(bounds, 200, 100, 48, 48))
        assertEquals(.3f, fit.scale, .00001f)
        assertEquals(24f, 100f * fit.scale + fit.translateX, .00001f)
        assertEquals(24f, 40f * fit.scale + fit.translateY, .00001f)
        assertNull(nativeLauncherArtworkTransform(bounds, 0, 100, 48, 48))
        assertThrows(IllegalArgumentException::class.java) { NativeLauncherArtworkBounds(.8f,0f,.2f,1f) }
    }

    private fun exact(size: Int) = View.MeasureSpec.makeMeasureSpec(size, View.MeasureSpec.EXACTLY)
}
