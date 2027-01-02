package smallthingz.ui.mydl

import android.app.Activity
import android.content.res.Configuration
import android.os.Bundle
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.view.inputmethod.EditorInfo
import android.widget.LinearLayout
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat.Type
import androidx.core.view.isVisible
import androidx.core.widget.doAfterTextChanged
import smallthingz.ui.components.NativeChoice
import smallthingz.ui.components.NativeDeterminateLinearProgress
import smallthingz.ui.components.NativeAnchoredMenuRecipe
import smallthingz.ui.components.NativeToolbarMenuContent
import smallthingz.ui.components.NativeToolbarMenuModel
import smallthingz.ui.components.NativeToolbarMenuRow
import smallthingz.ui.components.NativeToolbarPopupHost
import smallthingz.ui.components.NativeToolbarPopupSide
import smallthingz.ui.icons.MaterialRoundedIcon
import smallthingz.ui.icons.MaterialRoundedIconDrawable
import smallthingz.ui.reverb.*
import smallthingz.ui.common.NativeApplicationAction
import smallthingz.ui.common.NativeApplicationColumn
import smallthingz.ui.common.NativeApplicationContentHost
import smallthingz.ui.common.NativeApplicationDesign
import smallthingz.ui.common.NativeApplicationFormScroll
import smallthingz.ui.common.NativeApplicationWidgets
import smallthingz.ui.components.NativeScreenTransition
import smallthingz.ui.text.NativeTypographyRole
import kotlin.math.roundToInt

/** Transfer queue shared by launcher, browser handoffs, and Android's share target. */
class Deck(private val host: Activity, private val actions: Actions) : NativeApplicationColumn(host) {
    interface Actions {
        fun preferences(): Preferences
        fun applyPreferences(settings: Preferences)
        fun openSource(): Boolean
        fun version(): String
        fun begin(link: String, lanes: Int, filename: String?)
        fun fetchName(link: String, callback: java.util.function.Consumer<String>)
        fun handleBack(enabled: Boolean)
        fun folder()
        fun torrent()
        fun composeLinkedDownload()
        fun checkLinkedDownloads()
        fun copyLink(id: String)
        fun shareFile(id: String)
        fun clipboardLink(): String?
    }

    enum class Action { Pause, Resume, Retry, Clear, Wait }

    data class Job(val id: String, val title: String, val source: String, val canCopy: Boolean, val state: String,
        val detail: String, val action: Action, val canOpen: Boolean,
        val connections: Int, val extract: Boolean, val path: String,
        val run: Runnable, val discard: Runnable) {
        val category get() = when (action) {
            Action.Pause, Action.Wait -> "Active"
            Action.Clear -> "Done"
            else -> "Stopped"
        }
    }

    private var prefs = actions.preferences()
    private val dark = when (prefs.appearance) {
        "Dark" -> true
        "Light" -> false
        else -> resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK ==
            Configuration.UI_MODE_NIGHT_YES
    }
    private val theme = ReverbDesign.theme(host, dark)
    private val colors = theme.palette
    private val scale = theme.density.density
    private val ui = NativeApplicationWidgets(host, theme.controls)
    private val scroll = NativeApplicationFormScroll(host)
    private val queue = NativeApplicationColumn(host)
    private val queueMotion = NativeScreenTransition(queue)
    private val empty = ui.text(secondary = true).apply { gravity = Gravity.CENTER }
    private val rows = mutableMapOf<String, Transfer>()
    private var jobs = mutableListOf<Job>()
    private var shown = emptyList<String>()
    private var category = "All"
    private var composer: Composer? = null
    private var panel: SettingsPanel? = null
    private var linkedPopup: NativeToolbarPopupHost? = null
    private val product = ReverbProductTopBar(host, theme, this)
    private val contextual = row()

    private fun dp(n: Int) = (n * scale).roundToInt()
    private fun icon(name: ReverbIcon) = ReverbIconDrawable(name, scale, colors.ink)
    private fun row() = LinearLayout(host).apply { gravity = Gravity.CENTER_VERTICAL }
    private fun LinearLayout.place(child: View, gap: Int = 0) =
        addView(child, LayoutParams(-1, -2).apply { topMargin = dp(gap) })

