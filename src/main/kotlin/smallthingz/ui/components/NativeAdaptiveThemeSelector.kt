package smallthingz.ui.components

import android.content.Context
import android.content.res.Configuration
import android.graphics.Rect
import android.os.SystemClock
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import androidx.core.view.children
import kotlin.math.ceil
import smallthingz.ui.common.DropdownContent
import smallthingz.ui.common.DropdownField
import smallthingz.ui.common.DropdownGroup
import smallthingz.ui.common.NativeSurfaceInputAdmission
import smallthingz.ui.text.font.createFontFamilyResolver
import smallthingz.ui.unit.Density

/**
 * Responsive retained Theme row for an already-inset Settings section.
 * Wide layouts show the library's localized segmented options; narrow
 * layouts use the window-scoped dropdown owner. The application supplies
 * only its current semantic colors, committed selection and persistence.
 *
 * [requestMode] must synchronously commit an accepted selection. Call
 * [refresh] after external mode or palette changes while this row remains
 * attached. Detach retires popup/gesture state; [close] permanently ends
 * the owner's row. The supplied dropdown group remains host-owned.
 */
class NativeAdaptiveThemeSelector(
    context: Context,
    private val dropdownOwner: DropdownGroup,
    private val colors: () -> NativeColorScheme,
    private val currentMode: () -> NativeThemeMode,
    private val appearance: NativeUiAppearance = NativeUiAppearance.Default,
    private val inputAllowed: () -> Boolean = { true },
    private val requestMode: (NativeThemeMode) -> Boolean,
) : FrameLayout(context), NativeSurfaceInputAdmission, AutoCloseable {
    private var closed = false

    private fun acceptsSelection(): Boolean =
        !closed && pendingResize == null && isAttachedToWindow && isShown &&
            isEnabled && hasWindowFocus() && inputAllowed()

    override fun admitsSurfaceInput(descendant: View): Boolean = acceptsSelection()

    private fun onSelectionRequest(choice: NativeThemeMode): Boolean {
        if (!acceptsSelection()) return false
        val current = currentMode()
        if (current != boundMode) {
            bindCommittedMode()
            return false
        }
        if (choice == current || !requestMode(choice) || closed) return false
        bindCommittedMode()
        return currentMode() == choice
    }
    private var selector: NativeThemeSelector? = null
    private var boundMode: NativeThemeMode? = null

    private var capsule: NativeSegmentedControl? = null
    private var singleLineWidth = 0
    private var fieldWidth = -1
    private var pendingResize: Runnable? = null
    private var latestWidth = 0
    private var dropdown: DropdownField<NativeThemeMode>? = null
    private var dropdownGroup: NativeGroupLayout? = null

    private var touchTarget: ThemeTouchTarget? = null

    init {
        filterTouchesWhenObscured = true
    }

    override fun setEnabled(enabled: Boolean) {
        val changed = enabled != isEnabled
        super.setEnabled(enabled)
        if (!changed) return
        if (!enabled) {
            touchTarget?.cancelInput()
            // Disable before closing so the popup cannot restore focus to a
            // retired trigger. DropdownGroup.retire targets only this field,
            // never another Settings row that happens to own the overlay.
            dropdown?.let { field ->
                field.view.cancelPendingInputEvents()
                field.view.isPressed = false
                field.view.isEnabled = false
                field.view.isFocusable = false
                dropdownOwner.retire(field)
            }
        }
        syncChildEnabled()
        if (!enabled && hasFocus()) clearFocus()
    }

    private fun syncChildEnabled() {
        val enabled = isEnabled && !closed
        selector?.bindEnabled(enabled)
        touchTarget?.isEnabled = enabled
        // A posted presentation change intentionally fenced the old field.
        // Re-enabling must not resurrect that field before it is retired.
        dropdown?.view?.let { trigger ->
            val triggerEnabled = enabled && pendingResize == null
            trigger.isEnabled = triggerEnabled
            trigger.isFocusable = triggerEnabled
            if (!triggerEnabled) {
                trigger.cancelPendingInputEvents()
                trigger.isPressed = false
            }
        }
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        if (!closed && selector == null) {
            val mode = currentMode()
            boundMode = mode
            selector = appearance.settingsSelectors.createThemeSelectorInInsetSection(
                context = context,
                palette = colors().settingsControls,
                selected = mode,
                textDensity = Density(context),
                fontResolver = createFontFamilyResolver(context),
                inputAllowed = { acceptsSelection() && touchTarget?.isShown == true },
                onSelectionRequest = { requested -> onSelectionRequest(requested) },
            ).also { control ->
                capsule = control.children.filterIsInstance<NativeSegmentedControl>().single()
                control.bindEnabled(isEnabled)
                control.filterTouchesWhenObscured = true
                val target = ThemeTouchTarget(context, control) {
                    acceptsSelection()
                }
                target.isEnabled = isEnabled
                touchTarget = target
                addView(target, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
            }
        }
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        if (touchTarget != null) {
            val available = if (MeasureSpec.getMode(widthMeasureSpec) == MeasureSpec.UNSPECIFIED) Int.MAX_VALUE
                else (MeasureSpec.getSize(widthMeasureSpec)).coerceAtLeast(0)
            latestWidth = available
            val owner = dropdownOwner
            val useDropdown = requiresDropdown(available)
            val willRetire = dropdown != null && (!useDropdown || fieldWidth != available)
            val willCreate = useDropdown && dropdown == null
            if (pendingResize == null) {
                if ((willRetire || willCreate) && owner.isExpanded) {
                    deferResize(owner, dropdown)
                } else {
                    setPresentation(available)
                }
            }
        }
        super.onMeasure(widthMeasureSpec, heightMeasureSpec)
    }

    private fun requiresDropdown(available: Int): Boolean {
        val segments = capsule ?: return false
        if (singleLineWidth == 0) {
            // Measure the actual icon/label cells. The title can occupy its own line.
            val natural = MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED)
            segments.measure(natural, natural)
            singleLineWidth = segments.measuredWidth
            selector?.forceLayout()
            touchTarget?.forceLayout()
        }
        return available < singleLineWidth
    }

    private fun deferResize(owner: DropdownGroup, oldField: DropdownField<NativeThemeMode>?) {
        // A live popup is a sibling in the ancestor content frame. Closing its field,
        // detaching its anchor, or rebinding its group theme here can change that frame's
        // child count during measurement. Leave its focus target intact until traversal ends.
        val transition = Runnable {
            pendingResize = null
            if (!closed && isAttachedToWindow && dropdownOwner === owner && dropdown === oldField) {
                setPresentation(latestWidth, retireOldField = oldField != null)
                requestLayout()
            }
        }
        pendingResize = transition
        touchTarget?.cancelInput()
        oldField?.view?.let { trigger ->
            trigger.cancelPendingInputEvents()
            trigger.setOnClickListener(null)
            trigger.isClickable = false
        }
        post(transition)
    }

    private fun setPresentation(available: Int, retireOldField: Boolean = false) {
        val target = touchTarget ?: return
        val owner = dropdownOwner
        val useDropdown = requiresDropdown(available)
        val hadFocus = target.hasFocus() || dropdown?.view?.hasFocus() == true
        val focusReturnedToField = (retireOldField || !useDropdown || fieldWidth != available) && retireDropdown()
        fieldWidth = available
        if (useDropdown && target.visibility == VISIBLE) target.cancelInput()
        target.visibility = if (useDropdown) GONE else VISIBLE
        if (useDropdown && dropdown == null) createDropdown(owner)
        if (isEnabled && (hadFocus || focusReturnedToField) && !hasFocus()) {
            if (useDropdown) dropdown?.view?.requestFocus() else target.requestFocus(View.FOCUS_FORWARD)
        }
    }

    private fun content(mode: NativeThemeMode) = DropdownContent(
        context.getString(smallthingz.ui.R.string.native_theme_title), mode, NativeThemeMode.entries,
    ) { context.getString(it.labelRes) }

    private fun createDropdown(owner: DropdownGroup) {
        val group = appearance.groupSurfaces.settingsGroup.create(context)
        val field = owner.field(context, content(checkNotNull(boundMode)), { rootView }) { mode ->
            if (acceptsSelection() && dropdownOwner === owner && dropdownGroup === group && group.isShown) {
                onSelectionRequest(mode)
            }
        }
        dropdown = field
        dropdownGroup = group
        field.view.isEnabled = isEnabled
        field.view.isFocusable = isEnabled
        field.view.filterTouchesWhenObscured = true
        group.addRow(field.view, NativeGroupLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
        appearance.groupSurfaces.settingsGroup.bind(group, colors())
        addView(group, LayoutParams(-1, -2))
    }

    private fun retireDropdown(): Boolean {
        pendingResize?.let { removeCallbacks(it) }
        pendingResize = null
        val field = dropdown ?: return false
        dropdown = null
        val group = dropdownGroup
        dropdownGroup = null
        val trigger = field.view
        var hadKeyboardFocus = trigger.hasFocus()
        // Closing the modal restores its previous focus before the field disables its trigger.
        // A different previous owner keeps focus when this row changes shape.
        trigger.onFocusChangeListener = OnFocusChangeListener { view, focused ->
            if (view.isEnabled && view.isFocusable) hadKeyboardFocus = focused
        }
        try {
            field.close()
        } finally {
            trigger.onFocusChangeListener = null
            if (group != null) removeView(group)
        }
        return hadKeyboardFocus
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        // The screen owner dismisses old popup geometry while retaining the focused trigger.
        refresh()
    }

    /** Silently rebind committed owner state and current resources. */
    fun refresh() {
        if (!closed) bindCommittedMode(force = true)
    }

    override fun onDetachedFromWindow() {
        releasePresentation()
        super.onDetachedFromWindow()
    }

    override fun close() {
        if (closed) return
        closed = true
        releasePresentation()
    }

    private fun releasePresentation() {
        retireDropdown()
        capsule = null
        singleLineWidth = 0
        fieldWidth = -1
        touchTarget?.close()
        touchTarget = null
        selector = null
        boundMode = null
        removeAllViews()
    }


    private fun bindCommittedMode(force: Boolean = false) {
        val mode = currentMode()
        if (!force && mode == boundMode) return
        boundMode = mode
        singleLineWidth = 0
        val palette = colors()
        selector?.bind(mode, palette.settingsControls, Density(context), createFontFamilyResolver(context))
        dropdownGroup?.let { appearance.groupSurfaces.settingsGroup.bind(it, palette) }
        dropdown?.bind(content(mode))
        // Native option/field binding can publish its own enabled state. The
        // adaptive owner remains authoritative across refresh/configuration.
        syncChildEnabled()
        requestLayout()
    }
}

private class ThemeTouchTarget(
    context: Context,
    private val content: View,
    inputAllowed: () -> Boolean = { true },
) : FrameLayout(context), NativeInputGate, AutoCloseable {
    private var inputAllowed: (() -> Boolean)? = inputAllowed
    private var closed = false
    private var forwardedTouchTarget: NativeSegmentedChoice? = null

    override val acceptsNativeInput: Boolean
        get() = !closed && isEnabled && isAttachedToWindow && isShown && hasWindowFocus() &&
            inputAllowed?.invoke() == true

    init {
        require(content is NativeSegmentedControl || content is NativeThemeSelector)
        require(content.parent == null) { "Segmented content already has an owner" }
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
        filterTouchesWhenObscured = true
        minimumHeight = minimumTargetHeight()
        addView(content, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT, Gravity.CENTER_VERTICAL))
    }

    override fun dispatchTouchEvent(event: MotionEvent): Boolean {
        if (!onFilterTouchEventForSecurity(event) || !acceptsNativeInput) {
            cancelAllGestures(event)
            return false
        }
        if (event.actionMasked == MotionEvent.ACTION_DOWN) {
            cancelForwardedGesture(event)
            val choices = content.findChoiceHost()
            if (choices != null && acceptsForwardedTouch(choices)) {
                val bounds = choiceBounds(choices)
                val extra = ((48f * resources.displayMetrics.density - bounds.height()) / 2f).coerceAtLeast(0f)
                // NativeSegmentedChoice projects only external DOWN into the visual child.
                // Subsequent motion keeps its real geometry for native cancellation.
                if (event.x >= bounds.left && event.x < bounds.right &&
                    event.y >= bounds.top - extra && event.y < bounds.bottom + extra &&
                    (event.y < bounds.top || event.y >= bounds.bottom)
                ) {
                    if (dispatchToChoices(choices, event)) {
                        forwardedTouchTarget = choices
                        return true
                    }
                }
            }
        } else {
            forwardedTouchTarget?.let { choices ->
                if (!acceptsForwardedTouch(choices)) {
                    cancelForwardedGesture(event)
                    return false
                }
                val handled = dispatchToChoices(choices, event)
                if (event.actionMasked == MotionEvent.ACTION_UP || event.actionMasked == MotionEvent.ACTION_CANCEL) {
                    forwardedTouchTarget = null
                }
                return handled
            }
        }
        return super.dispatchTouchEvent(event)
    }

    private fun View.findChoiceHost(): NativeSegmentedChoice? {
        if (this is NativeSegmentedChoice) return this
        if (this is ViewGroup) {
            for (index in 0 until childCount) {
                getChildAt(index).findChoiceHost()?.let { return it }
            }
        }
        return null
    }

    private fun acceptsForwardedTouch(choices: NativeSegmentedChoice): Boolean {
        if (!choices.isAttachedToWindow || !choices.isShown || !choices.isEnabled ||
            (content as NativeInputGate).acceptsNativeInput.not()
        ) {
            return false
        }
        var ancestor = choices.parent
        while (ancestor != null && ancestor !== this) ancestor = ancestor.parent
        return ancestor === this
    }

    private fun choiceBounds(choices: NativeSegmentedChoice) = Rect(0, 0, choices.width, choices.height).also {
        offsetDescendantRectToMyCoords(choices, it)
    }

    private fun dispatchToChoices(choices: NativeSegmentedChoice, event: MotionEvent): Boolean {
        val bounds = choiceBounds(choices)
        val local = MotionEvent.obtain(event)
        local.offsetLocation(-bounds.left.toFloat(), -bounds.top.toFloat())
        return try {
            choices.dispatchTouchEvent(local)
        } finally {
            local.recycle()
        }
    }

    private fun cancelForwardedGesture(event: MotionEvent? = null) {
        val choices = forwardedTouchTarget ?: return
        forwardedTouchTarget = null
        val now = SystemClock.uptimeMillis()
        val cancel = event?.let { MotionEvent.obtain(it) }
            ?: MotionEvent.obtain(now, now, MotionEvent.ACTION_CANCEL, 0f, 0f, 0)
        cancel.action = MotionEvent.ACTION_CANCEL
        try {
            choices.dispatchTouchEvent(cancel)
        } finally {
            cancel.recycle()
        }
    }

    private fun cancelAllGestures(event: MotionEvent? = null) {
        cancelForwardedGesture(event)
        val now = SystemClock.uptimeMillis()
        val cancel = event?.let { MotionEvent.obtain(it) }
            ?: MotionEvent.obtain(now, now, MotionEvent.ACTION_CANCEL, 0f, 0f, 0)
        cancel.action = MotionEvent.ACTION_CANCEL
        try {
            super.dispatchTouchEvent(cancel)
        } finally {
            cancel.recycle()
        }
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        minimumHeight = minimumTargetHeight()
    }

    /** Cancels a suspended owner's input without closing controls or changing selection/focus. */
    fun cancelInput() {
        cancelAllGestures()
        content.cancelPendingInputEvents()
        // Native choices are Android CheckBoxes. Pending-event cancellation removes posted
        // callbacks, while clearing pressed also prevents a later unmatched confirm-key UP.
        content.findChoiceHost()?.let { choices ->
            for (index in 0 until choices.childCount) choices.getChildAt(index).isPressed = false
        }
    }

    override fun onWindowFocusChanged(hasWindowFocus: Boolean) {
        super.onWindowFocusChanged(hasWindowFocus)
        if (!hasWindowFocus) cancelInput()
    }

    override fun onDetachedFromWindow() {
        cancelInput()
        super.onDetachedFromWindow()
    }

    override fun close() {
        if (closed) return
        cancelInput()
        closed = true
        inputAllowed = null
        (content as AutoCloseable).close()
        removeAllViews()
    }

    private fun minimumTargetHeight(): Int = ceil(48f * resources.displayMetrics.density).toInt()
}
