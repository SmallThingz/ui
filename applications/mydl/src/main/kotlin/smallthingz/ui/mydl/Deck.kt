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
        fun folder()
        fun clipboardLink(): String?
    }

    enum class Action { Pause, Resume, Retry, Clear, Wait }

    data class Job(val id: String, val title: String, val source: String, val state: String,
        val detail: String, val action: Action, val canOpen: Boolean,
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
    private val queue = ui.settingsGroup()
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
    private val filters = ui.settingsSegments { isShown && hasWindowFocus() }
    private val add = ui.icon(icon(ReverbIcon.Add), "Add download") { edit(true) }
    private val close = ui.icon(icon(ReverbIcon.Close), "Close new download") { edit(false) }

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
            setPaddingRelative(dp(20), dp(12), dp(16), dp(12))
            addView(ui.text("Downloads", heading = true), LayoutParams(0, -2, 1f))
            addView(ui.icon(icon(ReverbIcon.Folder), "Open downloads folder", actions::folder))
            addView(add)
            addView(close)
        }
        place(header)
        addView(scroll, LayoutParams(-1, 0, 1f))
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
            setPaddingRelative(dp(16), dp(4), dp(16), dp(24))
            place(form)
            place(filters, 12)
            place(queue, 12)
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

    private fun edit(open: Boolean) {
        expanded = open
        if (!open) {
            host.currentFocus?.clearFocus()
            WindowCompat.getInsetsController(host.window, host.window.decorView).hide(Type.ime())
        }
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
        out.putString("draft", address.text.toString())
        out.putString("limit", cap.text.toString())
        out.putInt("lanes", lanes)
        out.putBoolean("unpack", unpack)
        out.putBoolean("options", options.isVisible)
        out.putBoolean("expanded", expanded)
        out.putString("filter", category)
    }

    fun restore(state: Bundle) {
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
        if (jobs.isEmpty()) category = "All"
        render()
    }

    private fun render() {
        add.isVisible = jobs.isNotEmpty() && !expanded
        close.isVisible = jobs.isNotEmpty() && expanded
        form.isVisible = !add.isVisible
        formMotion.transitionTo(form.isVisible)
        filters.isVisible = jobs.isNotEmpty()
        if (filters.isVisible) {
            filters.bind(listOf("All", "Active", "Stopped", "Done").map { NativeChoice(it, it) },
                category, colors.settingsControls, scale)
        }
        val visible = jobs.filter { category == "All" || it.category == category }
        val ids = visible.map { it.id }
        if (ids != shown) {
            val keep = ids.toSet()
            for (id in shown) if (id !in keep) queue.removeRow(rows.remove(id)!!)
            for (id in ids) rows.getOrPut(id) { Transfer().also(queue::addRow) }
            queue.reorderRows(ids.map { rows.getValue(it) })
            shown = ids
        }
        visible.forEach { rows.getValue(it.id).bind(it) }
        queue.isVisible = ids.isNotEmpty()
        queueMotion.transitionTo(category)
        empty.isVisible = ids.isEmpty() && jobs.isNotEmpty()
        if (empty.isVisible) empty.text = when (category) {
            "Active" -> "No active downloads"
            "Stopped" -> "No paused or failed downloads"
            else -> "No completed downloads"
        }
    }

    private inner class Transfer : ReverbColumn(host) {
        private val title = ui.text(role = NativeTypographyRole.TITLE_MEDIUM).apply {
            maxLines = 2
            ellipsize = TextUtils.TruncateAt.END
        }
        private val origin = ui.text(secondary = true).apply {
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        }
        private val stats = ui.text(secondary = true)
        private val bar = NativeDeterminateLinearProgress(host, colors.primary,
            colors.pageControls.outline, scale).apply { showStopIndicator = false }
        private val percentText = ui.text(role = NativeTypographyRole.TITLE_SMALL)
        private val meter = row().apply {
            addView(bar, LayoutParams(0, -2, 1f).apply { marginEnd = dp(12) })
            addView(percentText)
        }
        private val line = row()
        private var bound: Job? = null

        init {
            setPaddingRelative(dp(16), dp(14), dp(12), dp(14))
            line.addView(ReverbColumn(host).apply {
                place(title)
                place(origin, 2)
            }, LayoutParams(0, -2, 1f))
            place(line)
            place(meter, 4)
            place(stats, 2)
        }

        private var confirmation: View? = null

        private fun confirmDiscard() {
            if (confirmation != null) return
            val panel = ui.actionPair(
                ui.button("Keep") { dismissDiscard() },
                ui.button("Discard", ReverbApplicationAction.DESTRUCTIVE) { bound?.discard?.run() },
            )
            confirmation = panel
            line.getChildAt(1).isVisible = false
            place(panel, 8)
        }

        private fun dismissDiscard() {
            confirmation?.let { removeView(it) }
            confirmation = null
            line.getChildAt(1)?.isVisible = true
        }

        private fun actions(job: Job): View {
            if (job.action == Action.Clear) return row().apply {
                val glyph = if (job.canOpen) ReverbIcon.Eye else ReverbIcon.Folder
                addView(ui.icon(icon(glyph), "Open ${job.title}") { bound?.run?.run() })
                addView(ui.icon(icon(ReverbIcon.Close), "Clear ${job.title} from history") {
                    bound?.discard?.run()
                })
            }
            val glyph = when (job.action) {
                Action.Pause -> ReverbIcon.Pause
                Action.Retry -> ReverbIcon.Reset
                else -> ReverbIcon.Play
            }
            val button = ui.icon(icon(glyph), "${job.action} ${job.title}") { bound?.run?.run() }
            if (job.action == Action.Pause) return button
            return row().apply {
                addView(button)
                addView(ui.icon(icon(ReverbIcon.Delete), "Discard ${job.title}", ::confirmDiscard))
            }
        }

        fun bind(job: Job) {
            val previous = bound
            bound = job
            if (previous?.title != job.title || previous.action != job.action) {
                title.text = job.title
                if (job.action == Action.Clear) title.setOnClickListener { bound?.run?.run() }
                dismissDiscard()
                if (line.childCount > 1) line.removeViewAt(1)
                if (job.action != Action.Wait) line.addView(actions(job))
            }
            if (previous?.state == job.state && previous.detail == job.detail &&
                previous.source == job.source) return
            val state = if (job.state == "Stopped · paused") "Paused" else job.state
            val detail = listOf(state, job.detail).filter { it.isNotBlank() }.joinToString(" · ")
            val percent = percentage.find(detail)?.groupValues?.get(1)?.toIntOrNull()
            meter.isVisible = percent != null && job.category != "Done"
            if (percent != null) {
                percentText.text = "$percent%"
                bar.bind(percent / 100f, colors.primary, colors.pageControls.outline,
                    scale, job.id.hashCode().toLong(), false)
            }
            val fields = detail.split('·').map { it.trim() }.filterNot { it.endsWith(" lanes") }
            val amount = fields.filterNot { it.endsWith("/s") || it.endsWith(" left") }
                .joinToString(" · ").replace(percentage, "").trim()
                .replace(sizeUnit, "$1\u00a0$2").replace("/", " / ")
            val speed = fields.firstOrNull { it.endsWith("/s") }?.replace(sizeUnit, "$1\u00a0$2")
            val eta = fields.firstOrNull { it.endsWith(" left") }?.replace(timeUnit, "$1 ")
            val rate = listOfNotNull(speed, eta).joinToString(" · ")
            val compact = percent == null && job.action != Action.Retry && rate.isBlank()
            origin.text = listOfNotNull(if (compact) amount else null, job.source.takeIf { it.isNotBlank() })
                .joinToString(" · ")
            origin.isVisible = origin.text.isNotBlank()
            stats.isVisible = !compact
            stats.text = listOf(amount, rate).filter { it.isNotBlank() }.joinToString("\n")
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
