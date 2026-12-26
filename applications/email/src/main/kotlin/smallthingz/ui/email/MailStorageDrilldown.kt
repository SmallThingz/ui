package smallthingz.ui.email

/** One category at a time. A rescan can shrink the current page after removal. */
class MailStorageDrilldown<C : Any> {
    var category: C? = null
        private set
    private var page = 0

    fun open(value: C) {
        category = value
        page = 0
    }

    fun back(): Boolean {
        if (category == null) return false
        category = null
        page = 0
        return true
    }

    data class Window<T>(val start: Int, val rows: List<T>, val total: Int) {
        val end get() = start + rows.size
        val hasPrevious get() = start > 0
        val hasNext get() = end < total
    }

    fun move(step: Int) {
        page += step
    }

    fun <T> window(entries: List<T>): Window<T> {
        val last = entries.lastIndex.coerceAtLeast(0) / PAGE_SIZE
        page = page.coerceIn(0, last)
        val start = page * PAGE_SIZE
        return Window(start, entries.subList(start, minOf(start + PAGE_SIZE, entries.size)), entries.size)
    }

    private companion object { const val PAGE_SIZE = 40 }
}
