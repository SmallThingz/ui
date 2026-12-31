package smallthingz.ui.mydl

import android.animation.ValueAnimator
import android.app.Activity
import android.content.Context
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Bundle
import android.text.InputFilter
import android.text.InputType
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.view.inputmethod.EditorInfo
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.LinearLayout.LayoutParams
import androidx.core.graphics.ColorUtils
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat.Type
import androidx.core.view.isVisible
import androidx.core.widget.doAfterTextChanged
import smallthingz.ui.components.NativeChoice
import smallthingz.ui.components.NativeTextFieldStyle
import smallthingz.ui.geometry.Size
import smallthingz.ui.icons.MaterialRoundedIcon
import smallthingz.ui.icons.MaterialRoundedIconDrawable
import smallthingz.ui.input.NativeAndroidInteropHost
import smallthingz.ui.input.NativeAndroidInteropRequests
import smallthingz.ui.input.phase.NativeAndroidInteropNode
import smallthingz.ui.reverb.*
import smallthingz.ui.text.NativeTypographyRole
import kotlin.math.roundToInt

private fun View.px(n: Int) = (resources.displayMetrics.density * n).roundToInt()

private class EditorRow(context: Context, theme: ReverbTheme, prompt: String) : LinearLayout(context) {
    private val ui = ReverbApplicationWidgets(context, theme)
    private val colors = theme.palette
    private val fill = GradientDrawable().apply {
        cornerRadius = px(18).toFloat()
        setColor(theme.palette.surfaceContainerHighest)
    }
    val editor = ui.input().apply {
        applyStyle(NativeTextFieldStyle(outlined = false, horizontalPaddingDp = 10f,
            textStyle = ui.nativeTextStyle(NativeTypographyRole.BODY_LARGE)))
        setSingleLine()
        hint = prompt
        imeOptions = EditorInfo.IME_ACTION_DONE or EditorInfo.IME_FLAG_NO_EXTRACT_UI
        setOnFocusChangeListener { _, focused ->
            fill.setColor(ColorUtils.blendARGB(colors.surfaceContainerHighest, colors.primary,
                if (focused) .09f else 0f))
        }
    }

    init {
        gravity = Gravity.CENTER_VERTICAL
        isBaselineAligned = false
        background = fill
        minimumHeight = px(56)
        setPaddingRelative(px(6), px(4), px(6), px(4))
        addView(editor, LayoutParams(0, -2, 1f))
    }
}

/** Both the persistent defaults and an individual transfer use the same editors. */
internal class DownloadOptions(host: Activity, theme: ReverbTheme, defaults: DownloadDefaults) : ReverbColumn(host) {
    private val ui = ReverbApplicationWidgets(host, theme)
    private val choices = listOf("1", "2", "4", "8", "16").map { NativeChoice(it, it) }
    private val threads = ui.settingsSegments { isShown && hasWindowFocus() }
    private var lanes = defaults.lanes
    private var forJob = false
    private val laneRow = ui.selectorRow("Connections", threads)
    private val streaming = ui.text("Streaming extraction uses one connection", secondary = true)
        .apply { isVisible = false }
    private var unpack = defaults.extract
    private val extract = ui.toggle("Extract while downloading") {
        unpack = it
        bindExtraction()
    }
    private val speed = EditorRow(host, theme, "Unlimited")

    init {
        fun bindThreads() = threads.bind(choices, lanes.toString(), theme.palette.settingsControls,
            theme.density.density)
        threads.onSelectionRequest = { lanes = it.toInt(); bindThreads(); true }
        bindThreads()
        addView(laneRow, LayoutParams(-1, -2))
        addView(streaming, LayoutParams(-1, -2))
        speed.editor.apply {
            id = View.generateViewId()
            inputType = InputType.TYPE_CLASS_NUMBER
            filters = arrayOf(InputFilter.LengthFilter(8))
            if (defaults.limit > 0) setText(defaults.limit.toString())
        }
        speed.addView(ui.text("KiB/s", secondary = true).apply {
            setPaddingRelative(0, 0, px(10), 0)
        })
        val speedLabel = ui.text("Speed limit", role = NativeTypographyRole.TITLE_MEDIUM)
            .apply { labelFor = speed.editor.id }
        val stacked = resources.configuration.let { it.screenWidthDp < 355 || it.fontScale > 1.15f }
        addView(LinearLayout(host).apply {
            orientation = if (stacked) VERTICAL else HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            addView(speedLabel, if (stacked) LayoutParams(-1, -2) else LayoutParams(0, -2, 1f))
            addView(speed, LayoutParams(if (stacked) -1 else px(190), -2).apply {
                if (stacked) topMargin = px(6)
            })
        }, LayoutParams(-1, -2).apply { topMargin = px(14) })
        addView(extract, LayoutParams(-1, -2).apply {
            topMargin = px(6)
            marginStart = -px(14)
            marginEnd = -px(14)
        })
        bindExtraction()
    }