    private val filters = ui.settingsSegments { isShown && hasWindowFocus() && selected.isEmpty() }
    private val add = ui.button("New download", true) { compose() }.apply {
        setLeadingIcon(icon(ReverbIcon.Add))
    }
    private val queueActions = row().apply {
        addView(linkedButton(NativeToolbarPopupSide.ABOVE), LayoutParams(-2, -2))
        addView(add, LayoutParams(-2, -2).apply { marginStart = dp(6) })
    }
    private val welcome = NativeApplicationColumn(host).apply {
        gravity = Gravity.CENTER_HORIZONTAL
        addView(MydlMarks.empty(host, colors), LayoutParams(-2, -2))
        addView(ui.text("No downloads yet", heading = true).apply { gravity = Gravity.CENTER },
            LayoutParams(-2, -2).apply { topMargin = dp(16) })
        addView(ui.button("New download", true) { compose() }.apply {
            setLeadingIcon(icon(ReverbIcon.Add))
        }, LayoutParams(-2, -2).apply { topMargin = dp(24) })
        addView(row().apply {
            gravity = Gravity.CENTER
            addView(ui.button("Open torrent", NativeApplicationAction.ACCENT, actions::torrent)
                .apply { setLeadingIcon(deviceIcon()) })
            addView(linkedButton(NativeToolbarPopupSide.BELOW),
                LayoutParams(-2, -2).apply { marginStart = dp(6) })
        }, LayoutParams(-2, -2).apply { topMargin = dp(6) })
    }
    private val search = ui.input().apply {
        setSingleLine()
        imeOptions = EditorInfo.IME_ACTION_SEARCH or EditorInfo.IME_FLAG_NO_EXTRACT_UI
        setOnEditorActionListener { _, _, _ -> hideKeyboard(); true }
    }
    private val searchField = ui.labeledInput("Search downloads", search).apply {
        isVisible = false
        setTrailingContent(ui.icon(icon(ReverbIcon.Close), "Close search") { search(false) })
    }
    private val find = ui.icon(MaterialRoundedIconDrawable(MaterialRoundedIcon.Search, scale, colors.ink),
        "Search downloads") { search(true) }
    private fun deviceIcon() = icon(ReverbIcon.Library)
    private fun linkedButton(side: NativeToolbarPopupSide): View {
        lateinit var anchor: View
        anchor = ui.icon(MaterialRoundedIconDrawable(MaterialRoundedIcon.Devices, scale, colors.ink),
            "Linked downloads") { openLinked(anchor, side) }
        return anchor
    }
    private fun openLinked(anchor: View, side: NativeToolbarPopupSide) {
        linkedPopup?.close()
        lateinit var popup: NativeToolbarPopupHost
        val content = NativeToolbarMenuContent(host, theme.density, theme.fontResolver, colors,
            NativeApplicationDesign.appearance, NativeToolbarMenuModel(rows = listOf(
                NativeToolbarMenuRow("send", "Send a link",
                    icon = MaterialRoundedIconDrawable(MaterialRoundedIcon.Share, scale, colors.ink)),
                NativeToolbarMenuRow("check", "Check requests",
                    icon = MaterialRoundedIconDrawable(MaterialRoundedIcon.Download, scale, colors.ink)),
            ))) { id ->
            popup.acceptAction {
                when (id) {
                    "send" -> actions.composeLinkedDownload()
                    "check" -> actions.checkLinkedDownloads()
                    else -> Unit
                }
            }
        }
        popup = NativeToolbarPopupHost(anchor, content, theme.density, colors, NativeAnchoredMenuRecipe.Default,
            preferredSide = { side }, desiredWidthPx = { dp(220) },
            minimumPanelHeightPx = { content.minimumBodyHeightPx + dp(16) },
            gapPx = dp(4), marginPx = dp(8),
            canUse = { !host.isFinishing && !host.isDestroyed && selected.isEmpty() },
            onRetired = {
                content.close()
                if (linkedPopup === popup) linkedPopup = null
            })
        linkedPopup = popup
        popup.show()
    }
    private val filterRow = row().apply {
        addView(filters, LayoutParams(0, -2, 1f))
        addView(find, LayoutParams(-2, -2).apply { marginStart = dp(6) })
    }

