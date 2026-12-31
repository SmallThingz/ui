/*
 * Source-derived from AndroidX UI 1.11.2 AndroidPopup.android.kt and Material3 1.4.0
 * AndroidMenu.android.kt. Copyright 2020-2023 The Android Open Source Project.
 * Licensed under the Apache License, Version 2.0:
 * https://www.apache.org/licenses/LICENSE-2.0
 */
package smallthingz.ui.components

import android.graphics.PixelFormat
import android.graphics.Rect
import android.os.Build
import android.view.Gravity
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.ViewTreeObserver
import android.view.WindowManager
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityManager
import android.window.OnBackInvokedCallback
import android.window.OnBackInvokedDispatcher
import androidx.activity.BackEventCompat
import androidx.annotation.RequiresApi
import smallthingz.ui.text.NativeTypography
import smallthingz.ui.text.TextStyle
import smallthingz.ui.text.font.FontFamily
import smallthingz.ui.scroll.NativeVerticalScrollState
import smallthingz.ui.runtime.MonotonicFrameClock
import smallthingz.ui.unit.Density
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.findViewTreeLifecycleOwner
import androidx.lifecycle.findViewTreeViewModelStoreOwner
import androidx.lifecycle.setViewTreeLifecycleOwner
import androidx.lifecycle.setViewTreeViewModelStoreOwner
import androidx.savedstate.findViewTreeSavedStateRegistryOwner
import androidx.savedstate.setViewTreeSavedStateRegistryOwner
import smallthingz.ui.input.phase.PhasePointerRoot
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

