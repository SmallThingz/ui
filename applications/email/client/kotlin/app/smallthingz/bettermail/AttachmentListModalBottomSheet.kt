package app.smallthingz.bettermail

import android.content.Intent
import android.net.Uri
import android.provider.DocumentsContract
import android.text.format.Formatter
import android.webkit.MimeTypeMap
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.FileProvider
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject
import smallthingz.ui.components.*
import smallthingz.ui.email.handOffTemporaryMailAttachment
import smallthingz.ui.email.writeNewMailAttachmentDocument
import smallthingz.ui.icons.MaterialRoundedIcon as Glyph

internal class ReaderDocuments(private val ui: MainActivity) {
    private val model get() = ui.model
    private val file = ui.registerForActivityResult(ActivityResultContracts.CreateDocument("application/octet-stream")) {
        write(it, false)
    }
    private val folder = ui.registerForActivityResult(ActivityResultContracts.OpenDocumentTree()) { write(it, true) }

    fun save(part: JSONObject) {
        model.downloads = listOf(part)
        file.launch(part.getString("name"))
    }

    private fun JSONObject.mime() = MimeTypeMap.getSingleton()
        .getMimeTypeFromExtension(getString("name").substringAfterLast('.', "").lowercase()) ?: "application/octet-stream"

    private fun write(uri: Uri?, directory: Boolean) {
        val parts = model.downloads
        model.downloads = emptyList()
        if (uri == null || parts.isEmpty()) return
        ui.lifecycleScope.launch {
            var count = 0
            withContext(Dispatchers.IO) {
                val resolver = ui.contentResolver
                for (part in parts) runCatching {
                    if (!directory) {
                        // The user-selected destination may already exist; never claim deletion ownership.
                        val bytes = model.attachment(part)
                        kotlinx.coroutines.currentCoroutineContext().ensureActive()
                        requireNotNull(resolver.openOutputStream(uri, "wt")).use { it.write(bytes) }
                    } else {
                        val parent = DocumentsContract.buildDocumentUriUsingTree(uri, DocumentsContract.getTreeDocumentId(uri))
                        writeNewMailAttachmentDocument(
                            fetch = { model.attachment(part) },
                            create = { requireNotNull(DocumentsContract.createDocument(resolver, parent, part.mime(), part.getString("name"))) },
                            open = { requireNotNull(resolver.openOutputStream(it, "wt")) },
                            remove = { DocumentsContract.deleteDocument(resolver, it) },
                        )
                    }
                    count++
                }.onFailure { if (it is kotlinx.coroutines.CancellationException) throw it }
            }
            ui.notice(when {
                count == 0 -> "Could not save file"
                parts.size == 1 -> "File saved"
                else -> "Saved $count of ${parts.size} files"
            })
        }
    }

    private fun open(part: JSONObject) {
        ui.lifecycleScope.launch {
            runCatching {
                handOffTemporaryMailAttachment(ui.cacheDir.resolve("view-attachments"), part.getString("name"),
                    fetch = { model.attachment(part) },
                    prepare = { target -> FileProvider.getUriForFile(ui, ui.packageName + ".attachments", target) },
                    handOff = { uri ->
                        ui.startActivity(Intent(Intent.ACTION_VIEW).setDataAndType(uri, part.mime())
                            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION))
                    })
            }.onFailure { if (it !is kotlinx.coroutines.CancellationException) ui.notice("Cannot open attachment") }
        }
    }

    // Adapted from the original reader's AttachmentListModalBottomSheet.
    fun show(page: JSONObject) {
        val parts = page.getJSONArray("files").objects()
        val theme = ui.controls
        val appearance = theme.uiAppearance
        val recipe = appearance.groupSurfaces.settingsGroup
        val body = recipe.create(ui).apply { recipe.bind(this, ui.palette) }
        val buttons = mutableListOf<NativeMaterialButtonView>()
        val rows = mutableListOf<NativeSettingsRow>()
        var observation: Job? = null
        val sheet = MailSheet(ui).setTitle("Attachments").setView(body)
            .setOnDismissListener {
                observation?.cancel()
                buttons.forEach { it.close() }
            }
        val density = theme.textDensity
        val fonts = theme.sharedFontResolver
        fun act(action: () -> Unit) {
            if (model.page.value !== page) {
                sheet.dismiss()
                ui.notice("Message changed. Reopen attachments.")
            } else if (model.busy.value) {
                ui.notice("Mail operation in progress. Try again when it finishes.")
            } else {
                sheet.dismiss()
                action()
            }
        }
        fun bindEnabled(enabled: Boolean) {
            rows.forEach { it.isEnabled = enabled }
            buttons.forEach { it.bind("", enabled, ui.palette.buttonPalette) }
            sheet.setPositiveEnabled(enabled)
        }
        for (part in parts) {
            val name = part.getString("name")
            val row = NativeSettingsRow(ui, ui.palette.settingsControls, NativeSettingsRowStyle(containerFill = true))
            row.bind(name, Formatter.formatFileSize(ui, part.getLong("size")), ui.getDrawable(R.drawable.ic_attachment)) {
                act { open(part) }
            }
            val button = NativeMaterialButtonView(ui, appearance.buttons.raisedIcon, density, fonts) { act { save(part) } }
            button.contentDescription = "Save $name"
            button.setLeadingIcon(ui.glyph(Glyph.Save))
            button.bind("", true, ui.palette.buttonPalette)
            buttons += button
            rows += row
            row.setAccessory(NativeButtonTouchTarget(button))
            body.addRow(row, NativeGroupLayout.LayoutParams(-1, -2))
        }
        if (parts.size > 1) sheet.setPositiveButton("Save all") { _, _ ->
            act {
                model.downloads = parts
                folder.launch(null)
            }
        }
        if (model.page.value !== page) return
        bindEnabled(!model.busy.value)
        sheet.show()
        observation = ui.lifecycleScope.launch {
            combine(model.page, model.busy) { selected, busy -> (selected === page) to busy }
                .collect { (current, busy) ->
                    if (!current) {
                        sheet.dismiss()
                        ui.notice("Message changed. Reopen attachments.")
                    } else bindEnabled(!busy)
                }
        }
    }
}