    private val selected = mutableSetOf<String>()
    private val count = ui.text(role = NativeTypographyRole.TITLE_LARGE)
    private val pause = ui.icon(icon(ReverbIcon.Pause), "Pause selected") { batch(Action.Pause) }
    private val resume = ui.icon(icon(ReverbIcon.Play), "Resume selected") {
        batch(Action.Resume, Action.Retry)
    }
    private val remove = ui.icon(icon(ReverbIcon.Delete), "Remove selected") {
        confirming = true
        render()
    }
    private val selection = row().apply {
        addView(ui.icon(icon(ReverbIcon.Close), "Cancel selection") { deselect() })
        addView(count, LayoutParams(0, -2, 1f).apply { marginStart = dp(8) })
        addView(ui.icon(icon(ReverbIcon.MultiSelect), "Select all visible") {
            selected.addAll(shown)
            render()
        })
        addView(pause)
        addView(resume)
        addView(remove)
    }
    private var confirming = false
    private val approval = ui.actionPair(
        ui.button("Keep") { confirming = false; render() },
        ui.button("Discard", NativeApplicationAction.DESTRUCTIVE) {
            val targets = jobs.filter { it.id in selected && it.category != "Active" }
            deselect()
            targets.forEach { it.discard.run() }
        },
    )

    private fun batch(vararg commands: Action) {
        val targets = jobs.filter { it.id in selected && it.action in commands }
        deselect()
        targets.forEach { it.run.run() }
    }

    private fun deselect() {
        selected.clear()
        confirming = false
        render()
    }

    private fun select(id: String) {
        if (searchField.isVisible) searchField.isVisible = false
        hideKeyboard()
        if (!selected.add(id)) selected.remove(id)
        confirming = false
        render()
    }

    private fun updateBack() = actions.handleBack(selected.isNotEmpty() ||
        searchField.isVisible || rows.values.any { it.open })

    fun back(): Boolean {
        when {
            confirming -> { confirming = false; render() }
            selected.isNotEmpty() -> deselect()
            rows.values.any { it.expand(false) } -> Unit
            searchField.isVisible -> search(false)
            else -> return false
        }
        return true
    }

    init {
        WindowCompat.setDecorFitsSystemWindows(host.window, false)
        host.window.setBackgroundDrawable(NativeApplicationDesign.windowBackdrop(colors))
        background = ui.background()
        WindowCompat.getInsetsController(host.window, host.window.decorView).apply {
            isAppearanceLightStatusBars = !dark
            isAppearanceLightNavigationBars = !dark
        }
        ViewCompat.setOnApplyWindowInsetsListener(this) { _, insets ->
            val mask = Type.systemBars() or Type.displayCutout()
            val bars = insets.getInsets(if (searchField.isVisible) mask or Type.ime() else mask)
            setPadding(bars.left, bars.top, bars.right, bars.bottom)
            insets
        }
        gravity = Gravity.CENTER_HORIZONTAL
        bindHeader()
        place(product)
        contextual.apply {
            addView(searchField, LayoutParams(0, -2, 1f))
            addView(selection, LayoutParams(-1, -2))
            addView(approval, LayoutParams(-1, -2))
        }
        place(contextual)
        scroll.isFillViewport = true
        addView(scroll, LayoutParams(-1, 0, 1f))
        addView(queueActions, LayoutParams(-2, -2).apply {
            gravity = Gravity.END
            marginEnd = dp(20)
            topMargin = dp(8)
            bottomMargin = dp(20)
        })
        search.doAfterTextChanged { render() }
        filters.onSelectionRequest = { category = it; render(); true }
        scroll.body.apply {
            clipToPadding = false
            setPaddingRelative(dp(16), dp(4), dp(16), dp(24))
            place(welcome)
            place(filterRow, 8)
            addView(queue, LayoutParams(-1, -2).apply {
                topMargin = dp(12)
                marginStart = -dp(10)
                marginEnd = -dp(10)
            })
            place(empty, 32)
        }
        render()
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val width = (MeasureSpec.getSize(widthMeasureSpec) - paddingLeft - paddingRight)
            .coerceIn(0, dp(720))
        contextual.layoutParams.width = width
        scroll.layoutParams.width = width
        super.onMeasure(widthMeasureSpec, heightMeasureSpec)
    }

