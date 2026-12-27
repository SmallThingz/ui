package smallthingz.ui.email

/**
 * Only the Rust passive reader emits this paired linked-image fallback. The
 * stream owns the replacement boundary, not the link itself; the reader's
 * normal user-gesture and link confirmation policy is unchanged.
 */
object ReaderImageFallback {
    private const val OPEN = "<!--bm-link-fallback-->"
    private const val CLOSE = "<!--/bm-link-fallback-->"
    private const val MAX_PAIR = 16 * 1024
    private const val ACTION = "<a href=\""
    private const val RASTER = "<img src=\"data:image/"
    private val rasterTypes = listOf("png;base64,", "jpeg;base64,", "gif;base64,", "webp;base64,")
    private val styleTail = Regex("(?:width:[0-9]{1,4}px;|max-height:[0-9]{1,4}px;)?(?:padding:[0-9]{1,2}px [0-9]{1,2}px [0-9]{1,2}px [0-9]{1,2}px;)?")
    private val aligned = listOf("left", "center", "right").map {
        "<p align=\"$it\" style=\"margin:0;max-width:100%;\">"
    }

    data class Decision(val nextBodyOffset: Int, val emitReplacement: Boolean)

    /**
     * [bodyOffset] follows the image marker comment, [start..end) is its
     * existing bounded, line-framed cache/consent response. Ordinary markers
     * retain their old stream behavior. A paired label is retired only when
     * the line contains the exact same typed alignment, href and escaped alt
     * on a concrete inline raster. Empty/mismatched lines leave it readable.
     */
    fun decide(body: String, bodyOffset: Int, images: String, start: Int, end: Int): Decision {
        val keep = Decision(bodyOffset, false)
        if (bodyOffset !in 0..body.length || start !in 0..images.length || end !in start..images.length)
            return keep
        if (!body.startsWith(OPEN, bodyOffset)) return Decision(bodyOffset, true)
        if (start == end) return keep

        // Only this small, typed pair is inspected; not the entire message,
        // nor a copied base64 image. A malformed pair never consumes text.
        val window = body.substring(bodyOffset, bodyOffset + minOf(MAX_PAIR, body.length - bodyOffset))
        val closeAt = window.indexOf(CLOSE, OPEN.length)
        if (closeAt < 0) return keep
        val content = window.substring(OPEN.length, closeAt)
        val align = aligned.firstOrNull { content.startsWith(it) }.orEmpty()
        if (!content.startsWith(ACTION, align.length)) return keep
        val hrefStart = align.length + ACTION.length
        val hrefEnd = content.indexOf("\">", hrefStart)
        if (hrefEnd <= hrefStart) return keep
        val href = content.substring(hrefStart, hrefEnd)
        if (href.any { it == '<' || it == '>' || it == '"' || it == '\r' || it == '\n' }) return keep
        val labelAt = hrefEnd + 2
        val suffix = "</a>" + if (align.isNotEmpty()) "</p>" else ""
        if (!content.endsWith(suffix) || content.length - suffix.length <= labelAt) return keep
        val label = content.substring(labelAt, content.length - suffix.length)
        if (label.any { it == '<' || it == '>' || it == '"' || it == '\r' || it == '\n' }) return keep

        val prefix = content.substring(0, labelAt) + RASTER
        if (end - start < prefix.length || !images.startsWith(prefix, start)) return keep
        val typeAt = start + prefix.length
        val type = rasterTypes.firstOrNull { images.startsWith(it, typeAt) } ?: return keep
        val bytesAt = typeAt + type.length
        // The native image writer admits the raster; compare the image's
        // exact emitted metadata without allocating a second image string.
        val quote = images.indexOf('"', bytesAt)
        if (quote <= bytesAt || quote >= end) return keep
        val attrs = "\" alt=\"$label\" style=\"box-sizing:border-box;max-width:100%;height:auto;vertical-align:middle;"
        val ending = "\">" + suffix
        if (end - quote < attrs.length + ending.length ||
            !images.startsWith(attrs, quote) || !images.startsWith(ending, end - ending.length)) return keep
        val tailStart = quote + attrs.length
        val tailEnd = end - ending.length
        if (tailEnd - tailStart > 128 || !styleTail.matches(images.substring(tailStart, tailEnd))) return keep
        return Decision(bodyOffset + closeAt + CLOSE.length, true)
    }
}
