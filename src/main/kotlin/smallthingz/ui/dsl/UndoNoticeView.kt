package smallthingz.ui.dsl

import android.content.Context
import android.text.TextUtils
import smallthingz.ui.components.NativeColorScheme
import smallthingz.ui.components.NativeSwipeDismissLayout

/** The owner supplies a unique key and owns the undo deadline. */
class UndoNoticeView(context: Context, colors: NativeColorScheme) : NativeSwipeDismissLayout(context) {
    private val feedback = SettingsSection(context, colors)
    private val row = feedback.row("").apply {
        titleView.maxLines = 2
        titleView.ellipsize = TextUtils.TruncateAt.END
        accessibilityLiveRegion = ACCESSIBILITY_LIVE_REGION_POLITE
    }

    init {
        visibility = GONE
        addView(feedback.view, -1, -2)
    }

    fun show(key: Any, message: String, label: String?, dismiss: () -> Unit, undo: (() -> Unit)?) {
        bindDismissal(key) {
            visibility = GONE
            dismiss()
        }
        if (!acceptsNativeInput) return
        if (undo == null) row.bind(message)
        else row.bind(message, value = label) { runNoticeAction(undo) }
        visibility = VISIBLE
    }

    fun clear() {
        bindDismissal(null, null)
        visibility = GONE
        row.bind("")
    }
}