    private fun bindExtraction() {
        ui.bindToggle(extract, unpack)
        streaming.isVisible = forJob && extract.isVisible && unpack
        laneRow.isVisible = !streaming.isVisible
    }
    fun allowExtraction(allowed: Boolean) {
        forJob = true
        extract.isVisible = allowed
        bindExtraction()
    }
    fun values() = DownloadDefaults(lanes, speed.editor.text.toString().toIntOrNull() ?: 0, unpack)
}

/** Route Android's native editor gestures through the sheet's scroll and drag arbitration. */
private class SheetContent(context: Context) : ReverbColumn(context), NativeAndroidInteropHost {
    override val nativeInteropRequests = NativeAndroidInteropRequests()
    val input = NativeAndroidInteropNode(this, nativeInteropRequests)

    override fun requestDisallowInterceptTouchEvent(disallowIntercept: Boolean) {
        nativeInteropRequests.request(disallowIntercept)
        super.requestDisallowInterceptTouchEvent(disallowIntercept)
    }
}

private class Reveal(context: Context, child: View, open: Boolean = false) : FrameLayout(context) {
    var expanded = open
        private set
    private var motion: ValueAnimator? = null

    init {
        addView(child, LayoutParams(-1, -2))
        isVisible = open
        alpha = if (open) 1f else 0f
    }

    fun expand(show: Boolean) {
        if (expanded == show) return
        expanded = show
        motion?.cancel()
        val target = if (show) 1f else 0f
        if (!isAttachedToWindow) {
            alpha = target
            isVisible = show
            return
        }
        isVisible = true
        motion = ValueAnimator.ofFloat(alpha, target).apply {
            duration = 185
            addUpdateListener {
                alpha = it.animatedValue as Float
                if (alpha == 0f && !expanded) isVisible = false
                requestLayout()
            }
            start()
        }
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        super.onMeasure(widthMeasureSpec, heightMeasureSpec)
        setMeasuredDimension(measuredWidth, (measuredHeight * alpha).roundToInt())
    }

    override fun onDetachedFromWindow() {
        motion?.end()
        super.onDetachedFromWindow()
    }
}

