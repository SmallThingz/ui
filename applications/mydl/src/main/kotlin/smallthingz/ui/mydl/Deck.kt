package smallthingz.ui.mydl

import android.app.Activity
import android.content.res.Configuration
import android.os.Bundle
import android.text.InputFilter
import android.text.InputType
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
import smallthingz.ui.icons.MaterialRoundedIcon
import smallthingz.ui.icons.MaterialRoundedIconDrawable
import smallthingz.ui.reverb.*
import smallthingz.ui.text.NativeTypographyRole
import kotlin.math.roundToInt

/** Transfer queue shared by launcher, browser handoffs, and Android's share target. */
class Deck(private val host: Activity, private val actions: Actions) : ReverbColumn(host) {
    interface Actions {
        fun begin(link: String, lanes: Int, limit: Int, unpack: Boolean)
        fun handleBack(enabled: Boolean)
        fun folder()
        fun torrent()
        fun copyLink(id: String)
        fun shareFile(id: String)
        fun clipboardLink(): String?
    }

    enum class Action { Pause, Resume, Retry, Clear, Wait }

    data class Job(val id: String, val title: String, val source: String, val canCopy: Boolean, val state: String,
        val detail: String, val action: Action, val canOpen: Boolean,
        val connections: Int, val limit: Int, val extract: Boolean, val path: String,
        val run: Runnable, val discard: Runnable) {
        val category get() = when (action) {
            Action.Pause, Action.Wait -> "Active"
            Action.Clear -> "Done"
            else -> "Stopped"
        }
    }

    private val dark = resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK ==
        Configuration.UI_MODE_NIGHT_YES
    private val theme = ReverbDesign.theme(host, dark)
    private val colors = theme.palette
    private val scale = theme.density.density
    private val ui = ReverbApplicationWidgets(host, theme)
    private val scroll = ReverbFormScroll(host)
    private val form = ReverbColumn(host)
    private val queue = ReverbColumn(host)
    private val queueMotion = ReverbScreenTransition(queue)
    private val formMotion = ReverbScreenTransition(scroll.body)
    private val empty = ui.text(secondary = true).apply { gravity = Gravity.CENTER }
    private val rows = mutableMapOf<String, Transfer>()
    private var jobs = emptyList<Job>()
    private var shown = emptyList<String>()
    private var category = "All"
    private var lanes = 4
    private var unpack = false
    private var expanded = false

    private fun dp(n: Int) = (n * scale).roundToInt()
    private fun icon(name: ReverbIcon) = ReverbIconDrawable(name, scale, colors.ink)
    private fun row() = LinearLayout(host).apply { gravity = Gravity.CENTER_VERTICAL }
    private fun LinearLayout.place(child: View, gap: Int = 0) =
        addView(child, LayoutParams(-1, -2).apply { topMargin = dp(gap) })

