package smallthingz.ui.common

import android.app.Activity
import android.view.View
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowCompat
import androidx.core.view.ViewCompat
import android.widget.FrameLayout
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
    private val resources = ArrayDeque<AutoCloseable>()
    private fun <T : AutoCloseable> own(control: T) = control.also { resources.addFirst(it) }
    private val content get() = activity.findViewById<FrameLayout>(android.R.id.content)

    fun install(root: View) {
        ViewCompat.setOnApplyWindowInsetsListener(root) { view, insets ->
            val edges = insets.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout() or WindowInsetsCompat.Type.ime())
            view.setPadding(edges.left, edges.top, edges.right, edges.bottom)
            insets
        }
        activity.setNativeContentView(root, colors, appearance)
        val light = !mode.isDark(activity.resources.configuration)
        WindowCompat.getInsetsController(activity.window, root).apply {
            isAppearanceLightStatusBars = light
            isAppearanceLightNavigationBars = light
        }
        root.requestApplyInsets()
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

    fun field(hint: String) = NativeTextField(activity, colors.pageControls).apply {
        setSingleLine(true)
        setHint(hint)
        contentDescription = hint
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

    fun toggle(label: String, checked: Boolean, change: (Boolean) -> Unit): View {
        val initial = ToggleState(label, checked, true)
        lateinit var control: ToggleRow
        control = own(ToggleRow(activity, initial, theme, { content }) { value ->
            change(value)
            control.bind(initial.copy(checked = value), theme)
        })
        return control.view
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
        while (resources.isNotEmpty()) resources.removeFirst().close()
    }
}