    private fun bindHeader() {
        contextual.setPaddingRelative(dp(16), dp(6), dp(16), dp(6))
        product.bind(
            theme, ReverbProductIdentity.Launcher(host.applicationInfo.icon),
            "About MyDL", {
                val details = ReverbAboutDetails("MyDL", actions.version(), "Shared UI source",
                    "SmallThingz/ui", "Unable to open GitHub")
                product.openAbout(theme, details, "About MyDL", actions::openSource)
            },
            ReverbHeaderAction("Open downloads folder", actions::folder, icon = ReverbIcon.Folder),
            ReverbHeaderAction("Settings", { settings() }),
            circularLauncherOutline = true,
        )
    }

    private fun settings(initial: Preferences = prefs) {
        if (panel != null || composer != null || host.isFinishing || host.isDestroyed) return
        panel = SettingsPanel(host, product, theme, initial, { new ->
            prefs = new
            actions.applyPreferences(new)
            render()
        }, { panel = null })
        panel?.show()
    }

    fun torrentUnavailable() {
        if (composer == null) compose()
        composer?.torrentUnavailable()
    }

    private fun hideKeyboard() {
        host.currentFocus?.clearFocus()
        WindowCompat.getInsetsController(host.window, host.window.decorView).hide(Type.ime())
    }

    private fun search(open: Boolean) {
        searchField.isVisible = open
        if (open) {
            render()
            search.requestFocus()
            WindowCompat.getInsetsController(host.window, search).show(Type.ime())
        } else {
            search.setText("")
            hideKeyboard()
        }
        scroll.smoothScrollTo(0, 0)
    }

    private fun compose(initial: String = "", restored: Bundle? = null) {
        if (host.isFinishing || host.isDestroyed) return
        panel?.dismiss()
        panel = null
        product.closeAbout()
        composer?.dismiss()
        selected.clear()
        if (searchField.isVisible) search(false)
        render()
        val callbacks = object : Actions by actions {
            override fun begin(link: String, lanes: Int, filename: String?) {
                category = "All"
                actions.begin(link, lanes, filename)
                scroll.smoothScrollTo(0, 0)
            }
        }
        lateinit var next: Composer
        next = Composer(host, theme, callbacks, prefs.defaults, initial, restored) {
            if (composer === next) composer = null
        }
        composer = next
        next.show()
    }

    fun link(value: String) {
        if (prefs.defaults.ask || downloadUri(value, host) == null) {
            if (isAttachedToWindow) compose(value) else post { compose(value) }
            return
        }
        composer?.dismiss()
        category = "All"
        if (searchField.isVisible) search(false)
        actions.begin(value, prefs.defaults.lanes, null)
        scroll.smoothScrollTo(0, 0)
    }

    fun save(out: Bundle) {
        if (searchField.isVisible || search.text.isNotEmpty()) out.putString("query", search.text.toString())
        out.putString("filter", category)
        composer?.let { out.putBundle("composer", it.save()) }
        panel?.let { out.putBundle("panel", it.values().bundle()) }
    }

    fun restore(state: Bundle) {
        searchField.isVisible = state.containsKey("query")
        search.setText(state.getString("query", ""))
        category = state.getString("filter", "All")
        render()
        state.getBundle("composer")?.let { post { compose(restored = it) } }
        state.getBundle("panel")?.let { post { settings(Preferences.from(it)) } }
    }

    fun dispose() {
        linkedPopup?.close()
        composer?.dismiss()
        panel?.dismiss()
        product.closeAbout()
    }

    fun submit(next: List<Job>) {
        jobs = next.toMutableList()
        if (jobs.isEmpty()) {
            category = "All"
            if (searchField.isVisible) search(false)
        }
        render()
    }