internal class Composer(
    private val host: Activity,
    private val theme: ReverbTheme,
    private val actions: Deck.Actions,
    defaults: DownloadDefaults,
    initial: String,
    restored: Bundle?,
    private val onClose: () -> Unit,
) {
    private val ui = ReverbApplicationWidgets(host, theme)
    private val colors = theme.palette
    private val scale = theme.density.density
    private val sheet = ui.informationalSheet(host.window.decorView, "New download", ::dismiss)
    private val body = SheetContent(sheet.context)
    private val footer = SheetContent(sheet.context)
    private val field = EditorRow(host, theme, "Link or magnet")
    private val address = field.editor
    private val paste = ui.button("Paste", ReverbApplicationAction.ACCENT, ::pasteLink)
    private val clear = ui.icon(ReverbIconDrawable(ReverbIcon.Close, scale, colors.ink), "Clear link") {
        address.setText("")
        address.requestFocus()
        keyboard(true)
    }
    private val error = ui.text(secondary = true).apply {
        setTextColor(colors.error)
        accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
        isVisible = false
    }
    private val artwork = FrameLayout(host)
    private val name = ui.text(role = NativeTypographyRole.TITLE_MEDIUM).apply {
        setSingleLine()
        ellipsize = TextUtils.TruncateAt.MIDDLE
    }
    private val source = ui.text(secondary = true).apply {
        maxLines = 1
        ellipsize = TextUtils.TruncateAt.END
    }
    private val preview = Reveal(host, LinearLayout(host).apply {
        gravity = Gravity.CENTER_VERTICAL
        setPaddingRelative(px(4), px(14), px(4), px(4))
        addView(artwork, LayoutParams(px(40), px(40)))
        addView(ReverbColumn(host).apply {
            addView(name)
            addView(source)
        }, LayoutParams(0, -2, 1f).apply { marginStart = px(12) })
    })
    private val options = DownloadOptions(host, theme, restored?.let {
        DownloadDefaults(it.getInt("lanes"), it.getInt("limit"), it.getBoolean("unpack"))
    } ?: defaults)
    private val settings = Reveal(host, options, restored?.getBoolean("options") == true)
    private val disclosure = ui.button("Options", ReverbApplicationAction.ACCENT, ::toggleOptions).apply {
        setLeadingIcon(ReverbIconDrawable(ReverbIcon.Settings, scale, colors.ink))
    }
    private val summary = ui.text(secondary = true).apply {
        gravity = Gravity.END
        setPaddingRelative(px(4), 0, px(4), 0)
    }
    private val start = ui.button("Download", true, ::startDownload).apply {
        setLeadingIcon(MaterialRoundedIconDrawable(MaterialRoundedIcon.Download, scale, colors.ink))
    }
    private val torrent = ui.button("Open torrent", action = actions::torrent).apply {
        setLeadingIcon(ReverbIconDrawable(ReverbIcon.Folder, scale, colors.ink))
    }
    private var closed = false
    private var canExtract = true

    init {
        address.apply {
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI
            setCompoundDrawablesRelativeWithIntrinsicBounds(
                ReverbIconDrawable(ReverbIcon.Browser, scale, colors.muted), null, null, null)
            compoundDrawablePadding = px(10)
            setOnEditorActionListener { _, id, _ ->
                (id == EditorInfo.IME_ACTION_DONE).also { if (it) startDownload() }
            }
            doAfterTextChanged { updateLink() }
        }
        field.addView(paste)
        field.addView(clear)
        body.apply {
            addView(field, LayoutParams(-1, -2))
            addView(error, LayoutParams(-1, -2).apply { topMargin = px(8) })
            addView(preview, LayoutParams(-1, -2))
            addView(LinearLayout(host).apply {
                gravity = Gravity.CENTER_VERTICAL
                addView(disclosure, LayoutParams(-2, -2))
                addView(summary, LayoutParams(0, -2, 1f))
            }, LayoutParams(-1, -2).apply { topMargin = px(4) })
            addView(settings, LayoutParams(-1, -2))
        }
        footer.addView(LinearLayout(host).apply {
            gravity = Gravity.CENTER_VERTICAL
            addView(torrent, LayoutParams(-2, -2).apply { marginEnd = px(10) })
            addView(start, LayoutParams(0, -2, 1f))
        }, LayoutParams(-1, -2))
        fun hits(content: SheetContent) = listOf(sheet.contentContext.hit(content, listOf(content.input),
            minimumTouchTarget = Size.Zero))
        sheet.setAnimateCloseButton(true)
        sheet.setContentWithPinnedActions(body, footer, hits(body), hits(footer))
        sheet.setOnDismissListener {
            body.input.close()
            footer.input.close()
            listOf(paste, clear, start, torrent, disclosure).forEach { it.close() }
        }
        bindDisclosure()
        address.setText(restored?.getString("draft") ?: initial)
        address.setSelection((restored?.getInt("cursor") ?: 0).coerceIn(0, address.length()))
    }

    fun show() = sheet.show()

    fun dismiss() {
        if (closed) return
        closed = true
        sheet.dismiss()
        onClose()
    }

    fun save() = Bundle().apply {
        putString("draft", address.text.toString())
        putInt("cursor", address.selectionStart)
        putBoolean("options", settings.expanded)
        val values = options.values()
        putInt("lanes", values.lanes)
        putInt("limit", values.limit)
        putBoolean("unpack", values.extract)
    }

    private fun keyboard(show: Boolean) {
        val window = sheet.window ?: return
        val controller = WindowCompat.getInsetsController(window, window.decorView)
        if (show) controller.show(Type.ime()) else controller.hide(Type.ime())
    }

    private fun toggleOptions() {
        keyboard(false)
        sheet.currentFocus?.clearFocus()
        settings.expand(!settings.expanded)
        bindDisclosure()
    }

    private fun updateSummary() {
        summary.isVisible = !settings.expanded
        val values = options.values()
        summary.text = listOfNotNull(
            if (values.lanes == 1 || (values.extract && canExtract)) "1 connection" else "${values.lanes} connections",
            if (values.limit == 0) "Unlimited" else "${values.limit} KiB/s",
            if (values.extract && canExtract) "Extract" else null
        ).joinToString(" · ")
    }

    private fun bindDisclosure() {
        updateSummary()
        ui.bindButton(disclosure, true, label = if (settings.expanded) "Hide options" else "Options")
        ViewCompat.setStateDescription(disclosure, if (settings.expanded) "Expanded" else "Collapsed")
    }

    private fun pasteLink() {
        val link = actions.clipboardLink()
        if (link == null) {
            report("No download link on the clipboard")
            return
        }
        address.setText(link)
        address.setSelection(0)
        if (preview.expanded) keyboard(false) else report("Enter a valid link or magnet")
    }

    fun torrentUnavailable() = report("No file picker available")

    private fun report(message: String) {
        error.text = message
        error.isVisible = true
    }

    // Android treats magnet URIs as opaque. Parse just their query as a relative URI.
    private fun Uri.magnetQuery() = Uri.parse(toString().removePrefix("magnet:"))

    private fun link(): Uri? {
        val value = address.text.toString().trim()
        if (value.length !in 1..16384 || value.any { it.isWhitespace() }) return null
        val uri = Uri.parse(value)
        return when (uri.scheme) {
            "http", "https", "dav", "davs", "ftp" -> uri.takeUnless { it.host.isNullOrBlank() }
            "magnet" -> uri.takeIf { value.startsWith("magnet:?") &&
                !it.magnetQuery().getQueryParameter("xt").isNullOrBlank() }
            "content" -> uri.takeIf { value == host.intent.dataString }
            else -> null
        }
    }

    private fun updateLink() {
        error.isVisible = false
        paste.isVisible = address.text.isNullOrEmpty()
        clear.isVisible = !paste.isVisible
        val uri = link()
        ui.bindButton(start, uri != null, primary = true)
        preview.expand(uri != null)
        val file = when (uri?.scheme) {
            "magnet" -> uri.magnetQuery().getQueryParameter("dn").orEmpty().ifBlank { "Magnet link" }
            "content" -> "Torrent file"
            else -> uri?.lastPathSegment.orEmpty().ifBlank { "Download" }
        }
        val extension = file.substringAfterLast('.', "").lowercase()
        canExtract = uri != null && uri.scheme != "magnet" && uri.scheme != "content" &&
            uri.encodedPath.orEmpty().substringAfterLast('.', "").lowercase() in archives
        options.allowExtraction(canExtract)
        torrent.isVisible = uri == null
        updateSummary()
        if (uri == null) return
        if (name.text.toString().substringAfterLast('.', "").lowercase() != extension || artwork.childCount == 0) {
            artwork.removeAllViews()
            artwork.addView(MydlMarks.file(host, file, colors))
        }
        name.text = file
        source.text = when (uri.scheme) {
            "magnet" -> "BitTorrent"
            "content" -> "On this device"
            else -> uri.host
        }
    }

    private fun startDownload() {
        if (closed || !sheet.acceptsContentActions) return
        val link = link() ?: return report("Enter a valid link or magnet")
        val values = options.values()
        val unpack = values.extract && canExtract
        keyboard(false)
        sheet.requestAnimatedDismiss(onHidden = {
            dismiss()
            if (!host.isFinishing && !host.isDestroyed) {
                actions.begin(link.toString(), if (unpack) 1 else values.lanes, values.limit, unpack)
            }
        }, onInterrupted = {})
    }

    private companion object {
        // Keep aligned with the archive suffixes recognized by the streaming reader.
        val archives = setOf("zip", "tar", "gz", "xz", "bz2", "zst", "tgz", "txz", "tbz2", "tzst")
    }
}
