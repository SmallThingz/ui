package app.smallthingz.bettermail

import android.net.Uri
import androidx.activity.result.contract.ActivityResultContracts
import org.json.JSONObject
import smallthingz.ui.components.NativeOwnedActivityResult
import smallthingz.ui.components.NativeOneShotOwner

internal data class ReaderDocumentOwner(val page: JSONObject, val routeEpoch: Long,
    val readerEpoch: Long, val account: Pair<String, String>) {
    fun ownsParts(parts: List<MailAttachmentPart>, directory: Boolean): Boolean {
        if (parts.isEmpty() || !directory && parts.size != 1) return false
        val offered = page.optJSONArray("files")?.objects().orEmpty().toMutableList()
        if (!directory) page.optJSONObject("original")?.let { offered.add(it) }
        return parts.all { selected -> offered.any { candidate ->
            runCatching { MailAttachmentPart.capture(candidate) }.getOrNull() == selected
        } }
    }
}

internal data class MailAttachmentPart(val id: Long, val name: String, val size: Long) {
    fun metadata() = JSONObject().put("id", id).put("name", name).put("size", size)
    companion object {
        fun capture(part: JSONObject) = MailAttachmentPart(part.getLong("id"), part.getString("name"), part.getLong("size"))
    }
}

internal sealed interface MailDocumentRequest {
    data class Attach(val draftToken: String) : MailDocumentRequest
    data class Save(val owner: ReaderDocumentOwner, val parts: List<MailAttachmentPart>,
        val directory: Boolean) : MailDocumentRequest {
        fun ownsParts(): Boolean = owner.ownsParts(parts, directory)
    }
}

internal class MailDocumentPicker(
    private val ui: MainActivity,
    private val onSave: (MailDocumentRequest.Save, Uri) -> Unit,
) : AutoCloseable {
    private val state get() = ui.model.documentPicker
    private val binding = NativeOwnedActivityResult<MailDocumentRequest, Uri?>(
        ui.activityResultRegistry, state, ::result)

    private fun result(request: MailDocumentRequest, uri: Uri?) {
        if (uri == null || ui.isDestroyed || ui.isFinishing) return
        when (request) {
            is MailDocumentRequest.Attach -> {
                if (ui.editor?.attachFromPicker(request.draftToken, uri) != true)
                    ui.notice("Draft changed. Choose the attachment again.")
            }
            is MailDocumentRequest.Save -> {
                if (ui.model.ownsReaderDocument(request.owner) && request.ownsParts()) onSave(request, uri)
                else ui.notice("Message changed. Choose the file again.")
            }
        }
    }

    fun launch(request: MailDocumentRequest) {
        if (request is MailDocumentRequest.Save &&
            (!ui.model.ownsReaderDocument(request.owner) || !request.ownsParts()))
            return ui.notice("Message changed. Choose the file again.")
        val receipt = state.begin(request) ?: return ui.notice("Finish the open file picker first.")
        bind(receipt, true)
    }

    fun restore() {
        state.pending?.let { bind(it, false) }
    }

    private fun bind(receipt: NativeOneShotOwner.Receipt<MailDocumentRequest>, launch: Boolean) {
        try {
            val admitted = when (val request = receipt.owner) {
                is MailDocumentRequest.Attach -> binding.bind(receipt, ActivityResultContracts.OpenDocument(),
                    if (launch) ({ arrayOf("*/*") }) else null)
                is MailDocumentRequest.Save -> if (request.directory)
                    binding.bind(receipt, ActivityResultContracts.OpenDocumentTree(), if (launch) ({ null }) else null)
                else binding.bind(receipt, ActivityResultContracts.CreateDocument("application/octet-stream"),
                    if (launch) ({ request.parts.single().name }) else null)
            }
            if (!admitted) {
                state.take(receipt)
                ui.notice("File picker is no longer available. Choose the file again.")
            }
        } catch (failure: RuntimeException) {
            state.take(receipt)
            ui.notice("Could not open file picker: ${mailDocumentReason(failure)}")
        }
    }

    override fun close() = binding.close()
}