    // Ordinary active progress changes neither ordering, filtering, action
    // callbacks nor selection. Keep the current row and avoid rebuilding the
    // whole queue; state/action transitions still take the normal submit path.
    fun updateProgress(id: String, state: String): Boolean {
        if (state == "Saving" || state == "Pausing" || state == "Complete" ||
            state == "Paused" || state.startsWith("Stopped")) return false
        val index = jobs.indexOfFirst { it.id == id }
        if (index < 0) return false
        val job = jobs[index]
        if (job.action != Action.Pause) return false
        if (job.state == state) return true
        val updated = job.copy(state = state)
        jobs[index] = updated
        rows[id]?.let { row ->
            val visibleIndex = if (selected.isEmpty()) -1 else shown.indexOf(id)
            row.bind(updated, visibleIndex >= 0 && shown.getOrNull(visibleIndex - 1) in selected,
                visibleIndex >= 0 && shown.getOrNull(visibleIndex + 1) in selected)
        }
        return true
    }

    private fun render() {
        val chosen = jobs.filter { it.id in selected }
        selected.retainAll(chosen.map { it.id }.toSet())
        val selecting = selected.isNotEmpty()
        if (!selecting || chosen.any { it.category == "Active" }) confirming = false
        selection.isVisible = selecting && !confirming
        approval.isVisible = confirming
        count.text = "${selected.size} / ${shown.size}"
        pause.isVisible = chosen.any { it.action == Action.Pause }
        resume.isVisible = chosen.any { it.category == "Stopped" }
        remove.isVisible = chosen.none { it.category == "Active" }
        if (!selecting && search.text.isNotEmpty() && jobs.isNotEmpty()) searchField.isVisible = true
        val searching = searchField.isVisible
        welcome.isVisible = jobs.isEmpty()
        scroll.body.gravity = if (welcome.isVisible) Gravity.CENTER else Gravity.TOP
        product.isVisible = !selecting && !searching
        contextual.isVisible = !product.isVisible
        find.isVisible = !searching
        queueActions.isVisible = !selecting && !searching && jobs.isNotEmpty()
        filterRow.isVisible = jobs.isNotEmpty()
        if (filterRow.isVisible) {
            filterRow.alpha = if (selecting) 0.5f else 1f
            find.isEnabled = !selecting
            filters.isEnabled = !selecting
            filters.bind(listOf("All", "Active", "Stopped", "Done").map { NativeChoice(it, it) },
                category, colors.settingsControls, scale)
        }
        val query = search.text.toString().trim()
        val ordered = if (prefs.activeFirst) jobs.sortedBy { it.category != "Active" } else jobs
        val visible = ordered.filter {
            it.id in selected || (category == "All" || it.category == category) &&
                (it.title.contains(query, true) || it.source.contains(query, true))
        }
        val ids = visible.map { it.id }
        if (ids != shown) {
            val keep = ids.toSet()
            for (id in shown) if (id !in keep) queue.removeView(rows.remove(id)!!)
            visible.forEachIndexed { index, job ->
                val item = rows.getOrPut(job.id) { Transfer(job.title) }
                if (queue.getChildAt(index) !== item) {
                    queue.removeView(item)
                    queue.addView(item, index, LayoutParams(-1, -2))
                }
            }
            shown = ids
        }
        visible.forEachIndexed { index, job ->
            rows.getValue(job.id).bind(job, ids.getOrNull(index - 1) in selected,
                ids.getOrNull(index + 1) in selected)
        }
        queue.isVisible = ids.isNotEmpty()
        queueMotion.transitionTo(category)
        updateBack()
        empty.isVisible = ids.isEmpty() && jobs.isNotEmpty()
        if (empty.isVisible) empty.text = when {
            query.isNotEmpty() -> "No matching downloads"
            category == "Active" -> "No active downloads"
            category == "Stopped" -> "No paused or failed downloads"
            else -> "No completed downloads"
        }
    }