/** Actual focusable sub-panel with the released Android Popup flags and geometry. */
class NativePopupMenu<I> private constructor(
    private val anchor: View,
    private var palette: NativeColorScheme,
    private val menu: NativeMenuContent<I>,
    private val density: Density,
    private val recipe: NativeAnchoredMenuRecipe,
    private val frames: MonotonicFrameClock,
    private val scope: CoroutineScope,
    private val input: NativeMenuPointerBinding<I>,
    private val onDismissRequest: () -> Unit,
    private val onTerminal: () -> Unit,
) : PhasePointerRoot(
    anchor.context,
    rootToScreen = input.geometry::rootToScreen,
    coordinates = input.geometry::coordinates,
    hitLayout = input.layout,
    prepareCoordinates = input.geometry::begin,
), AutoCloseable {
    private constructor(anchor: View, density: Density, frames: MonotonicFrameClock,
                        scope: CoroutineScope, parts: Parts<I>, onDismissRequest: () -> Unit,
                        onTerminal: () -> Unit, recipe: NativeAnchoredMenuRecipe) :
        this(anchor, parts.palette, parts.content, density, recipe, frames, scope, parts.input, onDismissRequest, onTerminal)

    constructor(anchor: View, density: Density, typography: NativeTypography, resolver: FontFamily.Resolver,
                palette: NativeColorScheme, state: NativeVerticalScrollState,
                frames: MonotonicFrameClock, scope: CoroutineScope, icons: NativeMenuIcons<I>,
                recipe: NativeAnchoredMenuRecipe = NativeAnchoredMenuRecipe.Default,
                onDismissRequest: () -> Unit, onTerminal: () -> Unit) :
        this(anchor, density, frames, scope,
            Parts(anchor, density, typography.buttonLabelStyle, resolver, palette, state, frames, scope, icons, recipe),
            onDismissRequest, onTerminal, recipe)

    private var render: () -> Unit = { menu.bindActions(emptyList(), recipe.colors(palette)) }

    fun bindTheme(palette: NativeColorScheme) {
        this.palette = palette
        render()
    }

    fun <T> bindChoices(choices: NativeMenuChoices<T>, select: (T) -> Unit) {
        val snapshot = choices.copy(options = choices.options.toList())
        render = { menu.bind(snapshot, recipe.colors(palette)) { value -> if (acceptsInput && ownerStillValid()) select(value) } }
        render()
        input.refreshRows()
    }

    fun bindActions(actions: List<NativeMenuAction<I>>) {
        val snapshot = actions.map { action ->
            // Fresh unkeyed content cannot retain an in-flight press. Theme-only renders
            // reuse this snapshot and its exact keys.
            action.copy(ownerKey = action.ownerKey ?: Any(), onClick = { if (acceptsInput && ownerStillValid()) action.onClick() })
        }
        render = { menu.bindActions(snapshot.map { it.resolve(palette) }, recipe.colors(palette)) }
        render()
        input.refreshRows()
    }

    private class Parts<I>(anchor: View, density: Density, style: TextStyle, resolver: FontFamily.Resolver,
                           val palette: NativeColorScheme, state: NativeVerticalScrollState,
                           frames: MonotonicFrameClock, scope: CoroutineScope, icons: NativeMenuIcons<I>,
                           recipe: NativeAnchoredMenuRecipe) {
        val content: NativeMenuContent<I>
        val input: NativeMenuPointerBinding<I>
        init {
            lateinit var binding: NativeMenuPointerBinding<I>
            content = NativeMenuContent(anchor.context, density, style, resolver, recipe.colors(palette), recipe, icons,
                state, frames, scope) { event -> binding.interestedParent(event) }
            binding = NativeMenuPointerBinding(content, density)
            input = binding
        }
    }

    private val manager = context.getSystemService(WindowManager::class.java)
    private val params = WindowManager.LayoutParams().apply {
        gravity = Gravity.START or Gravity.TOP
        flags = WindowManager.LayoutParams.FLAG_WATCH_OUTSIDE_TOUCH or
            (((anchor.rootView.layoutParams as? WindowManager.LayoutParams)?.flags ?: 0) and
                WindowManager.LayoutParams.FLAG_SECURE)
        type = WindowManager.LayoutParams.TYPE_APPLICATION_SUB_PANEL
        token = anchor.applicationWindowToken
        width = WindowManager.LayoutParams.WRAP_CONTENT
        height = WindowManager.LayoutParams.WRAP_CONTENT
        format = PixelFormat.TRANSLUCENT
        title = context.getString(smallthingz.ui.R.string.default_popup_window_title)
    }
    private val visibleFrame = Rect()
    private val anchorVisible = Rect()
    private val location = IntArray(2)
    private var origin: NativeMenuOrigin? = null
    private var originMapper: NativeMenuOriginMapper? = null

    /** Null restores the ordinary full-anchor placement used by keyboard/accessibility menus. */
    fun setOrigin(value: NativeMenuOrigin?) {
        val next = value?.takeIf { it.x.isFinite() && it.y.isFinite() }
        if (origin == next) return
        origin = next
        if (next != null && originMapper == null) originMapper = NativeMenuOriginMapper()
        updatePosition(force = true)
    }
    private val animationLayer = NativeAnchoredMenuPanel(menu, density, recipe, drivesMotion = false)
    private var frameJob: Job? = null
    private var back: Any? = null
    private var added = false
    private var closed = false
    private enum class InputState { ADMITTED, DISMISSED, ACTION_ACCEPTED }
    private var inputState = InputState.ADMITTED
    private var retiringOwner = false
    private var terminalDelivered = false
    private var popupFocusGeneration: Long? = null
    private val acceptsInput get() = !closed && !retiringOwner && inputState == InputState.ADMITTED &&
        anchor.isAttachedToWindow && anchor.isShown && anchor.isEnabled && anchor.windowVisibility == VISIBLE
    private var inputGeneration = 0L
    private var admittedFlags = 0
    private var admittedAccessibility = IMPORTANT_FOR_ACCESSIBILITY_AUTO
    private var positioned = false
    private var menuMeasured = false
    private var previousAnchor: NativeMenuBounds? = null
    private var previousMenuWidth = -1
    private var previousMenuHeight = -1
    private var previousWindowWidth = -1
    private var previousWindowHeight = -1
    private var previousRtl: Boolean? = null
    private var anchorObserver: ViewTreeObserver? = null
    private var anchorLifecycle: Lifecycle? = null
    private val anchorLayout = ViewTreeObserver.OnGlobalLayoutListener { updatePosition(checkFrame = true) }
    private val anchorScroll = ViewTreeObserver.OnScrollChangedListener { updatePosition() }
    // A real owner traversal observes layout AND translation/scale/rotation without
    // requesting a frame of its own. Retain the old full-anchor/point mapping.
    private val anchorPreDraw = ViewTreeObserver.OnPreDrawListener { updatePosition(); true }
    private val anchorAttachment = object : View.OnAttachStateChangeListener {
        override fun onViewAttachedToWindow(view: View) = Unit
        override fun onViewDetachedFromWindow(view: View) { if (added) retireOwner() }
    }
    private val anchorEvents = LifecycleEventObserver { _, event ->
        if (added && (event == Lifecycle.Event.ON_PAUSE || event == Lifecycle.Event.ON_STOP ||
                event == Lifecycle.Event.ON_DESTROY)) retireOwner()
    }

    private fun anchorAdmitted() = anchor.isAttachedToWindow && anchor.isShown && anchor.isLaidOut &&
        anchor.isEnabled && anchor.windowVisibility == VISIBLE && anchor.width > 0 && anchor.height > 0 &&
        anchor.acceptsNativeInput() && anchor.getGlobalVisibleRect(anchorVisible)

    private fun ownerStillValid(): Boolean {
        if (closed || retiringOwner) return false
        if (anchorAdmitted()) return true
        if (added) retireOwner()
        return false
    }

    private fun deliverTerminal() {
        if (closed || terminalDelivered) return
        val generation = inputGeneration
        terminalDelivered = true
        var primary: Throwable? = null
        try { onTerminal() }
        catch (failure: Throwable) { primary = failure; throw failure }
        finally {
            // No settled clock remains to retire a callback that only cleared its own state.
            // Reentrant explicit reopening is a new generation and still owns the Window.
            if (!closed && inputGeneration == generation && inputState != InputState.ADMITTED &&
                !animationLayer.motionShouldExist) {
                try { close() } catch (cleanup: Throwable) {
                    val failure = primary
                    if (failure == null) throw cleanup
                    if (failure !== cleanup) failure.addSuppressed(cleanup)
                }
            }
        }
    }

    /** Anchor loss is not an animated, input-owning exit. The exact old window retires even
     * if its caller's terminal notification fails or only clears application state. */
    private fun retireOwner() {
        if (closed || retiringOwner) return
        retiringOwner = true
        val cancel = inputState == InputState.ADMITTED
        inputState = InputState.DISMISSED
        val generation = ++inputGeneration
        var failure: Throwable? = null
        fun cleanup(block: () -> Unit) {
            try { block() } catch (problem: Throwable) {
                val first = failure
                if (first == null) failure = problem else if (first !== problem) first.addSuppressed(problem)
            }
        }
        if (cancel) cleanup { cancelHeldInput(generation) }
        cleanup { deliverTerminal() }
        cleanup { close() }
        failure?.let { throw it }
    }

    private fun removeAnchorObservers() {
        anchorObserver?.takeIf { it.isAlive }?.let {
            it.removeOnGlobalLayoutListener(anchorLayout)
            it.removeOnScrollChangedListener(anchorScroll)
            it.removeOnPreDrawListener(anchorPreDraw)
        }
        anchorObserver = null
        anchor.removeOnAttachStateChangeListener(anchorAttachment)
        anchorLifecycle?.removeObserver(anchorEvents)
        anchorLifecycle = null
    }

    init {
        menu.column.rowInputAllowed = { acceptsInput }
        input.bindRoot(this)
        id = android.R.id.content
        setViewTreeLifecycleOwner(anchor.findViewTreeLifecycleOwner())
        setViewTreeViewModelStoreOwner(anchor.findViewTreeViewModelStoreOwner())
        setViewTreeSavedStateRegistryOwner(anchor.findViewTreeSavedStateRegistryOwner())
        isSaveEnabled = false // The screen owner saves each retained ScrollState exactly once.
        clipChildren = false
        clipToPadding = false
        configureNativeFocusParking()
        // Compose enters an eligible menu item in keyboard mode; touch mode keeps root focus.
        descendantFocusability = FOCUS_AFTER_DESCENDANTS
        super.setLayoutDirection(anchor.layoutDirection)
        elevation = recipe.windowShadowInsetDp * density.density
        outlineProvider = NativeWindowShadowOutline
        if (Build.VERSION.SDK_INT >= 29) isForceDarkAllowed = false
        addView(animationLayer)
    }

    fun show() {
        check(!added && !closed)
        if (!anchorAdmitted()) { retireOwner(); return }
        animationLayer.retargetMotion(true)
        // Mark before addView, because its synchronous attach callback starts the frame owner.
        added = true
        try { manager.addView(this,params) }
        catch (failure: Throwable) {
            added = isAttachedToWindow || parent != null
            try { close() } catch (cleanup: Throwable) { failure.addSuppressed(cleanup) }
            throw failure
        }
    }

    fun expanded(expanded: Boolean) {
        if (closed || retiringOwner) return
        if (added && !ownerStillValid()) return
        val reopeningDismissed = expanded && inputState == InputState.DISMISSED
        if (expanded && !acceptsInput) {
            // Explicit readmission is a new input lifetime, even while the old exit is painted.
            val releaseWasRequested = inputState == InputState.ACTION_ACCEPTED
            val generation = ++inputGeneration
            inputState = InputState.ADMITTED
            terminalDelivered = false
            popupFocusGeneration = if (!releaseWasRequested && hasWindowFocus()) generation else null
            if (Build.VERSION.SDK_INT >= 33) MenuBackApi33.unregister(this, back)
            back = null
            if (releaseWasRequested) {
                params.flags = admittedFlags
                importantForAccessibility = admittedAccessibility
                if (added) manager.updateViewLayout(this, params)
            }
            if (closed || inputGeneration != generation) return
            if (isAttachedToWindow) registerBack()
        }
        val dismissing = !expanded && acceptsInput
        if (dismissing) {
            inputState = InputState.DISMISSED
            inputGeneration++
        }
        val generation = inputGeneration
        animationLayer.retargetMotion(expanded)
        // Ordinary dismissal keeps the window flags and exit paint while retiring held input.
        if (dismissing) cancelHeldInput(generation)
        if (closed || inputGeneration != generation) return
        if (!animationLayer.motionShouldExist) {
            deliverTerminal()
        } else {
            if (dismissing || reopeningDismissed) notifyRowAdmissionChanged()
            scheduleMotion()
        }
    }

    /**
     * Accept once, requesting window focus release before the caller runs its action. Android
     * delivers the focus callback asynchronously; callers still observe actual focus readiness.
     * The exit keeps only
     * paint; rows remain alive until dispatch unwinds. True survives a synchronous terminal close.
     * No work is deferred until after the caller, which may close or explicitly reopen this menu.
     */
    fun acceptAction(): Boolean {
        if (!ownerStillValid() || !acceptsInput) return false
        inputState = InputState.ACTION_ACCEPTED
        val generation = ++inputGeneration
        admittedFlags = params.flags
        admittedAccessibility = importantForAccessibility
        fun stillRetiring() = !closed && inputGeneration == generation
        try {
            cancelHeldInput(generation)
            // A real held-input cancellation can synchronously hide/detach this exact owner.
            // That is not the intended later terminal close of an accepted popup.
            if (retiringOwner || !anchorAdmitted()) {
                if (!closed) retireOwner()
                return false
            }
            if (stillRetiring()) {
                importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
                if (Build.VERSION.SDK_INT >= 33) MenuBackApi33.unregister(this, back)
                back = null
                params.flags = admittedFlags or WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                    WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
                if (added) manager.updateViewLayout(this, params)
            }
            if (stillRetiring()) expanded(false)
        } catch (failure: Throwable) {
            // Do not leave an accepted window owning focus after a failed retirement. A new
            // lifetime admitted by a reentrant callback belongs to its new owner instead.
            if (stillRetiring()) {
                try { deliverTerminal() } catch (cleanup: Throwable) { if (cleanup !== failure) failure.addSuppressed(cleanup) }
                if (stillRetiring()) {
                    try { close() } catch (cleanup: Throwable) { if (cleanup !== failure) failure.addSuppressed(cleanup) }
                }
            }
            throw failure
        }
        return !retiringOwner
    }

    @Suppress("DEPRECATION")
    private fun notifyRowAdmissionChanged() {
        if (!isAttachedToWindow || context.getSystemService(AccessibilityManager::class.java)?.isEnabled != true) return
        menu.column.sendAccessibilityEventUnchecked(
            AccessibilityEvent.obtain(AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED).apply {
                contentChangeTypes = AccessibilityEvent.CONTENT_CHANGE_TYPE_SUBTREE
            },
        )
    }

    private fun cancelHeldInput(generation: Long) {
        // Root key tracking is separate from row input and must also retire before reopen.
        keyDispatcherState?.reset(this)
        cancelPointerInput()
        for (row in menu.column.rows) if (!closed && inputGeneration == generation) row.input.cancel()
    }

    private fun registerBack() {
        if (Build.VERSION.SDK_INT < 33 || !acceptsInput || back != null) return
        val generation = inputGeneration
        fun current() = acceptsInput && inputGeneration == generation && back != null
        val dismiss = { if (current()) onDismissRequest() }
        back = if (Build.VERSION.SDK_INT >= 34) {
            val motion = object : NativeBackPreview.Motion {
                override fun begin() = cancelHeldInput(generation)
                override fun seek(progress: Float) = animationLayer.seekBack(progress)
                override fun finish(committed: Boolean) {
                    animationLayer.finishBack()
                    scheduleMotion()
                }
            }
            MenuBackApi34.register(this, NativeBackPreview({ animationLayer.takeIf { current() } }, motion) { dismiss() })
        } else MenuBackApi33.register(this, dismiss)
    }

    /** No display-frame subscription while the popup is settled. Real owner pre-draw,
     * scroll and layout events above reposition it; only the transition needs a clock. */
    private fun scheduleMotion() {
        if (closed || !isAttachedToWindow || !animationLayer.motionRunning || frameJob?.isActive == true) return
        lateinit var job: Job
        job = scope.launch(start = CoroutineStart.LAZY) {
            try {
                while (isActive && !closed && animationLayer.motionRunning) {
                    frames.withFrameNanos { time ->
                        if (!closed) {
                            updatePosition()
                            if (!closed) {
                                animationLayer.advanceMotion(time, visible = positioned && anchor.isAttachedToWindow)
                                if (!animationLayer.motionShouldExist) deliverTerminal()
                            }
                        }
                    }
                }
            } finally { if (frameJob === job) frameJob = null }
        }
        frameJob = job
        job.start()
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        anchorObserver = anchor.viewTreeObserver.also {
            it.addOnGlobalLayoutListener(anchorLayout)
            it.addOnScrollChangedListener(anchorScroll)
            it.addOnPreDrawListener(anchorPreDraw)
        }
        anchor.addOnAttachStateChangeListener(anchorAttachment)
        anchorLifecycle = anchor.findViewTreeLifecycleOwner()?.lifecycle
        anchorLifecycle?.addObserver(anchorEvents)
        if (closed) return
        registerBack()
        scheduleMotion()
    }

    override fun onWindowFocusChanged(hasWindowFocus: Boolean) {
        super.onWindowFocusChanged(hasWindowFocus)
        if (closed || retiringOwner || !added) return
        if (hasWindowFocus && inputState == InputState.ADMITTED) popupFocusGeneration = inputGeneration
        else if (!hasWindowFocus && inputState == InputState.ADMITTED && popupFocusGeneration == inputGeneration)
            retireOwner()
    }

    override fun onDetachedFromWindow() {
        frameJob?.cancel()
        frameJob = null
        removeAnchorObservers()
        popupFocusGeneration = null
        if (Build.VERSION.SDK_INT >= 33) MenuBackApi33.unregister(this,back)
        back = null
        super.onDetachedFromWindow()
        if (added && !closed) {
            // System removal is a retirement too, not a window we may later re-add.
            added = false
            retireOwner()
        }
    }

    override fun onMeasure(widthMeasureSpec: Int,heightMeasureSpec: Int) {
        anchor.getWindowVisibleDisplayFrame(visibleFrame)
        animationLayer.measure(atMost(visibleFrame.width()),atMost(visibleFrame.height()))
        setMeasuredDimension(animationLayer.measuredWidth,animationLayer.measuredHeight)
        menuMeasured = true
        // Compose's onSizeChanged publishes placement during measure, before ViewRoot's initial
        // relayout and renderer light-center setup. Waiting for onLayout leaves the first setup
        // at the default window origin even though the popup is drawn at its final placement.
        updatePosition()
    }

    override fun onLayout(changed: Boolean,l: Int,t: Int,r: Int,b: Int) {
        animationLayer.layout(0,0,animationLayer.measuredWidth,animationLayer.measuredHeight)
        params.width = menu.measuredWidth
        params.height = menu.measuredHeight
        if (added && !closed) {
            updatePosition(force=true)
        }
        invalidateOutline()
    }

    private fun updatePosition(force: Boolean = false, checkFrame: Boolean = false) {
        if (!added || closed || !ownerStillValid() || !menuMeasured) return
        val menuWidth = menu.measuredWidth
        val menuHeight = menu.measuredHeight
        val pointOrigin = origin
        if (pointOrigin == null) anchor.getLocationInWindow(location)
        else {
            val mapper = checkNotNull(originMapper)
            mapper.map(anchor, pointOrigin)
            location[0] = mapper.x
            location[1] = mapper.y
        }
        val anchorWidth = if (pointOrigin == null) anchor.width else 0
        val anchorHeight = if (pointOrigin == null) anchor.height else 0
        val rtl = anchor.layoutDirection == LAYOUT_DIRECTION_RTL
        val previous = previousAnchor
        val sameAnchor = previous != null && previous.left == location[0] && previous.top == location[1] &&
            previous.width == anchorWidth && previous.height == anchorHeight
        if (!force && !checkFrame && sameAnchor && rtl == previousRtl &&
            menuWidth == previousMenuWidth && menuHeight == previousMenuHeight) return
        val bounds = if (sameAnchor) requireNotNull(previous) else
            NativeMenuBounds(location[0],location[1],location[0]+anchorWidth,location[1]+anchorHeight)
        anchor.getWindowVisibleDisplayFrame(visibleFrame)
        val windowWidth = visibleFrame.width()
        val windowHeight = visibleFrame.height()
        if (!force && bounds == previousAnchor && menuWidth == previousMenuWidth &&
            menuHeight == previousMenuHeight && windowWidth == previousWindowWidth &&
            windowHeight == previousWindowHeight && rtl == previousRtl) return
        if (windowWidth != previousWindowWidth || windowHeight != previousWindowHeight) requestLayout()
        previousAnchor = bounds
        previousMenuWidth = menuWidth
        previousMenuHeight = menuHeight
        previousWindowWidth = windowWidth
        previousWindowHeight = windowHeight
        previousRtl = rtl
        if (layoutDirection != anchor.layoutDirection) super.setLayoutDirection(anchor.layoutDirection)
        val placement = nativeMenuPosition(bounds,windowWidth,windowHeight,menuWidth,menuHeight,
            rtl,(48f*density.density).roundToInt())
        params.x = placement.x
        params.y = placement.y
        animationLayer.pivotX = placement.pivotX * menuWidth
        animationLayer.pivotY = placement.pivotY * menuHeight
        if (Build.VERSION.SDK_INT in 29..33)
            systemGestureExclusionRects = listOf(Rect(0,0,windowWidth,windowHeight))
        manager.updateViewLayout(this,params)
        positioned = true
        if (!animationLayer.motionRunning) animationLayer.advanceMotion(0L, visible = true)
    }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        if (!ownerStillValid() || !acceptsInput) return true
        if (event.keyCode == KeyEvent.KEYCODE_BACK || event.keyCode == KeyEvent.KEYCODE_ESCAPE) {
            val state = keyDispatcherState ?: return super.dispatchKeyEvent(event)
            if (event.action == KeyEvent.ACTION_DOWN && event.repeatCount == 0) {
                state.startTracking(event,this)
                return true
            } else if (event.action == KeyEvent.ACTION_UP && state.isTracking(event) && !event.isCanceled) {
                onDismissRequest()
                return true
            }
        }
        return super.dispatchKeyEvent(event)
    }

    override fun dispatchTouchEvent(event: MotionEvent): Boolean {
        if (!ownerStillValid() || !acceptsInput) return true
        if ((event.action == MotionEvent.ACTION_DOWN &&
                (event.x < 0 || event.x >= width || event.y < 0 || event.y >= height)) ||
            event.action == MotionEvent.ACTION_OUTSIDE) {
            onDismissRequest()
            return true
        }
        return super.dispatchTouchEvent(event)
    }

    override fun dispatchGenericMotionEvent(event: MotionEvent): Boolean =
        if (!ownerStillValid() || !acceptsInput) true else super.dispatchGenericMotionEvent(event)

    // Source Popup ignores ViewRootImpl's locale override and retains its parent's direction.
    override fun setLayoutDirection(layoutDirection: Int) = Unit

    override fun close() {
        if (closed) return
        closed = true
        render = {}
        frameJob?.cancel()
        frameJob = null
        var failure: Throwable? = null
        fun cleanup(block: () -> Unit) {
            try { block() } catch (problem: Throwable) {
                if (failure == null) failure = problem else failure!!.addSuppressed(problem)
            }
        }
        cleanup { removeAnchorObservers() }
        cleanup { input.close() }
        setViewTreeLifecycleOwner(null)
        if (added) {
            added = false
            cleanup { manager.removeViewImmediate(this) }
        }
        cleanup { menu.close() }
        failure?.let { throw it }
    }
}