    private val address = ui.input().apply {
        setSingleLine()
        inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI
        imeOptions = EditorInfo.IME_ACTION_DONE or EditorInfo.IME_FLAG_NO_EXTRACT_UI
        setOnEditorActionListener { _, id, _ ->
            (id == EditorInfo.IME_ACTION_DONE).also { if (it) startDownload() }
        }
    }
    private val linkField = ui.labeledInput("Download link or magnet", address)
    private val cap = ui.input().apply {
        setSingleLine()
        inputType = InputType.TYPE_CLASS_NUMBER
        filters = arrayOf(InputFilter.LengthFilter(8))
        imeOptions = EditorInfo.IME_ACTION_DONE or EditorInfo.IME_FLAG_NO_EXTRACT_UI
    }
    private val options = ReverbColumn(host)
    private val optionsMotion = ReverbScreenTransition(options)
    private val start = ui.button("Start download", true, ::startDownload).apply {
        setLeadingIcon(MaterialRoundedIconDrawable(MaterialRoundedIcon.Download, scale, colors.ink))
    }
    private val extract = ui.toggle("Extract while downloading") {
        unpack = it
        bindExtraction()
    }
    private fun bindExtraction() { ui.bindToggle(extract, unpack) }
    private val threads = ui.settingsSegments { isShown && hasWindowFocus() }
    private val filters = ui.settingsSegments { isShown && hasWindowFocus() && selected.isEmpty() }
    private val add = ui.button("New download", true) { edit(true) }.apply {
        setLeadingIcon(icon(ReverbIcon.Add))
    }
    private val welcome = ReverbColumn(host).apply {
        gravity = Gravity.CENTER_HORIZONTAL
        addView(MydlMarks.empty(host, colors), LayoutParams(-2, -2))
        addView(ui.text("No downloads yet", heading = true).apply { gravity = Gravity.CENTER },
            LayoutParams(-2, -2).apply { topMargin = dp(16) })
        addView(ui.button("New download", true) { edit(true) }.apply {
            setLeadingIcon(icon(ReverbIcon.Add))
        }, LayoutParams(-2, -2).apply { topMargin = dp(24) })
        addView(ui.button("Open torrent", ReverbApplicationAction.ACCENT, actions::torrent)
            .apply { setLeadingIcon(deviceIcon()) },
            LayoutParams(-2, -2).apply { topMargin = dp(6) })
    }
    private val heading = ui.text("Downloads", heading = true, role = NativeTypographyRole.HEADLINE_LARGE)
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
    private val folder = ui.icon(icon(ReverbIcon.Folder), "Open downloads folder", actions::folder)
    private fun deviceIcon() = icon(ReverbIcon.Library)
    private val torrent = ui.icon(deviceIcon(), "Open torrent", actions::torrent)
    private val close = ui.icon(icon(ReverbIcon.Close), "Close new download") { edit(false) }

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
        ui.button("Discard", ReverbApplicationAction.DESTRUCTIVE) {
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

    private fun updateBack() = actions.handleBack(expanded || selected.isNotEmpty() ||
        searchField.isVisible || rows.values.any { it.open })

    fun back(): Boolean {
        when {
            confirming -> { confirming = false; render() }
            selected.isNotEmpty() -> deselect()
            expanded -> edit(false)
            rows.values.any { it.expand(false) } -> Unit
            searchField.isVisible -> search(false)
            else -> return false
        }
        return true
    }

    init {
        WindowCompat.setDecorFitsSystemWindows(host.window, false)
        host.window.setBackgroundDrawable(ReverbDesign.windowBackdrop(colors))
        background = ui.background()
        WindowCompat.getInsetsController(host.window, host.window.decorView).apply {
            isAppearanceLightStatusBars = !dark
            isAppearanceLightNavigationBars = !dark
        }
        ViewCompat.setOnApplyWindowInsetsListener(this) { _, insets ->
            val bars = insets.getInsets(Type.systemBars() or Type.displayCutout() or Type.ime())
            setPadding(bars.left, bars.top, bars.right, bars.bottom)
            insets
        }
        gravity = Gravity.CENTER_HORIZONTAL
        val header = row().apply {
            minimumHeight = dp(84)
            setPaddingRelative(dp(20), dp(8), dp(16), dp(8))
            addView(heading, LayoutParams(0, -2, 1f))
            addView(searchField, LayoutParams(0, -2, 1f))
            addView(find)
            addView(folder)
            addView(torrent)
            addView(close)
            addView(selection, LayoutParams(-1, -2))
            addView(approval, LayoutParams(-1, -2))
        }
        place(header)
        scroll.isFillViewport = true
        addView(scroll, LayoutParams(-1, 0, 1f))
        addView(add, LayoutParams(-2, -2).apply {
            gravity = Gravity.END
            marginEnd = dp(20)
            topMargin = dp(8)
            bottomMargin = dp(20)
        })
        search.doAfterTextChanged { render() }
        val paste = ui.button("Paste", ReverbApplicationAction.ACCENT) {
            val value = actions.clipboardLink()
            if (value == null) linkField.setError("No download link on the clipboard")
            else link(value)
        }
        val clear = ui.icon(icon(ReverbIcon.Close), "Clear link") { address.setText("") }
        linkField.setTrailingContent(paste)
        address.doAfterTextChanged {
            linkField.setError(null)
            updateLink()
            linkField.setTrailingContent(if (it.isNullOrEmpty()) paste else clear)
        }
        form.place(linkField)
        threads.onSelectionRequest = { lanes = it.toInt(); bindThreads(); true }
        options.place(ui.selectorRow("Connections", threads), 16)
        options.place(extract, 4)
        options.place(ui.labeledInput("Speed limit (KiB/s)", cap).apply {
            setSupportingText("Leave blank for unlimited speed")
        }, 12)
        options.isVisible = false
        optionsMotion.transitionTo(false)
        form.place(options)
        form.place(row().apply {
            addView(ui.button("Options", ReverbApplicationAction.ACCENT) {
                options.isVisible = !options.isVisible
                optionsMotion.transitionTo(options.isVisible)
            }.apply { setLeadingIcon(icon(ReverbIcon.Settings)) })
            addView(start, LayoutParams(0, -2, 1f).apply { marginStart = dp(8) })
        }, 12)
        updateLink()
        filters.onSelectionRequest = { category = it; render(); true }
        scroll.body.apply {
            clipToPadding = false
            setPaddingRelative(dp(16), dp(4), dp(16), dp(24))
            place(welcome)
            place(form)
            place(filters, 4)
            addView(queue, LayoutParams(-1, -2).apply {
                topMargin = dp(12)
                marginStart = -dp(10)
                marginEnd = -dp(10)
            })
            place(empty, 32)
        }
        bindThreads()
        bindExtraction()
        render()
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val width = (MeasureSpec.getSize(widthMeasureSpec) - paddingLeft - paddingRight)
            .coerceIn(0, dp(720))
        getChildAt(0).layoutParams.width = width
        scroll.layoutParams.width = width
        super.onMeasure(widthMeasureSpec, heightMeasureSpec)
    }

    private fun bindThreads() {
        threads.bind(listOf("1", "2", "4", "8", "16").map { NativeChoice(it, it) },
            lanes.toString(), colors.settingsControls, scale)
    }

    fun torrentUnavailable() {
        edit(true)
        linkField.setError("No file picker available")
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

    private fun edit(open: Boolean) {
        selected.clear()
        confirming = false
        expanded = open
        if (searchField.isVisible || search.text.isNotEmpty()) search(false)
        if (!open) hideKeyboard()
        render()
        scroll.smoothScrollTo(0, 0)
    }

    private fun valid(value: String): Boolean {
        if (value.length > 16384 || value.any { it.isWhitespace() }) return false
        val uri = android.net.Uri.parse(value)
        return when (uri.scheme) {
            "http", "https", "dav", "davs", "ftp" -> !uri.host.isNullOrBlank()
            "magnet" -> value.startsWith("magnet:?") && value.contains("xt=")
            "content" -> value == host.intent.dataString
            else -> false
        }
    }

    private fun updateLink() {
        val value = address.text.toString().trim()
        ui.bindButton(start, valid(value), primary = true)
        val uri = android.net.Uri.parse(value)
        val extension = uri.lastPathSegment.orEmpty().substringAfterLast('.', "").lowercase()
        extract.isVisible = uri.scheme !in listOf("content", "magnet") && extension !in nonArchives
    }

    private fun startDownload() {
        val value = address.text.toString().trim()
        if (!valid(value)) {
            linkField.setError("Enter a valid link or magnet")
            address.requestFocus()
            return
        }
        category = "All"
        actions.begin(value, lanes, cap.text.toString().toIntOrNull() ?: 0, unpack && extract.isVisible)
        address.setText("")
        edit(false)
    }

    fun link(value: String) {
        address.setText(value)
        address.setSelection(0)
        edit(true)
    }

    fun save(out: Bundle) {
        if (searchField.isVisible || search.text.isNotEmpty()) out.putString("query", search.text.toString())
        out.putString("draft", address.text.toString())
        out.putString("limit", cap.text.toString())
        out.putInt("lanes", lanes)
        out.putBoolean("unpack", unpack)
        out.putBoolean("options", options.isVisible)
        out.putBoolean("expanded", expanded)
        out.putString("filter", category)
    }

    fun restore(state: Bundle) {
        searchField.isVisible = state.containsKey("query")
        search.setText(state.getString("query", ""))
        address.setText(state.getString("draft", ""))
        cap.setText(state.getString("limit", ""))
        lanes = state.getInt("lanes", 4)
        unpack = state.getBoolean("unpack")
        options.isVisible = state.getBoolean("options")
        expanded = state.getBoolean("expanded")
        category = state.getString("filter", "All")
        bindThreads()
        bindExtraction()
        render()
    }

    fun submit(next: List<Job>) {
        jobs = next
        if (jobs.isEmpty()) {
            category = "All"
            if (searchField.isVisible) search(false)
        }
        render()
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
        welcome.isVisible = jobs.isEmpty() && !expanded
        scroll.body.gravity = if (welcome.isVisible) Gravity.CENTER else Gravity.TOP
        heading.isVisible = !searching && !selecting
        val label = if (expanded) "New download" else "Downloads"
        if (heading.text != label) heading.text = label
        find.isVisible = !selecting && !searching && !expanded && jobs.isNotEmpty()
        folder.isVisible = !selecting && !searching && !expanded
        torrent.isVisible = expanded
        add.isVisible = !selecting && !searching && jobs.isNotEmpty() && !expanded
        close.isVisible = expanded
        form.isVisible = expanded
        formMotion.transitionTo(expanded to welcome.isVisible)
        filters.isVisible = jobs.isNotEmpty() && !expanded
        if (filters.isVisible) {
            filters.alpha = if (selecting) 0.5f else 1f
            filters.isEnabled = !selecting
            filters.bind(listOf("All", "Active", "Stopped", "Done").map { NativeChoice(it, it) },
                category, colors.settingsControls, scale)
        }
        val query = search.text.toString().trim()
        val visible = jobs.filter {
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

    private inner class Transfer(name: String) : ReverbColumn(host) {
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
        private val details = ReverbColumn(host).apply { isVisible = false }
        private val motion = ReverbScreenTransition(this)
        private val settings = ui.text(role = NativeTypographyRole.BODY_MEDIUM)
        private val source = ui.text(secondary = true, role = NativeTypographyRole.BODY_MEDIUM)
        private val copy = ui.button("Copy link", ReverbApplicationAction.ACCENT, ::copySource)
            .apply { setLeadingIcon(icon(ReverbIcon.Copy)) }
        private val discard = ui.button("Discard", ReverbApplicationAction.DESTRUCTIVE_TEXT) {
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
            ui.button("Discard", ReverbApplicationAction.DESTRUCTIVE) { bound?.discard?.run() },
        ).apply { isVisible = false }

        init {
            setPaddingRelative(dp(14), dp(14), dp(10), dp(14))
            line.addView(ReverbContentHost(host).apply {
                addView(mark)
                addView(check, android.widget.FrameLayout.LayoutParams(-1, -1))
            }, LayoutParams(dp(40), dp(40)).apply { marginEnd = dp(12) })
            line.addView(ReverbColumn(host).apply {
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
                if (expanded) false else {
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
                if (job.limit == 0) "Unlimited" else "${job.limit} KiB/s limit",
                if (job.extract) "Auto-extract" else null
            ).joinToString(" · ")
            copy.isVisible = job.canCopy
        }
    }

    private companion object {
        val nonArchives = setOf("pdf", "txt", "doc", "docx", "jpg", "jpeg", "png", "webp",
            "gif", "mp3", "mp4", "ogg", "flac", "m4a", "webm", "mkv", "avi", "wav", "torrent",
            "apk", "exe", "msi", "iso")
        val percentage = Regex("\\(?(\\d+)%\\)?")
        val sizeUnit = Regex("(\\d)([KMGTPE]?i?B)")
        val timeUnit = Regex("([hm])(?=\\d)")
    }
}