    private inner class Transfer(name: String) : NativeApplicationColumn(host) {
        private val title = ui.text(role = NativeTypographyRole.TITLE_MEDIUM).apply {
            maxLines = 2
            ellipsize = TextUtils.TruncateAt.END
        }
        private val origin = ui.text(secondary = true, role = NativeTypographyRole.BODY_MEDIUM).apply {
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        }
        private val stats = ui.text(secondary = true, role = NativeTypographyRole.BODY_MEDIUM)
        private val bar = NativeDeterminateLinearProgress(host, colors.primary,
            colors.pageControls.outline, scale).apply { showStopIndicator = false }
        private val percentText = ui.text(role = NativeTypographyRole.TITLE_SMALL)
        private val meter = row().apply {
            addView(bar, LayoutParams(0, -2, 1f).apply { marginEnd = dp(12) })
            percentText.gravity = Gravity.END
            percentText.minimumWidth = (44 * resources.displayMetrics.scaledDensity).roundToInt()
            addView(percentText)
        }
        private val line = row()
        private var bound: Job? = null

        val open get() = details.isVisible
        private val highlight = android.graphics.drawable.GradientDrawable().apply {
            cornerRadius = dp(16).toFloat()
            setColor(androidx.core.graphics.ColorUtils.setAlphaComponent(this@Deck.colors.primary, 28))
        }
        private val check = ui.icon(ReverbIconDrawable(ReverbIcon.Checked, scale, colors.primary), "Deselect") {
            bound?.let { select(it.id) }
        }
        private val mark = MydlMarks.file(host, name, colors)
        private val details = NativeApplicationColumn(host).apply { isVisible = false }
        private val motion = NativeScreenTransition(this)
        private val settings = ui.text(role = NativeTypographyRole.BODY_MEDIUM)
        private val source = ui.text(secondary = true, role = NativeTypographyRole.BODY_MEDIUM)
        private val copy = ui.button("Copy link", NativeApplicationAction.ACCENT, ::copySource)
            .apply { setLeadingIcon(icon(ReverbIcon.Copy)) }
        private val discard = ui.button("Discard", NativeApplicationAction.DESTRUCTIVE_TEXT) {
            if (bound?.action == Action.Clear) bound?.discard?.run() else confirm(true)
        }
        private val share = ui.icon(icon(ReverbIcon.Share), "Share file") {
            bound?.let { actions.shareFile(it.id) }
        }
        private val controls = row().apply {
            addView(share)
            addView(copy)
            addView(discard)
        }
        private val confirmation = ui.actionPair(
            ui.button("Keep") { confirm(false) },
            ui.button("Discard", NativeApplicationAction.DESTRUCTIVE) { bound?.discard?.run() },
        ).apply { isVisible = false }

        init {
            setPaddingRelative(dp(14), dp(14), dp(10), dp(14))
            line.addView(NativeApplicationContentHost(host).apply {
                addView(mark)
                addView(check, android.widget.FrameLayout.LayoutParams(-1, -1))
            }, LayoutParams(dp(40), dp(40)).apply { marginEnd = dp(12) })
            line.addView(NativeApplicationColumn(host).apply {
                place(title)
                place(origin, 2)
            }, LayoutParams(0, -2, 1f))
            place(line)
            place(meter, 4)
            place(stats, 2)
            details.place(source)
            details.place(settings, 4)
            details.place(controls, 4)
            details.place(confirmation, 4)
            place(details, 8)
            motion.transitionTo(false to false)
            setOnClickListener {
                if (selected.isEmpty()) expand(!open) else bound?.let { select(it.id) }
            }
            setOnLongClickListener {
                if (composer != null) false else {
                    bound?.let { select(it.id) }
                    true
                }
            }
        }

        fun expand(open: Boolean): Boolean {
            if (details.isVisible == open) return false
            details.isVisible = open
            title.maxLines = if (open) Int.MAX_VALUE else 2
            ViewCompat.setStateDescription(this, if (open) "Details expanded" else "Details collapsed")
            confirm(false)
            updateBack()
            return true
        }

        private fun copySource() {
            actions.copyLink(bound?.id ?: return)
            ui.bindButton(copy, true, label = "Copied")
            postDelayed({ ui.bindButton(copy, true, label = "Copy link") }, 1500)
        }

        private fun confirm(show: Boolean) {
            controls.isVisible = !show
            confirmation.isVisible = show
            motion.transitionTo(details.isVisible to show)
        }

        private fun updateAction(job: Job) {
            if (line.childCount > 2) line.removeViewAt(2)
            val glyph = when (job.action) {
                Action.Pause -> ReverbIcon.Pause
                Action.Resume -> ReverbIcon.Play
                Action.Retry -> ReverbIcon.Reset
                Action.Clear -> if (job.canOpen) ReverbIcon.Eye else ReverbIcon.Folder
                Action.Wait -> null
            }
            val verb = if (job.action == Action.Clear) "Open" else job.action.toString()
            val control = ui.icon(glyph?.let(::icon), "$verb ${job.title}") { bound?.run?.run() }
            control.visibility = if (glyph == null) View.INVISIBLE else View.VISIBLE
            line.addView(control, LayoutParams(dp(48), dp(48)))
            discard.isVisible = job.action !in listOf(Action.Pause, Action.Wait)
            ui.bindButton(discard, true, label = if (job.action == Action.Clear) "Remove from list" else "Discard")
            confirm(false)
        }

        fun bind(job: Job, joinsAbove: Boolean, joinsBelow: Boolean) {
            isSelected = job.id in selected
            if (isSelected) {
                val top = if (joinsAbove) 0f else dp(16).toFloat()
                val bottom = if (joinsBelow) 0f else dp(16).toFloat()
                highlight.cornerRadii = floatArrayOf(top,top,top,top,bottom,bottom,bottom,bottom)
            }
            background = if (isSelected) highlight else null
            check.isVisible = isSelected
            mark.isVisible = !check.isVisible
            if (selected.isNotEmpty()) expand(false)
            val previous = bound
            bound = job
            if (previous?.title != job.title || previous.action != job.action ||
                previous.canOpen != job.canOpen) {
                title.text = job.title
                updateAction(job)
            }
            line.getChildAt(2).visibility = if (selected.isNotEmpty() || job.action == Action.Wait)
                View.INVISIBLE else View.VISIBLE
            if (previous?.state == job.state && previous.detail == job.detail &&
                previous.source == job.source && previous.action == job.action && previous.path == job.path) return
            val state = when {
                job.state == "Stopped · paused" -> "Paused"
                job.action == Action.Retry -> job.state.removePrefix("Stopped · ")
                    .replaceFirstChar { it.uppercase() }
                else -> job.state
            }
            val tint = when (job.action) {
                Action.Pause, Action.Wait -> colors.primary
                Action.Resume -> if (dark) 0xffeec07c.toInt() else 0xff815400.toInt()
                Action.Clear -> if (dark) 0xff95cfb2.toInt() else 0xff246148.toInt()
                Action.Retry -> colors.error
            }
            origin.setTextColor(tint)
            stats.setTextColor(tint)
            val detail = listOf(state, job.detail).filter { it.isNotBlank() }.joinToString(" · ")
            val percent = percentage.find(detail)?.groupValues?.get(1)?.toIntOrNull()
            meter.isVisible = percent != null && job.category != "Done"
            if (percent != null) {
                percentText.text = "$percent%"
                percentText.setTextColor(tint)
                bar.bind(percent / 100f, tint, colors.pageControls.outline,
                    scale, job.id.hashCode().toLong(), false)
            }
            val fields = detail.split('·').map { it.trim() }.filterNot { it.endsWith(" lanes") }
            val amount = fields.filterNot { it.endsWith("/s") || it.endsWith(" left") }
                .joinToString(" · ").replace(percentage, "").trim()
                .replace(sizeUnit, "$1\u00a0$2").replace("/", " / ")
            val speed = fields.firstOrNull { it.endsWith("/s") }?.replace(sizeUnit, "$1\u00a0$2")
            val eta = fields.firstOrNull { it.endsWith(" left") }?.replace(timeUnit, "$1 ")
            val rate = listOfNotNull(speed, eta).joinToString(" · ")
            origin.maxLines = if (job.action == Action.Retry) 4 else 2
            origin.text = amount
            stats.isVisible = rate.isNotBlank()
            stats.text = rate
            source.text = listOf(job.source, job.path).filter { it.isNotBlank() }.joinToString("\n")
            source.isVisible = source.text.isNotBlank()
            share.isVisible = job.action == Action.Clear && job.canOpen
            settings.isVisible = job.action != Action.Clear && job.action != Action.Retry
            settings.text = listOfNotNull(
                if (job.connections == 1) "1 connection" else "${job.connections} connections",
                if (job.extract) "Auto-extract" else null
            ).joinToString(" · ")
            copy.isVisible = job.canCopy
        }
    }

    private companion object {
        val percentage = Regex("\\(?(\\d+)%\\)?")
        val sizeUnit = Regex("(\\d)([KMGTPE]?i?B)")
        val timeUnit = Regex("([hm])(?=\\d)")
    }
}
