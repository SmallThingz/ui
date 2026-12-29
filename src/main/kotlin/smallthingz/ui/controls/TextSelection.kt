package smallthingz.ui.controls

import kotlin.math.abs

/** Text selection sits behind unchanged glyphs. Button selection may instead switch to onAccent. */
internal fun textSelectionColor(ink: Int, surface: Int, preferred: Int): Int {
    fun blend(base: Int, color: Int, alpha: Int): Int {
        fun channel(shift: Int) = (((base ushr shift and 255) * (255 - alpha) +
            (color ushr shift and 255) * alpha + 127) / 255) shl shift
        return -0x1000000 or channel(16) or channel(8) or channel(0)
    }
    fun ratio(background: Int): Double {
        val a = srgbLuminance(blend(background, ink, ink ushr 24))
        val b = srgbLuminance(background)
        return (maxOf(a,b) + .05) / (minOf(a,b) + .05)
    }
    val black = -0x1000000
    val base = if (ratio(black) >= ratio(-1)) black else -1
    val paper = if (surface ushr 24 == 255) surface else blend(base, surface, surface ushr 24)
    val fill = blend(paper, preferred, preferred ushr 24)
    fun distinct(color: Int): Boolean {
        fun delta(shift: Int) = abs((color ushr shift and 255) - (paper ushr shift and 255))
        return maxOf(delta(16),delta(8),delta(0)) >= 20
    }
    if (distinct(fill) && ratio(fill) >= 4.5) return fill

    var tint = blend(base, preferred, if (base == black) 92 else 64)
    if (ratio(tint) < 6.0) tint = blend(base, tint, 166)
    if (distinct(tint) && ratio(tint) >= 4.5) return tint
    // A monochrome accent can coincide with the surface.
    val neutral = blend(base, ink, 64)
    return if (distinct(neutral) && ratio(neutral) >= 4.5) neutral else base
}
