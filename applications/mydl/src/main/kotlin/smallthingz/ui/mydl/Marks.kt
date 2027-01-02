package smallthingz.ui.mydl

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.view.View
import androidx.core.graphics.ColorUtils
import smallthingz.ui.icons.MaterialRoundedIcon
import smallthingz.ui.icons.MaterialRoundedIconDrawable
import smallthingz.ui.components.NativeColorScheme
import kotlin.math.roundToInt

/** Decorative file art. The adjacent filename remains the accessibility label. */
internal object MydlMarks {
    private enum class Kind { Archive, Audio, Video, Picture, Document, Binary, Generic }

    fun file(context: Context, title: String, colors: NativeColorScheme): View {
        val kind = when (title.substringAfterLast('.', "").lowercase()) {
            "zip", "rar", "7z", "gz", "tgz", "tar", "xz", "bz2", "zst" -> Kind.Archive
            "mp3", "ogg", "opus", "wav", "aac", "m4a", "flac" -> Kind.Audio
            "mp4", "mov", "webm", "mkv", "m4v", "avi" -> Kind.Video
            "png", "svg", "webp", "jpg", "jpeg", "avif", "heic", "gif" -> Kind.Picture
            "txt", "pdf", "epub", "odt", "doc", "docx", "csv", "md" -> Kind.Document
            "bin", "iso", "apk", "exe", "deb", "rpm", "torrent" -> Kind.Binary
            else -> Kind.Generic
        }
        return Art(context, colors, kind)
    }

    fun empty(context: Context, colors: NativeColorScheme): View = Art(context, colors, null)

    private class Art(context: Context, private val colors: NativeColorScheme, private val kind: Kind?) : View(context) {
        private val density = resources.displayMetrics.density
        private val w = if (kind == null) 230 else 40
        private val h = if (kind == null) 128 else 40
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            strokeJoin = Paint.Join.ROUND
            strokeCap = Paint.Cap.ROUND
        }
        private val path = Path()
        private val glyph = when (kind) {
            Kind.Generic -> MaterialRoundedIcon.Download
            else -> null
        }?.let { MaterialRoundedIconDrawable(it, density, colors.primary) }