@RequiresApi(33)
private object MenuBackApi33 {
    fun register(view: View,dismiss: () -> Unit): Any {
        return registerCallback(view, OnBackInvokedCallback { dismiss() })
    }

    fun registerCallback(view: View, callback: OnBackInvokedCallback): Any {
        view.findOnBackInvokedDispatcher()?.registerOnBackInvokedCallback(
            OnBackInvokedDispatcher.PRIORITY_OVERLAY, callback,
        )
        return callback
    }

    fun unregister(view: View, callback: Any?) {
        if (callback is OnBackInvokedCallback) {
            if (Build.VERSION.SDK_INT >= 34) MenuBackApi34.retire(callback)
            view.findOnBackInvokedDispatcher()?.unregisterOnBackInvokedCallback(callback)
        }
    }
}

@RequiresApi(34)
private object MenuBackApi34 {
    private class Callback(val preview: NativeBackPreview) : android.window.OnBackAnimationCallback {
        override fun onBackStarted(event: android.window.BackEvent) = preview.handleOnBackStarted(event.compat())
        override fun onBackProgressed(event: android.window.BackEvent) = preview.handleOnBackProgressed(event.compat())
        override fun onBackCancelled() = preview.handleOnBackCancelled()
        override fun onBackInvoked() = preview.handleOnBackPressed()
        private fun android.window.BackEvent.compat() = BackEventCompat(touchX, touchY, progress, swipeEdge)
    }

    fun register(view: View, preview: NativeBackPreview) = MenuBackApi33.registerCallback(view, Callback(preview))

    fun retire(callback: Any) {
        (callback as? Callback)?.preview?.retirePreview()
    }
}
