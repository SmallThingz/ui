package app.smallthingz.bettermail

import android.graphics.Bitmap
import android.graphics.BitmapFactory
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
    check(Bitmap.createScaledBitmap(square, 144, 144, true).compress(Bitmap.CompressFormat.JPEG, 88, data))
    return Base64.encodeToString(data.toByteArray(), Base64.NO_WRAP)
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

internal fun MainActivity.accountAvatarView(label: String, compact: Boolean): View? {
    val host = label.substringAfterLast(" · ", "")
    if (host.isBlank() || host == "Sign in") return null
    val profile = MailAccountPreferences(this, host, label.substringBeforeLast(" · "))
    val photo = profile.photo
    val initials = profile.monogram
    if (photo == null && initials == null) return null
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
            val bitmap = withContext(Dispatchers.Default) {
                val bytes = Base64.decode(photo, Base64.NO_WRAP)
                BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
            }
            if (bitmap != null) background = RoundedBitmapDrawableFactory.create(resources, bitmap).apply { isCircular = true }
        }
    }
}

internal fun MainActivity.editProfile(profile: MailAccountPreferences, valid: () -> Boolean) {
    fun save(initials: String? = null, picture: String? = null) {
        if (!valid()) return
        profile.setProfile(initials, picture)
        serverSettings()
    }
    choose("Profile picture", listOf("Choose picture", "Set monogram", "Use default")) { choice ->
        if (!valid()) return@choose
        when (choice) {
            0 -> profilePicker.open { save(picture = it) }
            1 -> {
                val initials = field("One or two initials").apply {
                    inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_CHARACTERS
                    filters = arrayOf(InputFilter.LengthFilter(2))
                    setText(profile.monogram.orEmpty())
                }
                MailSheet(this).setTitle("Monogram").setView(initials)
                    .setNegativeButton("Cancel", null)
                    .setPositiveButton("Save") { _, _ -> save(initials.text.toString().trim().ifEmpty { null }) }
                    .show()
            }
            2 -> save()
        }
    }
}
