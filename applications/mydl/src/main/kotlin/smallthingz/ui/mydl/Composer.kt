package smallthingz.ui.mydl

import android.animation.ValueAnimator
import android.app.Activity
import android.content.Context
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Bundle
import android.text.InputFilter
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.view.inputmethod.EditorInfo
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.LinearLayout.LayoutParams
import androidx.core.graphics.ColorUtils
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
import smallthingz.ui.common.NativeApplicationAction
import smallthingz.ui.common.NativeApplicationColumn
import smallthingz.ui.common.NativeApplicationWidgets
import smallthingz.ui.text.NativeTypographyRole
import kotlin.math.roundToInt

private fun View.px(n: Int) = (resources.displayMetrics.density * n).roundToInt()

private class EditorRow(context: Context, theme: ReverbTheme, prompt: String) : LinearLayout(context) {
    private val ui = NativeApplicationWidgets(context, theme.controls)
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

internal class Threads(host: Activity, theme: ReverbTheme, initial: Int) : NativeApplicationColumn(host) {
    var lanes = initial
        private set

    init {
        val ui = NativeApplicationWidgets(host, theme.controls)
        val choices = listOf("1", "2", "4", "8", "16").map { NativeChoice(it, it) }
        val threads = ui.settingsSegments { isShown && hasWindowFocus() }
        fun bind() = threads.bind(choices, lanes.toString(), theme.palette.settingsControls,
            theme.density.density)
        threads.onSelectionRequest = { lanes = it.toInt(); bind(); true }
        bind()
        addView(ui.selectorRow("Threads", threads), LayoutParams(-1, -2))
    }
}

internal fun downloadUri(value: String, host: Activity): Uri? {
    if (value.length !in 1..16384 || value.any { it.isWhitespace() || it.isISOControl() }) return null
    val uri = Uri.parse(value)
    return when (uri.scheme) {
        "http", "https", "dav", "davs", "ftp" -> uri.takeUnless { it.host.isNullOrBlank() }
        "magnet" -> uri.takeIf { value.startsWith("magnet:?") &&
            !Uri.parse(value.removePrefix("magnet:")).getQueryParameter("xt").isNullOrBlank() }
        "content" -> uri.takeIf { value == host.intent.dataString }
        else -> null
    }
}

/** Route Android's native editor gestures through the sheet's scroll and drag arbitration. */
private class SheetContent(context: Context) : NativeApplicationColumn(context), NativeAndroidInteropHost {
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
    private val ui = NativeApplicationWidgets(host, theme.controls)
    private val colors = theme.palette
    private val scale = theme.density.density
    private val sheet = ui.informationalSheet(host.window.decorView, "New download", ::dismiss)
    private val body = SheetContent(sheet.context)
    private val footer = SheetContent(sheet.context)
    private val field = EditorRow(host, theme, "Link or magnet")
    private val address = field.editor
    private val paste = ui.button("Paste", NativeApplicationAction.ACCENT, ::pasteLink)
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
    private val filename = EditorRow(host, theme, "File name")
    private val preview = Reveal(host, filename)
    private val options = Threads(host, theme, restored?.getInt("lanes") ?: defaults.lanes)
    private var revision = 0
    private var lookup: Runnable? = null
    private var restoredName = restored?.getString("filename")
    private val start = ui.button("Download", true, ::startDownload).apply {
        setLeadingIcon(MaterialRoundedIconDrawable(MaterialRoundedIcon.Download, scale, colors.ink))
    }
    private val torrent = ui.button("Open torrent", action = actions::torrent).apply {
        setLeadingIcon(ReverbIconDrawable(ReverbIcon.Folder, scale, colors.ink))
    }
    private var closed = false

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
        filename.editor.apply {
            contentDescription = "File name"
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
            filters = arrayOf(InputFilter.LengthFilter(255))
            setOnEditorActionListener { _, id, _ ->
                (id == EditorInfo.IME_ACTION_DONE).also { if (it) startDownload() }
            }
            doAfterTextChanged { this@Composer.error.isVisible = false }
        }
        field.addView(paste)
        field.addView(clear)
        body.apply {
            addView(field, LayoutParams(-1, -2))
            addView(error, LayoutParams(-1, -2).apply { topMargin = px(8) })
            addView(preview, LayoutParams(-1, -2).apply { topMargin = px(8) })
            addView(options, LayoutParams(-1, -2).apply { topMargin = px(8) })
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
            listOf(paste, clear, start, torrent).forEach { it.close() }
        }
        address.setText(restored?.getString("draft") ?: initial)
        address.setSelection((restored?.getInt("cursor") ?: 0).coerceIn(0, address.length()))
    }

    fun show() = sheet.show()

    fun dismiss() {
        if (closed) return
        closed = true
        lookup?.let { address.removeCallbacks(it) }
        sheet.dismiss()
        onClose()
    }

    fun save() = Bundle().apply {
        putString("draft", address.text.toString())
        putInt("cursor", address.selectionStart)
        putInt("lanes", options.lanes)
        if (preview.expanded) putString("filename", filename.editor.text.toString())
    }

    private fun keyboard(show: Boolean) {
        val window = sheet.window ?: return
        val controller = WindowCompat.getInsetsController(window, window.decorView)
        if (show) controller.show(Type.ime()) else controller.hide(Type.ime())
    }

    private fun pasteLink() {
        val link = actions.clipboardLink()
        if (link == null) {
            report("No download link on the clipboard")
            return
        }
        address.setText(link)
        address.setSelection(0)
        if (link() != null) keyboard(false) else report("Enter a valid link or magnet")
    }

    fun torrentUnavailable() = report("No file picker available")

    private fun report(message: String) {
        error.text = message
        error.isVisible = true
    }

    private fun link() = downloadUri(address.text.toString().trim(), host)

    private fun updateLink() {
        error.isVisible = false
        paste.isVisible = address.text.isNullOrEmpty()
        clear.isVisible = !paste.isVisible
        val uri = link()
        ui.bindButton(start, uri != null, primary = true)
        torrent.isVisible = uri == null
        val request = ++revision
        lookup?.let { address.removeCallbacks(it) }
        val saved = restoredName
        restoredName = null
        preview.expand(saved != null)
        if (saved != null) {
            filename.editor.setText(saved)
            return
        }
        if (uri == null || uri.scheme == "magnet" || uri.scheme == "content" ||
            uri.lastPathSegment.orEmpty().endsWith(".torrent", true)) return
        lookup = Runnable {
            actions.fetchName(uri.toString()) { result ->
                if (!closed && request == revision) {
                    filename.editor.setText(result)
                    filename.editor.setSelection(0)
                    preview.expand(true)
                }
            }
        }.also { address.postDelayed(it, 350) }
    }

    private fun startDownload() {
        if (closed || !sheet.acceptsContentActions) return
        val link = link() ?: return report("Enter a valid link or magnet")
        val output = if (preview.expanded) filename.editor.text.toString().trim() else null
        if (output != null && (output.isBlank() || output == "." || output == ".." ||
            output.any { it in "/\\:*?\"<>|" || it.isISOControl() || it.category == CharCategory.FORMAT } ||
            output.toByteArray().size > 240)) return report("Choose a valid file name")
        keyboard(false)
        sheet.requestAnimatedDismiss(onHidden = {
            dismiss()
            if (!host.isFinishing && !host.isDestroyed) {
                actions.begin(link.toString(), options.lanes, output)
            }
        }, onInterrupted = {})
    }
}