        override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
            setMeasuredDimension(resolveSize((w*density).roundToInt(), widthMeasureSpec),
                resolveSize((h*density).roundToInt(), heightMeasureSpec))
        }

        private fun fill(tint: Int) {
            paint.color = tint
            paint.style = Paint.Style.FILL
        }

        private fun line(tint: Int, thickness: Float) {
            paint.color = tint
            paint.style = Paint.Style.STROKE
            paint.strokeWidth = thickness
        }

        override fun onDraw(canvas: Canvas) {
            val unit = minOf(width / w.toFloat(), height / h.toFloat())
            canvas.save()
            canvas.translate((width-w*unit)/2, (height-h*unit)/2)
            canvas.scale(unit, unit)
            if (kind == null) landing(canvas) else file(canvas, kind)
            canvas.restore()
        }

        private fun file(c: Canvas, type: Kind) {
            val base = when (type) {
                Kind.Video, Kind.Binary -> colors.tertiary
                Kind.Document -> colors.error
                Kind.Archive -> if (ColorUtils.calculateLuminance(colors.surface) < .5) 0xffe8bf80.toInt() else 0xff845618.toInt()
                Kind.Picture -> colors.secondary
                else -> colors.primary
            }
            val tint = ColorUtils.blendARGB(base, colors.onSurface, .10f)
            fill(ColorUtils.blendARGB(colors.surface, tint, .16f))
            c.drawRoundRect(0f,0f,40f,40f,13f,13f,paint)
            glyph?.let {
                it.setTint(tint)
                it.setBounds(8,8,32,32)
                it.draw(c)
                return
            }
            line(tint, 2f)
            when (type) {
                Kind.Video -> {
                    c.drawRoundRect(9f,11f,31f,29f,3f,3f,paint)
                    for (x in listOf(14f, 26f)) {
                        c.drawLine(x,12f,x,28f,paint)
                        for (y in listOf(17f,23f)) c.drawLine(x,y,if (x == 14f) 10f else 30f,y,paint)
                    }
                    c.drawLine(14f,20f,26f,20f,paint)
                }
                Kind.Audio -> {
                    line(tint,2.7f)
                    for (i in 0..4) {
                        val x = 10f + 5f*i
                        val extent = when(i) { 0 -> 3f; 1 -> 7f; 2 -> 10f; 3 -> 5f; else -> 2f }
                        c.drawLine(x,20f-extent,x,20f+extent,paint)
                    }
                }
                Kind.Archive, Kind.Document -> {
                    c.drawRoundRect(12f,10f,28f,30f,3f,3f,paint)
                    if (type == Kind.Archive) {
                        fill(tint)
                        repeat(4) { i ->
                            val x = if (i % 2 == 0) 17f else 20f
                            c.drawRect(x,11f+2.5f*i,x+3f,13.5f+2.5f*i,paint)
                        }
                        c.drawRoundRect(17f,22f,23f,26f,1f,1f,paint)
                    } else {
                        c.drawLine(16f,16f,24f,16f,paint)
                        c.drawLine(16f,20f,24f,20f,paint)
                        c.drawLine(16f,24f,21f,24f,paint)
                    }
                }
                Kind.Binary -> {
                    c.drawCircle(20f,20f,10f,paint)
                    c.drawCircle(20f,20f,2.5f,paint)
                    c.drawArc(13.5f,13.5f,26.5f,26.5f,195f,56f,false,paint)
                }
                Kind.Picture -> {
                    c.drawRoundRect(10f,11f,30f,29f,3f,3f,paint)
                    c.drawCircle(16f,17f,1f,paint)
                    path.rewind()
                    path.moveTo(11f,26f)
                    path.lineTo(16f,22f)
                    path.lineTo(19f,24f)
                    path.lineTo(25f,18f)
                    path.lineTo(30f,23f)
                    c.drawPath(path,paint)
                }
                else -> Unit
            }
        }

        private fun landing(c: Canvas) {
            // Two sheets fanned behind a folded inbox. All colors follow Material roles.
            val sky = colors.primary
            val paper = colors.tertiary
            c.save()
            c.rotate(-22f,84f,64f)
            fill(colors.tertiaryContainer)
            c.drawRoundRect(48f,23f,117f,98f,11f,11f,paint)
            line(colors.onTertiaryContainer, 3.5f)
            c.drawLine(61f,39f,91f,39f,paint)
            c.drawLine(61f,49f,82f,49f,paint)
            c.drawLine(61f,59f,74f,59f,paint)
            c.restore()
            c.save()
            c.rotate(20f,149f,64f)
            fill(colors.secondaryContainer)
            c.drawRoundRect(119f,24f,185f,98f,11f,11f,paint)
            fill(colors.onSecondaryContainer)
            c.drawCircle(167f,40f,6f,paint)
            path.rewind()
            path.moveTo(128f,72f)
            path.lineTo(146f,46f)
            path.lineTo(159f,63f)
            path.lineTo(168f,54f)
            path.lineTo(181f,72f)
            path.close()
            c.drawPath(path,paint)
            c.restore()
            fill(sky)
            c.drawRoundRect(80f,7f,150f,94f,16f,16f,paint)
            line(colors.onPrimary, 7f)
            c.drawLine(115f,26f,115f,58f,paint)
            path.rewind()
            path.moveTo(100f,45f)
            path.lineTo(115f,60f)
            path.lineTo(130f,45f)
            c.drawPath(path,paint)
            fill(colors.primaryContainer)
            path.rewind()
            path.moveTo(51f,77f)
            path.quadTo(51f,72f,57f,72f)
            path.lineTo(89f,72f)
            path.cubicTo(99f,72f,95f,88f,110f,88f)
            path.lineTo(120f,88f)
            path.cubicTo(135f,88f,131f,72f,141f,72f)
            path.lineTo(173f,72f)
            path.quadTo(179f,72f,179f,77f)
            path.lineTo(173f,107f)
            path.quadTo(171f,119f,159f,119f)
            path.lineTo(71f,119f)
            path.quadTo(59f,119f,57f,107f)
            path.close()
            c.drawPath(path,paint)
            line(colors.onPrimaryContainer, 4f)
            c.drawLine(103f,103f,127f,103f,paint)
            line(paper, 3f)
            c.drawLine(22f,49f,31f,54f,paint)
            c.drawLine(22f,68f,29f,67f,paint)
            c.drawLine(208f,49f,199f,54f,paint)
            c.drawLine(208f,68f,201f,67f,paint)
        }
    }
}
