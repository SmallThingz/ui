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
class MaterialDeleteForeverHostTest {
    @Test fun permanentDeleteUsesPinnedDistinctNonMirroringGlyph() {
        val expected = requireNotNull(PathParser.createPathFromPathData(DELETE_FOREVER_PATH))
        for (size in listOf(24, 44, 63, 96)) {
            val reference = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
            val actualPath = Bitmap.createBitmap(size,size,Bitmap.Config.ARGB_8888)
            try {
                Canvas(reference).apply { scale(size/24f,size/24f) }.drawPath(expected,Paint(Paint.ANTI_ALIAS_FLAG))
                MaterialRoundedIcon.DeleteForever.mask.draw(Canvas(actualPath).apply { scale(size/24f,size/24f) }, Paint(Paint.ANTI_ALIAS_FLAG))
                val oracle=IntArray(size*size).also { reference.getPixels(it,0,size,0,0,size,size) }
                val observed=IntArray(size*size).also { actualPath.getPixels(it,0,size,0,0,size,size) }
                assertTrue(observed.any { it != 0 }); assertArrayEquals(oracle,observed)
                val glyph=MaterialRoundedIconDrawable(MaterialRoundedIcon.DeleteForever,1f,Color.BLACK)
                val actual=pixels(glyph,size)
                glyph.layoutDirection=View.LAYOUT_DIRECTION_RTL
                assertArrayEquals(actual,pixels(glyph,size))
                assertFalse(actual.contentEquals(pixels(MaterialRoundedIconDrawable(MaterialRoundedIcon.Delete,1f,Color.BLACK),size)))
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
        const val DELETE_FOREVER_PATH = "M6.0 19.0c0.0 1.1 0.9 2.0 2.0 2.0h8.0c1.1 0.0 2.0 -0.9 2.0 -2.0V7.0H6.0V19.0zM9.17 12.59c-0.39 -0.39 -0.39 -1.02 0.0 -1.41c0.39 -0.39 1.02 -0.39 1.41 0.0L12.0 12.59l1.41 -1.41c0.39 -0.39 1.02 -0.39 1.41 0.0s0.39 1.02 0.0 1.41L13.41 14.0l1.41 1.41c0.39 0.39 0.39 1.02 0.0 1.41s-1.02 0.39 -1.41 0.0L12.0 15.41l-1.41 1.41c-0.39 0.39 -1.02 0.39 -1.41 0.0c-0.39 -0.39 -0.39 -1.02 0.0 -1.41L10.59 14.0L9.17 12.59zM18.0 4.0h-2.5l-0.71 -0.71C14.61 3.11 14.35 3.0 14.09 3.0H9.91c-0.26 0.0 -0.52 0.11 -0.7 0.29L8.5 4.0H6.0C5.45 4.0 5.0 4.45 5.0 5.0s0.45 1.0 1.0 1.0h12.0c0.55 0.0 1.0 -0.45 1.0 -1.0S18.55 4.0 18.0 4.0z"
    }
}
