package smallthingz.ui.common

import android.app.Activity
import android.text.InputType
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.LayerDrawable
import android.view.Gravity
import android.view.View
import androidx.core.widget.doAfterTextChanged
import androidx.core.view.WindowCompat
import android.widget.FrameLayout
import android.widget.ImageView
import android.view.Choreographer
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.plus
import smallthingz.ui.platform.AndroidUiFrameClock
import smallthingz.ui.scroll.NativeVerticalScrollState
import smallthingz.ui.components.*
import smallthingz.ui.icons.MaterialRoundedIcon
import smallthingz.ui.icons.MaterialRoundedIconDrawable
import smallthingz.ui.text.NativeTypographyRole
import smallthingz.ui.text.style.TextOverflow
import smallthingz.ui.text.view.ParagraphView

/** One owner per native screen. Close before replacing the screen or destroying the Activity. */
class ScreenControls(private val activity: Activity, private val mode: NativeThemeMode,
                     val theme: ControlTheme = ControlTheme.resolve(activity, mode)) : AutoCloseable {
    val colors = theme.palette
    val appearance = theme.uiAppearance
    private val density = theme.textDensity.density
    private val animationScale = object : smallthingz.ui.MotionDurationScale {
        override val scaleFactor get() = smallthingz.ui.interaction.view.readCachedAnimatorDurationScale(activity)
    }
    private val resources = ArrayDeque<AutoCloseable>()
    private fun <T : AutoCloseable> own(control: T) = control.also { resources.addFirst(it) }
    private val content get() = activity.findViewById<FrameLayout>(android.R.id.content)

    private var rootInsets: NativeContentInsetsPadding? = null
    private var insetRoot: View? = null

    fun install(root: View) {
        val retained = insetRoot === root && root.parent === content
        if (insetRoot !== root) {
            rootInsets?.close()
            rootInsets = NativeContentInsetsPadding(root)
            insetRoot = root
        }
        if (!retained) activity.setNativeContentView(root, colors, appearance)
        val light = !mode.isDark(activity.resources.configuration)
        WindowCompat.getInsetsController(activity.window, root).apply {
            isAppearanceLightStatusBars = light
            isAppearanceLightNavigationBars = light
        }
    }

    fun text(label: String, role: NativeTypographyRole = NativeTypographyRole.BODY_LARGE,
             singleLine: Boolean = true, muted: Boolean = false) =
        ParagraphView(activity, appearance.typography[role], theme.textDensity, theme.sharedFontResolver,
            if (muted) colors.muted else colors.ink).apply {
            if (singleLine) setTextLayout(false, 1, TextOverflow.Ellipsis)
            setText(label)
        }

    fun group(vararg children: View) = appearance.groupSurfaces.settingsGroup.let { recipe ->
        recipe.create(activity).apply {
            recipe.bindImmediately(this, colors)
            children.forEach { addRow(it) }
        }
    }

    fun row(title: String, detail: String? = null, accessory: View? = null, click: (() -> Unit)? = null) =
        NativeSettingsRow(activity, colors.settingsControls).apply {
            bind(title, detail, onClick = click)
            titleView.maxLines = 1
            detailView.maxLines = 1
            if (accessory != null) setAccessory(accessory)
        }

    fun field(hint: String, suggestions: Boolean = true) = NativeTextField(activity, colors.pageControls).apply {
        setSingleLine(true)
        if (!suggestions) inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
        setHint(hint)
        contentDescription = hint
    }

    fun searchField(label: String, value: String, suggestions: Boolean = true) = field(label, suggestions).apply {
        applyPalette(colors.pageControls.copy(raised = colors.surfaceContainerHighest))
        applyStyle(NativeTextFieldStyle(radiusDp = 24f, verticalPaddingDp = 8f, outlined = false,
            filled = true, endPaddingDp = 48f))
        gravity = Gravity.CENTER_VERTICAL or Gravity.START
        imeOptions = android.view.inputmethod.EditorInfo.IME_ACTION_SEARCH
        setText(value)
        setSelection(value.length)
    }

    fun clearableSearch(input: NativeTextField, clearFirst: Boolean = true, close: () -> Unit) = FrameLayout(activity).apply {
        addView(input, FrameLayout.LayoutParams(-1, -2, Gravity.CENTER_VERTICAL))
        val clear = action(MaterialRoundedIcon.Close, "Clear search") {
            if (!clearFirst || input.length() == 0) close() else input.setText("")
        }
        fun label() = clear.setDescription(if (!clearFirst || input.length() == 0) "Close search" else "Clear search")
        label()
        if (clearFirst) input.doAfterTextChanged { label() }
        addView(clear, FrameLayout.LayoutParams((48 * density).toInt(), -1, Gravity.END))
    }

    fun button(label: String, filled: Boolean = false, enabled: Boolean = true, click: () -> Unit): NativeMaterialButtonView {
        val recipe = if (filled) appearance.buttons.filled else appearance.buttons.text
        return own(NativeMaterialButtonView(activity, recipe, theme.textDensity, theme.sharedFontResolver, onClick = click))
            .apply { bind(label, enabled, colors.buttonPalette) }
    }

    fun action(icon: MaterialRoundedIcon, label: String, enabled: Boolean = true, click: () -> Unit) =
        NativeThemedToolbarAction(activity, density, colors, { content }, label, sharedSurface = true,
            style = appearance.toolbars).apply {
            setGlyph(MaterialRoundedIconDrawable(icon, density, colors.ink), colors.ink)
            bindToolbarAction(density, colors, enabled, NativeToolbarActionTone.NEUTRAL, click)
        }

    fun primaryNavigationAction(icon: MaterialRoundedIcon, label: String, click: () -> Unit) =
        NativeThemedToolbarAction(activity, density, colors, { content }, label, sharedSurface = true,
            foreground = { _, _ -> colors.onPrimary }, style = appearance.toolbars).apply {
            bindStyle(appearance.toolbars.action.copy(glyphDp = 30f))
            setGlyph(MaterialRoundedIconDrawable(icon, density, colors.onPrimary), colors.onPrimary)
            bindToolbarAction(density, colors, true, NativeToolbarActionTone.NEUTRAL, click)
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(this@ScreenControls.colors.primary)
            }
            elevation = 3f * density
        }

    fun navigationItem(icon: MaterialRoundedIcon, label: String, selected: Boolean, click: () -> Unit) =
        action(icon, label, click = click).apply {
            isSelected = selected
            val tone = if (selected) NativeToolbarActionTone.SELECTED else NativeToolbarActionTone.MUTED
            bindToolbarAction(density, colors, true, tone, click)
            if (selected) {
                val indicator = GradientDrawable().apply {
                    setColor(this@ScreenControls.colors.primaryContainer)
                    cornerRadius = 16f * density
                }
                background = LayerDrawable(arrayOf(indicator)).apply {
                    setLayerSize(0, (56 * density).toInt(), (32 * density).toInt())
                    setLayerGravity(0, Gravity.CENTER)
                }
            }
        }

    fun toggle(label: String, checked: Boolean, change: (Boolean) -> Unit): View {
        val initial = ToggleState(label, checked, true)
        lateinit var control: ToggleRow
        control = own(ToggleRow(activity, initial, theme, { content }) { value ->
            change(value)
            control.bind(initial.copy(checked = value), theme)
        })
        return control.view
    }

    fun expansion(scope: CoroutineScope, visible: Boolean, alignBottom: Boolean = false, content: () -> View) =
        own(NativeExpansionView(activity, visible, scope + AndroidUiFrameClock(Choreographer.getInstance()) + animationScale, alignBottom) {
            object : NativeExpansionContent {
                override val view = content()
                override fun close() = Unit
            }
        })

    /** Opt-in retained, lazily materialized geometry; existing expansion remains unchanged. */
    fun retainedExpansion(visible: Boolean, releaseWhenCollapsed: Boolean = true,
                          content: () -> View) =
        own(NativeLazyRetainedExpansion(activity, visible, releaseWhenCollapsed, content = content))

    fun spinner(scope: CoroutineScope) = NativeCircularProgress(activity, colors.primary,
        AndroidUiFrameClock(Choreographer.getInstance()), scope,
        { smallthingz.ui.interaction.view.readCachedAnimatorDurationScale(activity) })

    fun expandableToggle(scope: CoroutineScope, label: String, checked: Boolean, change: (Boolean) -> Unit,
                         content: () -> View): View {
        val reveal = expansion(scope, checked, true, content)
        val switchRow = toggle(label, checked) { value -> change(value); reveal.visible(value) }
        return object : NativeExpandableSettingsSectionLayout(activity) {
            init { installExpansion(switchRow, reveal) }
        }
    }

    private var popup: NativePopupMenu<MaterialRoundedIcon>? = null

    fun menu(anchor: View, scope: CoroutineScope, vararg actions: NativeMenuAction<MaterialRoundedIcon>) {
        popup?.close()
        val icons = object : NativeMenuIcons<MaterialRoundedIcon> {
            override val check = MaterialRoundedIcon.Check
            override fun create(context: android.content.Context, icon: MaterialRoundedIcon, color: Int): View =
                ImageView(context).also { bind(it, icon, color) }
            override fun bind(view: View, icon: MaterialRoundedIcon, color: Int) {
                (view as ImageView).setImageDrawable(MaterialRoundedIconDrawable(icon, density, color))
            }
        }
        lateinit var menu: NativePopupMenu<MaterialRoundedIcon>
        val frames = AndroidUiFrameClock(Choreographer.getInstance())
        menu = NativePopupMenu(anchor, theme.textDensity, appearance.typography, theme.sharedFontResolver,
            colors, NativeVerticalScrollState(), frames, scope + frames + animationScale, icons,
            recipe = appearance.modals.anchoredPanel,
            onDismissRequest = { menu.expanded(false) },
            onTerminal = { if (popup === menu) popup = null; menu.close() })
        popup = menu
        menu.bindActions(actions.map { item -> item.copy(onClick = {
            if (item.enabled && menu.acceptAction()) item.onClick()
        }) })
        menu.show()
    }

    fun <T : Any> segments(options: List<SegmentOption<T>>, selected: T, change: (T) -> Unit): View {
        lateinit var control: SegmentedSelector<T>
        control = own(SegmentedSelector(activity, theme, options, selected) { next ->
            control.bindSelection(next, theme)
            change(next)
            true
        })
        return control.view
    }

    /** Read the accepted value synchronously. Rebuild on the next frame if the palette changes. */
    fun themeSelector(current: () -> NativeThemeMode, change: (NativeThemeMode) -> Unit): View {
        val menus = own(DropdownGroup(theme, { content }, { content.isAttachedToWindow },
            DropdownSelectionPolicy.EXPLICIT, DropdownDismissPolicy.CANCEL))
        return own(NativeAdaptiveThemeSelector(activity, menus, { colors }, current,
            appearance.copy(settingsSelectors = appearance.settingsSelectors.copy(compactTheme = true))) { value ->
            change(value)
            current() == value
        })
    }

    override fun close() {
        rootInsets?.close()
        rootInsets = null
        insetRoot = null
        popup?.close()
        popup = null
        while (resources.isNotEmpty()) resources.removeFirst().close()
    }
}
