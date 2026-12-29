package app.smallthingz.bettermail

import android.content.Context
import android.graphics.Rect
import android.view.MenuItem
import android.view.View
import android.widget.LinearLayout
import android.widget.ScrollView
import androidx.core.view.doOnNextLayout
import androidx.core.view.children
import androidx.core.view.isVisible
import smallthingz.ui.components.NativeGroupLayout
import smallthingz.ui.components.NativeSettingsRow
import smallthingz.ui.components.NativeText
import smallthingz.ui.email.NativeSearchView
import smallthingz.ui.email.MailSettingResult as Result

internal fun View.revealSetting() {
    post {
        if (isShown) {
            requestFocus()
            requestRectangleOnScreen(Rect(0, 0, width, height))
            if (android.animation.ValueAnimator.areAnimatorsEnabled()) {
                alpha = 0.55f
                animate().alpha(1f).setDuration(360).start()
            }
        }
    }
}

internal class SettingsSearch(private val ui: MainActivity, private val body: LinearLayout) :
    NativeSearchView.OnQueryTextListener, MenuItem.OnActionExpandListener, AutoCloseable {
    private val entries = mutableListOf<Result>()
    private val history = SettingsSearchHistory(ui)
    private val editor = NativeSearchView(ui).apply { queryHint = "Search settings" }
    private val recipe = ui.controls.uiAppearance.groupSurfaces.settingsGroup
    private val group = recipe.create(ui).also { recipe.bind(it, ui.palette) }
    private val empty = NativeText(ui, ui.palette.pageControls).apply {
        text = "No settings found"
        accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
    }
    private val rows = mutableListOf<NativeSettingsRow>()
    private var item: MenuItem? = null
    private var active = false
    private var original = emptyList<View>()
    private var previousFocus: View? = null
    private var offset = 0
    private var session = 0

    fun add(title: String, detail: String? = null, action: () -> Unit) {
        entries += Result(title, detail, open = action)
    }

    fun addAccount(user: String, host: String, action: () -> Unit) {
        entries += Result(user, host, account = true, open = action)
    }

    fun attach() {
        group.isVisible = false
        empty.isVisible = false
        body.addView(group, -1, -2)
        body.addView(empty, -1, -2)
        editor.setOnQueryTextListener(this)
        item = ui.toolbar.menu.add("Search settings").apply {
            setIcon(R.drawable.ic_search)
            setShowAsAction(MenuItem.SHOW_AS_ACTION_IF_ROOM or MenuItem.SHOW_AS_ACTION_COLLAPSE_ACTION_VIEW)
            actionView = editor
            setOnActionExpandListener(this@SettingsSearch)
        }
    }

    fun collapse() = active && item?.collapseActionView() == true

    override fun onMenuItemActionExpand(item: MenuItem): Boolean {
        if (this.item !== item || !body.isAttachedToWindow || active) return false
        active = true
        session++
        previousFocus = ui.currentFocus
        val scroll = body.parent as? ScrollView
        offset = scroll?.scrollY ?: 0
        scroll?.scrollTo(0, 0)
        original = body.children.filter { it.isVisible }.toList()
        original.forEach { it.isVisible = false }
        refresh()
        return true
    }

    override fun onMenuItemActionCollapse(item: MenuItem): Boolean {
        if (this.item !== item || !active) return true
        active = false
        group.isVisible = false
        empty.isVisible = false
        original.forEach { it.isVisible = true }
        original = emptyList()
        val owner = session
        val focus = previousFocus
        previousFocus = null
        // The results may have shrunk the scroll range to zero. Restore after remeasurement.
        (body.parent as? ScrollView)?.doOnNextLayout { scroll ->
            if (session == owner && this.item === item && !active && body.isShown) {
                focus?.takeIf { it.isShown }?.requestFocus()
                scroll.scrollTo(0, offset)
            }
        }
        return true
    }

    override fun onQueryTextChange(query: String): Boolean {
        if (active) refresh()
        return true
    }

    override fun onQueryTextSubmit(query: String): Boolean {
        editor.clearFocus()
        return true
    }

    private fun matches(query: String) = entries.filter { it.matches(query) }

    private fun refresh() {
        val query = editor.query.toString().trim()
        val results = if (query.isEmpty()) {
            val recent = history.read().filter { matches(it).isNotEmpty() }
            recent.map { term -> Result(term, null) { editor.setQuery(term, false) } } +
                if (recent.isEmpty()) emptyList() else listOf(Result("Clear search history", null) {
                    history.clear()
                    refresh()
                })
        } else matches(query)
        while (rows.size > results.size) group.removeRow(rows.removeAt(rows.lastIndex))
        results.forEachIndexed { index, result ->
            val row = rows.getOrNull(index) ?: NativeSettingsRow(ui, ui.palette.settingsControls).also {
                rows.add(it)
                group.addRow(it, NativeGroupLayout.LayoutParams(-1, -2).apply { dividerTop = index > 0 })
            }
            row.bind(result.title, result.detail, onClick = {
                if (active && row.isShown && rows.getOrNull(index) === row && editor.query.toString().trim() == query) {
                    if (query.isEmpty()) result.open()
                    else if (collapse()) {
                        val owner = session
                        // Let the settings list regain its position before revealing a row or leaving it.
                        body.doOnNextLayout {
                            body.post {
                                if (session == owner && !active && body.isShown)
                                    result.activate(query, history::remember)
                            }
                        }
                    }
                }
            })
        }
        group.isVisible = results.isNotEmpty()
        empty.isVisible = query.isNotEmpty() && results.isEmpty()
    }

    override fun close() {
        session++
        active = false
        previousFocus = null
        editor.setOnQueryTextListener(null)
        item?.setOnActionExpandListener(null)
        item = null
    }
}

private class SettingsSearchHistory(context: Context) {
    private val preferences = context.getSharedPreferences("preferenceSearch", Context.MODE_PRIVATE)

    fun read(): List<String> = (0 until preferences.getInt("history_size", 0).coerceIn(0, 5))
        .mapNotNull { preferences.getString("history_$it", null)?.takeIf(String::isNotEmpty) }

    fun remember(query: String) {
        if (query.isEmpty()) return
        val previous = read()
        if (query in previous) return
        save((listOf(query) + previous).take(5))
    }

    fun clear() = save(emptyList())

    private fun save(values: List<String>) {
        preferences.edit().apply {
            putInt("history_size", values.size)
            for (index in 0 until 5) {
                if (index < values.size) putString("history_$index", values[index]) else remove("history_$index")
            }
        }.apply()
    }
}
