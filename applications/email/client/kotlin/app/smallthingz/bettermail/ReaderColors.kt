package app.smallthingz.bettermail

import android.graphics.Color
import androidx.core.graphics.ColorUtils

// Only the core's six-digit foreground declarations can become CSS selectors.
// Keep a bounded set of readable accents. Never copy sender markup into CSS.
private val foreground = Regex("""[";]color:(#[0-9a-f]{6});""")

internal fun readerAccents(html: String, start: Int, surface: Int): String = buildString {
    val colors = foreground.findAll(html, start).take(512).map { it.groupValues[1] }.distinct()
    for (hex in colors.take(24)) {
        val ink = Color.parseColor(hex)
        if (ColorUtils.calculateContrast(ink, surface or Color.BLACK) < 4.5) continue
        val r = Color.red(ink)
        val g = Color.green(ink)
        val b = Color.blue(ink)
        if (maxOf(r, g, b) - minOf(r, g, b) < 36) continue
        append("""body span[style^="color:$hex;"],body span[style*=";color:$hex;"]{color:$hex!important}""")
    }
}

internal fun readerInk(ink: Int, paper: Int): Int = when {
    ColorUtils.calculateContrast(ink or Color.BLACK, paper or Color.BLACK) >= 4.5 -> ink
    ColorUtils.calculateContrast(Color.WHITE, paper or Color.BLACK) >= 4.5 -> Color.WHITE
    else -> Color.BLACK
}
