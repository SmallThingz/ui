package app.smallthingz.bettermail

import android.content.Intent
import android.net.Uri
import android.provider.DocumentsContract
import android.text.format.Formatter
import android.webkit.MimeTypeMap
import androidx.core.content.FileProvider
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.Dispatchers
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
    private data class Opening(val view: Any, val owner: ReaderDocumentOwner,
        val part: MailAttachmentPart, val job: Job)
    private var opening: Opening? = null

    fun retireOpening(view: Any? = null) {
        val previous = opening?.takeIf { view == null || it.view === view } ?: return
        opening = null
        previous.job.cancel()
    }

    fun save(page: JSONObject, part: JSONObject) {
        ui.pickReaderDocument(page, listOf(part), false)
    }

    private fun MailAttachmentPart.mime() = MimeTypeMap.getSingleton()
        .getMimeTypeFromExtension(name.substringAfterLast('.', "").lowercase()) ?: "application/octet-stream"

    fun write(request: MailDocumentRequest.Save, uri: Uri) {
        val parts = request.parts
        ui.lifecycleScope.launch {
            val outcome = withContext(Dispatchers.IO) {
                saveMailDocuments(parts, cancelledCleanup = { report ->
                    model.events.trySend(JSONObject().put("documentError", report))
                }) { part ->
                    val resolver = ui.contentResolver
                    val stage = if (!request.directory) "Write selected file" else "Write new document"
                    mailDocumentStage(stage) {
                        if (!request.directory) {
                            // A user-selected destination may already exist. Never claim deletion ownership.
                            val bytes = mailDocumentStage("Read attachment") { model.attachment(part.metadata()) }
                            kotlinx.coroutines.currentCoroutineContext().ensureActive()
                            val stream = mailDocumentStage("Open destination") {
                                checkNotNull(resolver.openOutputStream(uri, "wt")) { "Provider returned no output stream." }
                            }
                            mailDocumentOutput(stream).use { it.write(bytes) }
                        } else {
                            val parent = mailDocumentStage("Open destination folder") {
                                DocumentsContract.buildDocumentUriUsingTree(uri, DocumentsContract.getTreeDocumentId(uri))
                            }
                            writeNewMailAttachmentDocument(
                                fetch = { mailDocumentStage("Read attachment") { model.attachment(part.metadata()) } },
                                create = { mailDocumentStage("Create destination") {
                                    checkNotNull(DocumentsContract.createDocument(resolver, parent, part.mime(), part.name)) {
                                        "Provider returned no new document."
                                    }
                                } },
                                open = { mailDocumentStage("Open destination") {
                                    mailDocumentOutput(checkNotNull(resolver.openOutputStream(it, "wt")) {
                                        "Provider returned no output stream."
                                    })
                                } },
                                remove = { removePartialMailDocument { DocumentsContract.deleteDocument(resolver, it) } },
                            )
                        }
                    }
                }
            }
            ui.notice(outcome.message())
        }
    }

    private fun open(view: Any, page: JSONObject, part: JSONObject) {
        val owner = model.captureReaderDocument(page) ?: return
        val selected = try { MailAttachmentPart.capture(part) }
        catch (_: org.json.JSONException) {
            if (model.ownsReaderDocument(owner) && !ui.isFinishing && !ui.isDestroyed &&
                ui.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED) && ui.hasWindowFocus())
                ui.notice("Cannot open attachment: Invalid attachment metadata.")
            return
        }
        val selection = listOf(selected)
        if (!owner.ownsParts(selection, false)) return
        val previous = opening
        if (previous != null && previous.view === view && previous.owner == owner && previous.part == selected &&
            previous.job.isActive) return // repeated tap: never duplicate the same live handoff
        opening = null
        previous?.job?.cancel()
        val task = ui.lifecycleScope.launch(start = CoroutineStart.LAZY) {
            val job = coroutineContext[Job]!!
            // All checks execute on the owning main context. A native call or
            // temporary file preparation may outlive this exact reader.
            fun current() = opening?.job === job && model.ownsReaderDocument(owner) &&
                owner.ownsParts(selection, false) && !ui.isFinishing && !ui.isDestroyed &&
                ui.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED) && ui.hasWindowFocus()
            try {
                handOffTemporaryMailAttachment(ui.cacheDir.resolve("view-attachments"), selected.name,
                    fetch = { model.attachment(selected.metadata()) },
                    prepare = { target -> FileProvider.getUriForFile(ui, ui.packageName + ".attachments", target) },
                    handOff = { uri ->
                        ui.startActivity(Intent(Intent.ACTION_VIEW).setDataAndType(uri, selected.mime())
                            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION))
                    },
                    owns = ::current)
            } catch (cancelled: CancellationException) { throw cancelled }
            catch (failure: Exception) {
                // A retired reader must not paint a late error into its successor.
                if (current()) ui.notice("Cannot open ${mailDocumentName(selected.name)}: ${mailDocumentReason(failure)}")
            } finally {
                if (opening?.job === job) opening = null
            }
        }
        opening = Opening(view, owner, selected, task)
        task.start()
    }

    fun show(page: JSONObject) {
        if (model.page.value !== page) return
        val parts = page.optJSONArray("files")?.objects().orEmpty()
        if (parts.isEmpty()) return
        val theme = ui.controls
        val appearance = theme.uiAppearance
        val recipe = appearance.groupSurfaces.settingsGroup
        val body = recipe.create(ui).apply { recipe.bind(this, ui.palette) }
        val buttons = mutableListOf<NativeMaterialButtonView>()
        val viewOwner = Any()
        fun current() = body.isAttachedToWindow && model.page.value === page && model.route == "attachments"
        for (part in parts) {
            val name = part.getString("name")
            val row = NativeSettingsRow(ui, ui.palette.settingsControls)
            row.bind(name, Formatter.formatFileSize(ui, part.getLong("size")), ui.getDrawable(R.drawable.ic_attachment)) {
                if (current()) open(viewOwner, page, part)
            }
            val button = NativeMaterialButtonView(ui, appearance.buttons.raisedIcon, theme.textDensity,
                theme.sharedFontResolver) { if (current()) save(page, part) }
            button.contentDescription = "Save $name"
            button.setLeadingIcon(ui.glyph(Glyph.Save))
            button.bind("", true, ui.palette.buttonPalette)
            buttons += button
            row.setAccessory(NativeButtonTouchTarget(button))
            body.addRow(row, NativeGroupLayout.LayoutParams(-1, -2).apply { dividerTop = buttons.size > 1 })
        }
        ui.showPage("Attachments", body, "attachments", message = page) {
            retireOpening(viewOwner)
            buttons.forEach { it.close() }
        }
        if (parts.size > 1) ui.toolbar.menu.add("Save all").apply {
            setIcon(ui.glyph(Glyph.Save))
            setShowAsAction(android.view.MenuItem.SHOW_AS_ACTION_ALWAYS)
            setOnMenuItemClickListener {
                if (current()) ui.pickReaderDocument(page, parts, true)
                true
            }
        }
    }
}
