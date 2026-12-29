package app.smallthingz.bettermail

import android.graphics.Bitmap
import android.graphics.ImageDecoder
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.text.InputFilter
import android.text.InputType
import android.util.Base64
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.graphics.drawable.RoundedBitmapDrawableFactory
import androidx.lifecycle.lifecycleScope
import androidx.core.widget.doAfterTextChanged
import smallthingz.ui.dsl.SettingsSection
import smallthingz.ui.email.defaultAccountAvatar
import smallthingz.ui.icons.MaterialRoundedIcon as Glyph
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import smallthingz.ui.components.NativeText
import smallthingz.ui.components.NativeTextStyle
import java.io.ByteArrayOutputStream

/** Keep only a cropped thumbnail, never a document permission or the source file. */
private fun MainActivity.thumbnail(uri: Uri): String {
    require(uri.scheme == "content")
    val source = ImageDecoder.createSource(contentResolver, uri)
    val image = ImageDecoder.decodeBitmap(source) { decoder, info, _ ->
        val width = info.size.width
        val height = info.size.height
        require(width.toLong() * height in 1..100_000_000L)
        decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
        decoder.setTargetSampleSize((maxOf(width, height) / 384).coerceAtLeast(1))
    }
    val side = minOf(image.width, image.height)
    val square = Bitmap.createBitmap(image, (image.width - side) / 2, (image.height - side) / 2, side, side)
    val data = ByteArrayOutputStream()
    val thumbnail = Bitmap.createScaledBitmap(square, 144, 144, true)
    for (quality in listOf(88, 75, 60)) {
        data.reset()
        check(thumbnail.compress(Bitmap.CompressFormat.JPEG, quality, data))
        if (data.size() <= MAX_AVATAR_BYTES) return Base64.encodeToString(data.toByteArray(), Base64.NO_WRAP)
    }
    error("Thumbnail too large")
}

internal class AccountProfilePicker(private val ui: MainActivity) {
    private var target: ((String) -> Unit)? = null
    private val picker = ui.registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        val save = target
        target = null
        if (uri != null && save != null) ui.lifecycleScope.launch {
            try {
                save(withContext(Dispatchers.IO) { ui.thumbnail(uri) })
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                ui.notice("Could not read this picture")
            }
        }
    }

    fun open(save: (String) -> Unit) {
        target = save
        try {
            picker.launch(arrayOf("image/*"))
        } catch (_: android.content.ActivityNotFoundException) {
            target = null
            ui.notice("No picture picker available")
        }
    }
}

private fun MainActivity.profileFor(label: String): MailAccountPreferences? {
    val host = label.substringAfterLast(" · ", "")
    if (host.isBlank() || host == "Sign in") return null
    return MailAccountPreferences(this, host, label.substringBeforeLast(" · "))
}

internal fun MainActivity.accountAlias(label: String) = profileFor(label)?.label?.takeIf { it.isNotBlank() }

internal fun MainActivity.accountAvatarView(label: String, compact: Boolean): View? {
    val profile = profileFor(label) ?: return null
    return profileAvatar(label.substringBeforeLast(" · "), profile.monogram, profile.photo, compact)
}

private fun MainActivity.profileAvatar(user: String, initials: String?, photo: String?, compact: Boolean) =
    if (photo == null && initials == null) defaultAccountAvatar(this, user, controls.textDensity.density, compact)
    else customAvatar(initials, photo, compact)

private fun MainActivity.customAvatar(initials: String?, photo: String?, compact: Boolean): NativeText {
    val size = dp(if (compact) 24 else 48)
    return NativeText(this, palette.pageControls, NativeTextStyle(if (compact) 11f else 17f, weight = 600)).apply {
        layoutParams = FrameLayout.LayoutParams(size, size)
        importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        gravity = Gravity.CENTER
        background = GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            setColor(palette.primaryContainer)
        }
        setTextColor(palette.onPrimaryContainer)
        text = initials
        if (photo != null) lifecycleScope.launch {
            val bitmap = withContext(Dispatchers.Default) { decodeAccountPhoto(photo) }
            if (bitmap != null) background = RoundedBitmapDrawableFactory.create(resources, bitmap).apply { isCircular = true }
        }
    }
}

internal fun MainActivity.profileSettings() {
    val account = model.settingsAccount()?.takeUnless { it.pending } ?: return settings()
    val prefs = MailAccountPreferences(this, account.host, account.user)
    val body = column()
    var picture = prefs.photo
    var avatarEdited = false
    var labelEdited = false
    val preview = FrameLayout(this)
    body.addView(preview, -1, dp(120))
    val group = SettingsSection(this, palette, controls.uiAppearance.groupSurfaces.settingsGroup)
    body.addView(group.view, -1, -2)
    val label = field("Account label (optional)").apply {
        inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_WORDS
        filters = arrayOf(InputFilter.LengthFilter(60))
        setText(prefs.label.orEmpty())
        doAfterTextChanged { labelEdited = true }
    }
    group.append(label)
    val initials = field("Monogram (1 or 2 initials)").apply {
        inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_CHARACTERS
        filters = arrayOf(InputFilter.LengthFilter(4))
        setText(prefs.monogram.orEmpty())
    }
    fun current() = body.isAttachedToWindow && model.settingsCurrent(account)
    fun monogram() = initials.text.toString().trim().ifEmpty { null }
    fun render() {
        val avatar = profileAvatar(account.user, monogram(), picture, false)
        avatar.textSize = 32f
        preview.removeAllViews()
        preview.addView(avatar, FrameLayout.LayoutParams(dp(96), dp(96), Gravity.CENTER))
        preview.contentDescription = when {
            picture != null -> "Profile photo for ${account.user}"
            else -> "Monogram ${avatar.text} for ${account.user}"
        }
    }
    fun replace(photo: String?) {
        avatarEdited = true
        initials.setText("")
        picture = photo
        render()
    }
    group.row("Choose picture", account.user, icon = getDrawable(R.drawable.ic_image)) {
        if (current()) profilePicker.open { if (current()) replace(it) }
    }
    group.append(initials)
    initials.doAfterTextChanged {
        avatarEdited = true
        picture = null
        render()
    }
    group.row("Use default", icon = glyph(Glyph.RestartAlt)) { if (current()) replace(null) }
    preview.importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_YES
    render()
    showPage("Profile picture", body, "profile", onBack = { serverSettings() }, action = "Save", submit = {
        if (current()) {
            val name = label.text.toString()
            val letters = monogram()
            when {
                !validAccountLabel(name) -> notice("Enter a label without control characters.")
                letters != null && !validInitials(letters) -> notice("Use one or two initials.")
                else -> {
                    if (labelEdited) prefs.label = name.trim()
                    if (avatarEdited) prefs.setProfile(letters, picture)
                    serverSettings()
                }
            }
        } else notice("Account changed. Reopen settings.")
    })
}
