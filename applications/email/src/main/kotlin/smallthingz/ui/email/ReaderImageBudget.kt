package smallthingz.ui.email

/** Bounded marker prefix, with a distinct deterministic omission receipt. */
object ReaderImageBudget {
    const val MARKER = "<!--bm-image:"
    data class Selection(val markers: String, val limited: Boolean)
    fun select(body: String, start: Int): Selection {
        var at = start
        var count = 0
        val markers = buildString {
            repeat(32) {
                val next = body.indexOf(MARKER, at)
                if (next < 0) return@buildString
                val end = body.indexOf("-->", next + MARKER.length)
                if (end < 0) return@buildString
                at = end + 3
                append(body, next, at).append('\n')
                count++
            }
        }
        val extra = if (count == 32) body.indexOf(MARKER, at) else -1
        return Selection(markers, extra >= 0 && body.indexOf("-->", extra + MARKER.length) >= 0)
    }
}
