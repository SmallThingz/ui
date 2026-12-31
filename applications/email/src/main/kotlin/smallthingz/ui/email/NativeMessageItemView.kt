package smallthingz.ui.email

import smallthingz.ui.R


import android.animation.ValueAnimator
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import android.graphics.Paint
import android.graphics.Canvas
import android.graphics.Rect
import android.content.Context
import android.content.res.ColorStateList
import android.content.res.Configuration
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.text.SpannableString
import android.text.Spanned
import android.text.TextUtils
import android.text.style.StyleSpan
import android.os.SystemClock
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import smallthingz.ui.components.NativeColorScheme
import smallthingz.ui.components.NativeForeground
import smallthingz.ui.components.NativeRoundedClipLayout
import smallthingz.ui.components.NativeText
import smallthingz.ui.components.NativeTextStyle
import smallthingz.ui.controls.ControlPalette
import kotlin.math.roundToInt

/** Native controls retaining the classic two-line compact mail-row contract. */
class NativeMessageItemView(
    context: Context,
    private val colors: NativeColorScheme,
    private val backgrounds: IntArray,
    private val onOpen: (Int) -> Unit,
    private val onSelect: (Int) -> Unit,
    private val onStar: (Int) -> Unit,
    private val onSeen: (Int) -> Unit,
    private val showAvatar: Boolean = true,
    private val senderFirst: Boolean = true,
    previewLines: Int = 0,
    private val swipe: Boolean = true,
    val unified: Boolean = false,
    private val swipeLeft: ((Int) -> Unit)? = onSeen,
    private val swipeRight: ((Int) -> Unit)? = onSelect,
) : FrameLayout(context) {
    private enum class Row { SELECTED_DARK, SELECTED_PRIMARY, SELECTED_SURFACE, ACTIVE_SURFACE, UNREAD_SURFACE, PAGE }
    private var messageId = -1
    private var actionOwner: Any? = null
    private var actionAdmission: ((Int) -> Boolean)? = null
    private fun boundAction(callback: (Int) -> Unit) {
        if (actionAdmission?.invoke(messageId) != false) callback(messageId)
    }
    private var unread = false
    private var selectedRow = false
    private var activeRow = false
    private var filledStar = false
    private var answered = false
    private var forwarded = false
    private var sender = ""
    private var address = ""
    private var excerpt = ""
    private var subject = ""
    private var stamp = ""
    private var threadCount = 0
    private var hasAttachments = false
    private val showCount get() = threadCount > 1
    private val showStar = true
    private val previewLinesEnabled = previewLines > 0
    private val firstLineContentDescription get() = if (unread) "unread, ${if (senderFirst) sender else subject}" else null
    private fun statusIcon(): Int {
        val index = (if (answered) 1 else 0) or (if (forwarded) 2 else 0)
        return when (index) {
            1 -> R.drawable.message_list_reply
            2 -> R.drawable.message_list_forward
            3 -> R.drawable.message_list_compare_arrows
            else -> 0
        }
    }
    private val darkSelection = if (Color.luminance(colors.surface) < Color.luminance(colors.onSurface))
        colors.mailSelection else null
    private val surface get() = when {
        selectedRow && darkSelection != null -> Row.SELECTED_DARK
        selectedRow && colors.surfaceVariant == colors.surfaceContainerHigh -> Row.SELECTED_PRIMARY
        selectedRow -> Row.SELECTED_SURFACE
        activeRow -> Row.ACTIVE_SURFACE
        unread -> Row.UNREAD_SURFACE
        else -> Row.PAGE
    }
    private fun rowFill(): Int = when (surface) {
        Row.SELECTED_DARK -> checkNotNull(darkSelection)
        Row.SELECTED_PRIMARY -> colors.primaryContainer
        Row.SELECTED_SURFACE -> colors.surfaceVariant
        Row.ACTIVE_SURFACE -> colors.secondaryContainer
        Row.UNREAD_SURFACE -> colors.surfaceContainerHigh
        else -> Color.TRANSPARENT
    }
    private fun ink(preview: Boolean): Int = when (surface) {
        Row.SELECTED_DARK -> colors.onSurface
        Row.SELECTED_PRIMARY -> colors.onPrimaryContainer
        Row.ACTIVE_SURFACE -> colors.onSecondaryContainer
        Row.UNREAD_SURFACE -> if (preview) colors.onSurfaceVariant else colors.onSurface
        else -> colors.onSurfaceVariant
    }
    private var foregroundColor = ink(false)
    private var previewColor = ink(true)
    private var palette = colors.pageControls.copy(content = foregroundColor, muted = previewColor)
    private val rowSurface = NativeForeground.foregroundBackground(palette, rowFill())

    private val header = MessageRowHeader(context)
    private var gestureInProgress = false
    private var suppressGesture = false
    private var activeKeyCode: Int? = null
    private var activeKeyDownTime = 0L
    private var cancelledKeyCode: Int? = null
    private var cancelledKeyDownTime = 0L

    private val slop = android.view.ViewConfiguration.get(context).scaledTouchSlop
    private var downX = 0f
    private var downY = 0f
    private var sliding = false
    private var canSlide = false
    private val hold = Runnable {
        if (gestureInProgress && !sliding && !suppressGesture && isAttachedToWindow) {
            cancelBindingInput()
            performLongClick()
        }
    }

    init {
        layoutParams = android.widget.AbsListView.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        isSelected = selectedRow
        isActivated = activeRow
        isFocusable = true
        minimumHeight = dp(48)
        background = RippleDrawable(
            ColorStateList.valueOf((palette.accent and 0x00ffffff) or 0x22000000),
            rowSurface,
            GradientDrawable().apply { setColor(Color.WHITE) },
        )
        setOnClickListener { boundAction(onOpen) }
        setOnLongClickListener {
            removeCallbacks(hold)
            boundAction(onSelect)
            true
        }

        // Product density is fixed compact; retain the classic 4dp/16dp padding.
        val row = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.TOP
            setPaddingRelative(dp(16), dp(4), dp(16), dp(4))
        }
        addView(row, FrameLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
        val avatar = avatar().apply {
            id = R.id.message_list_avatar_graphic
            visibility = if (showAvatar) VISIBLE else GONE
        }
        row.addView(avatar, LinearLayout.LayoutParams(dp(40), dp(40)).apply { marginEnd = dp(16); topMargin = dp(4) })

        val content = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
        row.addView(content, LinearLayout.LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f))
        content.addView(header, LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
        header.addView(View(context).apply {
            id = R.id.message_list_account_indicator
            visibility = GONE
            importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
        }, LinearLayout.LayoutParams(dp(3), dp(12)).apply { marginEnd = dp(4) })
        val status = ImageView(context).apply {
            id = R.id.message_list_status
            val icon = statusIcon()
            visibility = if (icon == 0) GONE else VISIBLE
            if (icon != 0) setImageResource(icon)
            imageTintList = ColorStateList.valueOf(foregroundColor)
            importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
        }
        header.addView(status, LinearLayout.LayoutParams(dp(18), dp(20)).apply { marginEnd = dp(2) })

        val firstText = if (senderFirst) sender else subject
        val firstSize = null
        header.addView(label(boldWhenUnread(firstText), firstSize, large = true).apply {
            id = R.id.message_list_first_line
            contentDescription = firstLineContentDescription
        }, LinearLayout.LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f).apply { marginEnd = dp(6) })
        header.addView(label(threadCount.toString(), null).apply {
            id = R.id.message_list_thread_count
            setTextColor(previewColor)
            visibility = if (showCount) VISIBLE else GONE
            isFocusable = false
        }, LinearLayout.LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT).apply { marginEnd = dp(4) })
        header.addView(ImageView(context).apply {
            id = R.id.message_list_attachment
            setImageResource(R.drawable.message_list_attachment)
            imageTintList = ColorStateList.valueOf(foregroundColor)
            visibility = if (hasAttachments) VISIBLE else GONE
            importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
        }, LinearLayout.LayoutParams(dp(24), dp(24)).apply { marginEnd = dp(4) })
        header.addView(label(boldWhenUnread(stamp), null).apply {
            id = R.id.message_list_date
            textAlignment = View.TEXT_ALIGNMENT_VIEW_END
        }, LinearLayout.LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT))

        val secondLine = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.TOP
        }
        content.addView(secondLine, LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
        secondLine.addView(label(secondText(), null).apply {
            id = R.id.message_list_second_line
        }, LinearLayout.LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f).apply {
            marginEnd = if (showStar) dp(8) else 0
        })
        val favourite = ImageView(context).apply {
            id = R.id.message_list_star_image
            setImageResource(if (filledStar) R.drawable.message_list_star_filled else R.drawable.message_list_star)
            imageTintList = ColorStateList.valueOf(if (filledStar) 0xfff4c430.toInt() else foregroundColor)
            isSelected = filledStar
            visibility = if (showStar) VISIBLE else GONE
            importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
        }
        // The separate star touch target spans the row. Keep its glyph
        // within the subject line height so it cannot push the preview down.
        secondLine.addView(favourite, LinearLayout.LayoutParams(dp(20), dp(20)).apply {
            marginEnd = dp(2)
        })
        if (previewLinesEnabled) content.addView(label("", null).apply {
            id = R.id.message_list_preview
            maxLines = previewLines
        }, LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply { marginEnd = dp(32) })

        actionTarget(
            R.id.message_list_avatar, showAvatar, selectedRow,
            context.getString(if (selectedRow) R.string.swipe_action_deselect else R.string.swipe_action_select),
            { boundAction(onSelect) }, widthDp = 72, atStart = true,
        )
        actionTarget(
            R.id.message_list_star, showStar, filledStar,
            context.getString(if (filledStar) R.string.swipe_action_remove_star else R.string.swipe_action_add_star),
            action = { boundAction(onStar) },
        )

    }

    private fun returnToRest() {
        sliding = false
        if (!ValueAnimator.areAnimatorsEnabled()) translationX = 0f
        else animate().translationX(0f).setDuration(150).start()
    }

    // Observe the entire row, including touches that start on a child action target.
    private fun handleSwipe(event: MotionEvent): Boolean {
        if (event.actionMasked == MotionEvent.ACTION_DOWN) {
            animate().cancel()
            translationX = 0f
            sliding = false
            val edges = ViewCompat.getRootWindowInsets(this)?.getInsets(WindowInsetsCompat.Type.systemGestures())
            canSlide = swipe && event.x > (edges?.left ?: 0) && width - event.x > (edges?.right ?: 0)
            return false
        }
        if (event.pointerCount != 1 || event.actionMasked == MotionEvent.ACTION_CANCEL) {
            if (sliding) returnToRest()
            return false
        }
        val dx = event.rawX - downX
        if (!sliding && event.actionMasked == MotionEvent.ACTION_MOVE) {
            val dy = kotlin.math.abs(event.rawY - downY)
            if (maxOf(kotlin.math.abs(dx), dy) <= slop) return false
            // A reserved edge or scroll can still end inside a clickable child.
            if (!canSlide || kotlin.math.abs(dx) <= 1.5f * dy) {
                cancelBindingInput()
                return true
            }
            sliding = true
            parent?.requestDisallowInterceptTouchEvent(true)
            val cancel = MotionEvent.obtain(event)
            cancel.action = MotionEvent.ACTION_CANCEL
            try { super.dispatchTouchEvent(cancel) } finally { cancel.recycle() }
        }
        if (!sliding) return false
        val limit = width.toFloat()
        translationX = dx.coerceIn(if (swipeLeft == null) 0f else -limit, if (swipeRight == null) 0f else limit)
        if (event.actionMasked == MotionEvent.ACTION_UP) {
            returnToRest()
            if (dx <= -dp(56)) swipeLeft?.let(::boundAction)
            else if (dx >= dp(56)) swipeRight?.let(::boundAction)
        }
        return true
    }

    data class Message(
        val id: Int, val subject: String, val sender: String, val address: String, val preview: String,
        val read: Boolean, val star: Boolean, val active: Boolean = false, val answered: Boolean = false,
        val forwarded: Boolean = false, val attachments: Boolean = false, val threadCount: Int = 0, val account: String = "",
    )

    fun bind(item: Message, selected: Boolean, date: String) = bind(item, selected, date, null, null)

    fun bind(item: Message, selected: Boolean, date: String, owner: Any?, admission: ((Int) -> Boolean)?) {
        val id = item.id
        if (messageId != id || actionOwner != owner) cancelBindingInput()
        val previousSurface = surface
        val previousIcon = statusIcon()
        val previousStar = filledStar
        messageId = id
        actionOwner = owner
        actionAdmission = admission
        selectedRow = selected
        unread = !item.read
        activeRow = item.active
        filledStar = item.star
        answered = item.answered
        forwarded = item.forwarded
        threadCount = item.threadCount
        hasAttachments = item.attachments
        if (unified) findViewById<View>(R.id.message_list_account_indicator).apply {
            visibility = if (item.account.isBlank()) GONE else VISIBLE
            val (fill, ink) = accountTone(item.account)
            setBackgroundColor(if (Color.luminance(colors.surface) < 0.4) fill else ink)
            importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_YES
            contentDescription = item.account
            tooltipText = item.account
        }
        stamp = date
        address = item.address
        sender = item.sender.trim().replace(whitespace, " ").ifBlank { address.trim().ifBlank { "Unknown sender" } }
        subject = item.subject.trim().replace(whitespace, " ").ifBlank { "(No subject)" }
        excerpt = if (previewLinesEnabled) item.preview.trim().replace(whitespace, " ") else ""
        foregroundColor = ink(false)
        previewColor = ink(true)
        if (previousSurface != surface) {
            palette = colors.pageControls.copy(content = foregroundColor, muted = previewColor)
            NativeForeground.bindForegroundBackground(rowSurface, palette, rowFill())
            (background as RippleDrawable).setColor(ColorStateList.valueOf((palette.accent and 0x00ffffff) or 0x22000000))
        }
        isSelected = selectedRow
        isActivated = activeRow
        findViewById<ImageView>(R.id.message_list_status).apply {
            val icon = statusIcon()
            visibility = if (icon == 0) GONE else VISIBLE
            if (previousIcon != icon) setImageResource(icon)
            imageTintList = ColorStateList.valueOf(foregroundColor)
        }
        val firstText = if (senderFirst) sender else subject
        val firstSize = null
        updateLabel(R.id.message_list_first_line, boldWhenUnread(firstText), firstSize).contentDescription = firstLineContentDescription
        updateLabel(
            R.id.message_list_thread_count, threadCount.toString(),
            null, palette.copy(content = previewColor),
        ).visibility = if (showCount) VISIBLE else GONE
        updateLabel(R.id.message_list_date, boldWhenUnread(stamp), null)
        findViewById<ImageView>(R.id.message_list_attachment).apply {
            visibility = if (hasAttachments) VISIBLE else GONE
            imageTintList = ColorStateList.valueOf(foregroundColor)
        }
        if (previewLinesEnabled) updateLabel(R.id.message_list_preview, excerpt, null, palette.copy(content = previewColor)).visibility = if (excerpt.isEmpty()) GONE else VISIBLE
        updateLabel(R.id.message_list_second_line, secondText(), null).apply {
            val params = layoutParams as LinearLayout.LayoutParams
            val margin = if (showStar) dp(8) else 0
            if (params.marginEnd != margin) { params.marginEnd = margin; layoutParams = params }
        }
        findViewById<ImageView>(R.id.message_list_star_image).apply {
            if (previousStar != filledStar) {
                setImageResource(if (filledStar) R.drawable.message_list_star_filled else R.drawable.message_list_star)
            }
            imageTintList = ColorStateList.valueOf(if (filledStar) 0xfff4c430.toInt() else foregroundColor)
            isSelected = filledStar
            visibility = if (showStar) VISIBLE else GONE
        }
        updateAction(R.id.message_list_avatar, showAvatar, selectedRow,
            context.getString(if (selectedRow) R.string.swipe_action_deselect else R.string.swipe_action_select))
        updateAction(R.id.message_list_star, showStar, filledStar,
            context.getString(if (filledStar) R.string.swipe_action_remove_star else R.string.swipe_action_add_star))
        updateAvatar()
    }

    private fun updateLabel(id: Int, value: CharSequence, size: Float?, colors: ControlPalette = palette): MessageRowText =
        findViewById<MessageRowText>(id).apply {
            updateStyle(colors, size)
            if (value !is String || text !is String || text != value) text = value
        }

    private fun updateAction(id: Int, shown: Boolean, selected: Boolean, description: CharSequence) {
        findViewById<View>(id).apply {
            visibility = if (shown) VISIBLE else GONE
            isSelected = selected
            contentDescription = description
        }
    }

    /** Cancel input before changing message/binding identity, never for same-owner state updates. */
    fun cancelBindingInput() {
        removeCallbacks(hold)
        sliding = false
        canSlide = false
        if (translationX != 0f) {
            animate().cancel()
            translationX = 0f
        }
        if (gestureInProgress) {
            val now = SystemClock.uptimeMillis()
            val cancel = MotionEvent.obtain(now, now, MotionEvent.ACTION_CANCEL, 0f, 0f, 0)
            try { super.dispatchTouchEvent(cancel) } finally { cancel.recycle() }
            suppressGesture = true
        }
        activeKeyCode?.let {
            cancelledKeyCode = it
            cancelledKeyDownTime = activeKeyDownTime
            activeKeyCode = null
        }
        cancelPendingInputEvents()
        cancelLongPress()
        clearPressed(this)
    }

    private fun clearPressed(view: View) {
        view.isPressed = false
        view.cancelLongPress()
        view.jumpDrawablesToCurrentState()
        if (view is ViewGroup) for (index in 0 until view.childCount) clearPressed(view.getChildAt(index))
    }

    override fun dispatchTouchEvent(event: MotionEvent): Boolean {
        if (event.actionMasked == MotionEvent.ACTION_DOWN) {
            suppressGesture = false
            gestureInProgress = true
            downX = event.rawX
            downY = event.rawY
            postDelayed(hold, android.view.ViewConfiguration.getLongPressTimeout().toLong())
        }
        val terminal = event.actionMasked == MotionEvent.ACTION_UP || event.actionMasked == MotionEvent.ACTION_CANCEL
        if (terminal || kotlin.math.abs(event.rawX - downX) > slop || kotlin.math.abs(event.rawY - downY) > slop)
            removeCallbacks(hold)
        if (suppressGesture) {
            if (terminal) gestureInProgress = false
            return true
        }
        if (event.actionMasked == MotionEvent.ACTION_POINTER_DOWN) {
            cancelBindingInput()
            return true
        }
        val handled = handleSwipe(event) || super.dispatchTouchEvent(event)
        if (terminal) gestureInProgress = false
        return handled
    }

    override fun onDetachedFromWindow() {
        if (gestureInProgress || activeKeyCode != null || translationX != 0f) cancelBindingInput()
        gestureInProgress = false
        super.onDetachedFromWindow()
    }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        val freshDown = event.action == KeyEvent.ACTION_DOWN && event.repeatCount == 0
        val cancelled = event.keyCode == cancelledKeyCode && event.downTime == cancelledKeyDownTime
        if (cancelled && !freshDown) {
            if (event.action == KeyEvent.ACTION_UP) cancelledKeyCode = null
            return true
        }
        if (freshDown && event.keyCode == cancelledKeyCode) cancelledKeyCode = null
        val handled = super.dispatchKeyEvent(event)
        if (handled && freshDown && isActivationKey(event.keyCode)) {
            activeKeyCode = event.keyCode
            activeKeyDownTime = event.downTime
        } else if (event.action == KeyEvent.ACTION_UP && event.keyCode == activeKeyCode) {
            activeKeyCode = null
        }
        return handled
    }

    private fun isActivationKey(code: Int): Boolean = when (code) {
        KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_NUMPAD_ENTER,
        KeyEvent.KEYCODE_SPACE, KeyEvent.KEYCODE_BUTTON_A -> true
        else -> false
    }

    private fun label(value: CharSequence, sizeSp: Float?, large: Boolean = false): NativeText =
        MessageRowText(context, palette, sizeSp, large).apply {
            text = value
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        }

    private fun boldWhenUnread(value: CharSequence): CharSequence {
        if (!unread || value.isEmpty()) return value
        return SpannableString(value).apply {
            setSpan(StyleSpan(Typeface.BOLD), 0, length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        }
    }

    private companion object {
        val whitespace = Regex("""\s+""")
    }

    private fun secondText() = boldWhenUnread(if (senderFirst) subject else sender)

    private fun updateAvatar() {
        val frame = findViewById<MessageAvatarFrame>(R.id.message_list_avatar_graphic)
        frame.isSelected = selectedRow
        if (!showAvatar) return
        val name = sender.ifBlank { address }
        val hash = (31 * address.hashCode() + name.takeUnless { it == address }.hashCode()) and Int.MAX_VALUE
        val fill = if (selectedRow || backgrounds.isEmpty()) colors.secondaryContainer else backgrounds[hash % backgrounds.size]
        frame.bindSurface(colors.pageControls, fill)
        frame.findViewById<ImageView>(R.id.message_list_selected).apply {
            visibility = if (selectedRow) VISIBLE else GONE
            imageTintList = ColorStateList.valueOf(colors.onSecondaryContainer)
        }
        frame.findViewById<ContactLetter>(R.id.message_list_avatar_image).apply {
            visibility = if (selectedRow) GONE else VISIBLE
            if (!selectedRow) bind(name, fill)
        }
    }

    private fun avatar(): View = MessageAvatarFrame(context, colors.pageControls).apply {
        isSelected = selectedRow
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
        val image = ContactLetter(context)
        image.id = R.id.message_list_avatar_image
        image.visibility = if (selectedRow) GONE else VISIBLE
        image.importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
        addView(image, FrameLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
        addView(ImageView(context).apply {
            id = R.id.message_list_selected
            visibility = if (selectedRow) VISIBLE else GONE
            setImageResource(R.drawable.message_list_check)
            imageTintList = ColorStateList.valueOf(colors.onSecondaryContainer)
            setPadding(dp(4), dp(4), dp(4), dp(4))
            importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
        }, FrameLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
    }

    private fun actionTarget(
        viewId: Int,
        shown: Boolean,
        selected: Boolean,
        description: CharSequence,
        action: () -> Unit,
        widthDp: Int = 48,
        atStart: Boolean = false,
    ): View = View(context).apply {
        id = viewId
        visibility = if (shown) VISIBLE else GONE
        isSelected = selected
        isFocusable = true
        contentDescription = description
        setOnClickListener { action() }
        this@NativeMessageItemView.addView(
            this, FrameLayout.LayoutParams(
                dp(widthDp), LayoutParams.MATCH_PARENT, Gravity.TOP or (if (atStart) Gravity.START else Gravity.END),
            ),
        )
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).roundToInt()
}

/**
 * Applies the source BodyLarge/BodyMedium metrics before an optional configured font size.
 * Extra natural leading survives custom sizes, as it did with TextView.setTextSize().
 */
private class MessageRowText(
    context: Context,
    palette: ControlPalette,
    private var configuredSizeSp: Float?,
    private val large: Boolean,
) : NativeText(context, palette, rowTextStyle(large)) {
    init {
        applyConfiguredSize()
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        applyConfiguredSize()
    }

    fun updateStyle(palette: ControlPalette, configuredSizeSp: Float?) {
        applyPalette(palette)
        if (this.configuredSizeSp != configuredSizeSp) {
            this.configuredSizeSp = configuredSizeSp
            applyConfiguredSize()
        }
    }

    private fun applyConfiguredSize() {
        val sourceStyle = rowTextStyle(large)
        applyExtraLineSpacing(null)
        applyStyle(sourceStyle)
        val size = configuredSizeSp ?: return
        val sourceLeading = lineSpacingExtra.coerceAtLeast(0f)
        applyStyle(sourceStyle.copy(sizeSp = size, lineHeightSp = null))
        applyExtraLineSpacing(sourceLeading)
    }
}

private fun rowTextStyle(large: Boolean): NativeTextStyle = NativeTextStyle(
    sizeSp = if (large) 16f else 14f,
    lineHeightSp = if (large) 24f else 20f,
    weight = 400,
    letterSpacing = if (large) 0.03125f else 0.01785714f,
    includeFontPadding = true,
)

/**
 * Keeps the thread count beside the measured title; attachment and date stay at the logical end.
 */
private class MessageRowHeader(context: Context) : ViewGroup(context) {
    private var textBaseline = 0
    // Measurement grants the actual logical gutters; layout must consume the
    // same grants, not the requested margins after the row runs out of width.
    private val measuredStarts = IntArray(6)
    private val measuredEnds = IntArray(6)

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val available = (MeasureSpec.getSize(widthMeasureSpec) - paddingStart - paddingEnd).coerceAtLeast(0)
        var remaining = available
        // Account marker, status, thread count and attachment have stable positions.
        for (index in intArrayOf(0, 1, 3, 4)) {
            measurePart(index, remaining, heightMeasureSpec)
            remaining -= outerWidth(index)
        }
        // Leave room for the sender even with a long localized timestamp.
        measurePart(5, remaining / 2, heightMeasureSpec)
        measurePart(2, remaining - outerWidth(5), heightMeasureSpec)
        val contentHeight = measureLine()
        var desiredWidth = paddingStart + paddingEnd
        for (index in 0 until childCount) desiredWidth += outerWidth(index)
        setMeasuredDimension(
            resolveSize(desiredWidth, widthMeasureSpec),
            resolveSize(contentHeight + paddingTop + paddingBottom, heightMeasureSpec),
        )
    }

    private fun measureLine(): Int {
        var ascent = 0
        var descent = 0
        var tallest = 0
        for (index in 0 until childCount) {
            val child = getChildAt(index)
            if (child.visibility == GONE) continue
            tallest = maxOf(tallest, child.measuredHeight)
            if (child.baseline >= 0) {
                ascent = maxOf(ascent, child.baseline)
                descent = maxOf(descent, child.measuredHeight - child.baseline)
            }
        }
        textBaseline = paddingTop + ascent
        return maxOf(tallest, ascent + descent)
    }

    private fun measurePart(index: Int, available: Int, heightMeasureSpec: Int) {
        val child = getChildAt(index)
        measuredStarts[index] = 0
        measuredEnds[index] = 0
        if (child.visibility == GONE) return
        val params = child.layoutParams as MarginLayoutParams
        val exactWidth = params.width.takeIf { it > 0 }
        // Keep a native icon, or at least an ellipsis-sized text affordance,
        // ahead of decoration when the granted remainder is genuinely tight.
        val contentMinimum = exactWidth ?: (child as? NativeText)?.let {
            kotlin.math.ceil(it.paint.measureText("…")).toInt() + it.compoundPaddingLeft + it.compoundPaddingRight
        } ?: child.minimumWidth
        val gutterBudget = (available - contentMinimum.coerceAtLeast(0)).coerceAtLeast(0)
        measuredStarts[index] = params.marginStart.coerceIn(0, gutterBudget)
        measuredEnds[index] = params.marginEnd.coerceIn(0, gutterBudget - measuredStarts[index])
        val width = available - measuredStarts[index] - measuredEnds[index]
        child.measure(
            MeasureSpec.makeMeasureSpec(
                exactWidth?.coerceAtMost(width) ?: width,
                if (exactWidth == null) MeasureSpec.AT_MOST else MeasureSpec.EXACTLY,
            ),
            getChildMeasureSpec(heightMeasureSpec, paddingTop + paddingBottom, params.height),
        )
    }

    private fun outerWidth(index: Int): Int {
        val child = getChildAt(index)
        if (child.visibility == GONE) return 0
        return measuredStarts[index] + child.measuredWidth + measuredEnds[index]
    }

    override fun onLayout(changed: Boolean, left: Int, top: Int, right: Int, bottom: Int) {
        var leading = paddingStart
        for (index in 0..3) {
            place(index, leading)
            leading += outerWidth(index)
        }
        var trailing = width - paddingEnd
        for (index in intArrayOf(5, 4)) {
            trailing -= outerWidth(index)
            place(index, trailing)
        }
    }

    private fun place(index: Int, logicalStart: Int) {
        val child = getChildAt(index)
        if (child.visibility == GONE) return
        val start = logicalStart + measuredStarts[index]
        val x = if (layoutDirection == LAYOUT_DIRECTION_RTL) width - start - child.measuredWidth else start
        val title = getChildAt(2)
        val titleTop = textBaseline - title.baseline
        val y = when {
            child.baseline >= 0 -> textBaseline - child.baseline
            child.id == R.id.message_list_attachment -> paddingTop
            else -> titleTop + (title.measuredHeight - child.measuredHeight) / 2
        }
        child.layout(x, y, x + child.measuredWidth, y + child.measuredHeight)
    }
}

private class MessageAvatarFrame(context: Context, palette: ControlPalette) :
    NativeRoundedClipLayout(context, radiusPx = null, softwareClip = true) {
    private val fill = NativeForeground.foregroundBackground(palette, Color.TRANSPARENT)
    init { background = fill }
    fun bindSurface(palette: ControlPalette, color: Int) = NativeForeground.bindForegroundBackground(fill, palette, color)
}

private class ContactLetter(context: Context) : View(context) {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val bounds = Rect()
    private var letter = "?"
    private val pattern = Regex("\\p{L}\\p{M}*")

    fun bind(sender: String, color: Int) {
        letter = pattern.find(sender)?.value?.uppercase() ?: "?"
        val luminance = androidx.core.graphics.ColorUtils.calculateLuminance(color)
        paint.color = if (1.05 / (luminance + 0.05) >= 4.5) Color.WHITE else Color.BLACK
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        paint.textSize = width * 0.65f
        paint.getTextBounds(letter, 0, letter.length, bounds)
        canvas.drawText(letter, (width - paint.measureText(letter)) / 2f, (height + bounds.height()) / 2f, paint)
    }
}
