package smallthingz.ui.icons

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.view.View
import androidx.core.graphics.PathParser
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import smallthingz.ui.components.CachedPathIconDrawable

/** Actual host native software raster parity, independent PathParser oracle; not device pixels. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class MaterialContentPasteHostTest {
    @Test fun contentPasteUsesPinnedDistinctNonMirroringGlyph() {
        val expected = requireNotNull(PathParser.createPathFromPathData(CONTENT_PASTE_PATH))
        for (size in listOf(24, 44, 63, 96)) {
            val reference = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
            val actualPath = Bitmap.createBitmap(size,size,Bitmap.Config.ARGB_8888)
            try {
                Canvas(reference).apply { scale(size/24f,size/24f) }.drawPath(expected,Paint(Paint.ANTI_ALIAS_FLAG))
                MaterialRoundedIcon.ContentPaste.mask.draw(Canvas(actualPath).apply { scale(size/24f,size/24f) }, Paint(Paint.ANTI_ALIAS_FLAG))
                val oracle=IntArray(size*size).also { reference.getPixels(it,0,size,0,0,size,size) }
                val observed=IntArray(size*size).also { actualPath.getPixels(it,0,size,0,0,size,size) }
                assertTrue(observed.any { it != 0 }); assertArrayEquals(oracle,observed)
                val glyph=MaterialRoundedIconDrawable(MaterialRoundedIcon.ContentPaste,1f,Color.BLACK)
                val actual=pixels(glyph,size)
                glyph.layoutDirection=View.LAYOUT_DIRECTION_RTL
                assertArrayEquals(actual,pixels(glyph,size))
                assertFalse(actual.contentEquals(pixels(MaterialRoundedIconDrawable(MaterialRoundedIcon.ContentCopy,1f,Color.BLACK),size)))
            } finally { reference.recycle(); actualPath.recycle() }
        }
    }

    private fun pixels(drawable: CachedPathIconDrawable, size: Int): IntArray {
        val bitmap = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        return try {
            drawable.setBounds(0, 0, size, size)
            drawable.draw(Canvas(bitmap))
            IntArray(size * size).also { bitmap.getPixels(it, 0, size, 0, 0, size, size) }
        } finally { bitmap.recycle() }
    }

    private companion object {
        const val CONTENT_PASTE_PATH = "M19.0 2.0h-4.18C14.4 0.84 13.3 0.0 12.0 0.0S9.6 0.84 9.18 2.0L5.0 2.0c-1.1 0.0 -2.0 0.9 -2.0 2.0v16.0c0.0 1.1 0.9 2.0 2.0 2.0h14.0c1.1 0.0 2.0 -0.9 2.0 -2.0L21.0 4.0c0.0 -1.1 -0.9 -2.0 -2.0 -2.0zM12.0 2.0c0.55 0.0 1.0 0.45 1.0 1.0s-0.45 1.0 -1.0 1.0s-1.0 -0.45 -1.0 -1.0s0.45 -1.0 1.0 -1.0zM18.0 20.0L6.0 20.0c-0.55 0.0 -1.0 -0.45 -1.0 -1.0L5.0 5.0c0.0 -0.55 0.45 -1.0 1.0 -1.0h1.0v1.0c0.0 1.1 0.9 2.0 2.0 2.0h6.0c1.1 0.0 2.0 -0.9 2.0 -2.0L17.0 4.0h1.0c0.55 0.0 1.0 0.45 1.0 1.0v14.0c0.0 0.55 -0.45 1.0 -1.0 1.0z"
    }
}
