package app.smallthingz.bettermail

import android.content.ContentResolver
import android.net.Uri
import android.provider.OpenableColumns
import android.util.Base64
import android.util.Base64OutputStream
import android.view.View
import android.view.ViewGroup
import android.view.Choreographer
import android.view.Gravity
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.viewModelScope
import androidx.core.widget.doAfterTextChanged
import kotlinx.coroutines.flow.first
import smallthingz.ui.common.CredentialFieldGroup
import smallthingz.ui.common.CredentialFieldSpec
import smallthingz.ui.common.CredentialFieldState
import smallthingz.ui.common.CredentialKeyboard
import android.widget.*
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.async
import kotlinx.coroutines.yield
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.runInterruptible
import org.json.JSONArray
import org.json.JSONObject
import smallthingz.ui.mail.MailComposerFields
import smallthingz.ui.components.NativeSettingsRow
import smallthingz.ui.components.NativeText
import smallthingz.ui.components.NativeTextRole
import smallthingz.ui.components.NativeTextStyle
import smallthingz.ui.components.NativeCompactStatusSlot
import smallthingz.ui.components.NativeOperationStatus
import smallthingz.ui.email.EmailPageStatus
import smallthingz.ui.interaction.view.readCachedAnimatorDurationScale
import smallthingz.ui.platform.AndroidUiFrameClock

internal class Composer(private val ui: MainActivity, private val draft: JSONObject) : DefaultLifecycleObserver {
    private enum class Login(val key: String, val label: String) {
        FROM("from", "From"), HOST("host", "SMTP server · TLS 465"),
        USER("user", "Username"), PASSWORD("password", "App password")
    }
    private val model = ui.model
    private val owner = draft.optJSONObject("composeOwner")?.let { it.optString("host") to it.optString("user") }
        ?: (model.activeHost to model.activeUser)
    private val localOwner = (if (draft.has("localOwner")) draft.optJSONObject("localOwner")
        else model.page.value.optJSONObject("draftOwner"))?.let { JSONObject(it.toString()) }
    private val createToken = draft.optString("localCreateToken").ifEmpty {
        (java.util.UUID.randomUUID().toString() + java.util.UUID.randomUUID().toString()).replace("-", "")
    }
    private var released = false
    private fun current() = !released && ui.editor === this && owner == (model.activeHost to model.activeUser) &&
        (localOwner == null || model.ownsLocalDraft(localOwner))
    private var uncertain = draft.optBoolean("uncertain")
    private var loading: Job? = null
    private var attachmentOperation = 0L
    private var closeAfterAttachment = false
    private var bodyText: String? = draft.label("body")
    private val feedback = NativeText(ui, ui.palette.pageControls, NativeTextStyle(14f, 20f)).apply {
        visibility = View.GONE
        setPadding(ui.dp(12), ui.dp(4), ui.dp(12), ui.dp(4))
        accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
    }
    private val attachmentProgress = LinearLayout(ui).apply {
        gravity = Gravity.CENTER_VERTICAL
        visibility = View.GONE
    }
    private val saveStatus = NativeText(ui, ui.palette.pageControls, NativeTextStyle(13f, 18f), NativeTextRole.MUTED).apply {
        setPadding(ui.dp(12), ui.dp(4), ui.dp(12), ui.dp(4))
    }
    private val fields = MailComposerFields(ui, ui.controls, "Subject")
    private val subject = fields.subjectEditor
    private val body = ui.field("Message", multiline = true).apply {
        minLines = 10
        bindMessageFormatting()
        gravity = android.view.Gravity.TOP or android.view.Gravity.START
    }
    private val recipients = listOf("to" to "To", "cc" to "Cc", "bcc" to "Bcc", "replyTo" to "Reply to")
        .associate { (key, label) -> key to ui.field(label) }
    private var captured = true
    private val edited get() = !captured || model.draft?.optBoolean("draftEdited") == true
    private var debounce: Job? = null
    private var leaving = false
    private var popup: MailSheet? = null
    private val attachments = JSONArray().apply { draft.optJSONArray("attachments")?.objects()?.forEach { put(it) } }
    private val fileRows = ui.column()
    private val column = ui.column()

    init {
        draft.put("composeOwner", JSONObject().put("host",owner.first).put("user",owner.second))
        draft.put("localOwner", localOwner ?: JSONObject.NULL)
        draft.put("localCreateToken", createToken).put("receipt", true)
        model.draft = draft
        ui.lifecycle.addObserver(this)
        val extra = recipients.filterKeys { it != "to" }
        val expanded = extra.keys.any { draft.label(it).isNotBlank() } || draft.optBoolean("expanded")
        for ((key, field) in recipients) {
            field.setText(draft.label(key))
            if (key != "to") {
                field.visibility = if (expanded) View.VISIBLE else View.GONE
                fields.addRecipientRow(field, LinearLayout.LayoutParams(-1, -2))
            } else {
                val line = LinearLayout(ui)
                line.addView(field, LinearLayout.LayoutParams(0, -2, 1f))
                if (!expanded) line.addView(NativeText(ui, ui.palette.settingsControls, role = NativeTextRole.ACCENT).apply {
                    text = "Cc / Bcc"
                    contentDescription = "Show Cc, Bcc and reply address"
                    gravity = android.view.Gravity.CENTER
                    minimumHeight = ui.dp(48)
                    setPadding(ui.dp(8), 0, ui.dp(12), 0)
                    setOnClickListener {
                        android.transition.TransitionManager.beginDelayedTransition(fields.view)
                        visibility = View.GONE
                        extra.values.forEach { it.visibility = View.VISIBLE }
                        extra.getValue("cc").requestFocus()
                    }
                })
                fields.addRecipientRow(line, LinearLayout.LayoutParams(-1, -2))
            }
        }
        subject.setText(draft.label("subject"))
        body.setText(bodyText)
        showFiles()
        column.apply {
            addView(fields.view)
            addView(feedback)
            addView(attachmentProgress)
            addView(body)
            addView(fileRows)
            if (localOwner != null) addView(saveStatus)
        }
        subject.doAfterTextChanged { changed() }
        body.doAfterTextChanged { bodyText = null; changed() }
        recipients.values.forEach { it.doAfterTextChanged { changed() } }
        ui.showPage("New message", column, action = "Send", submit = { confirm() }, onBack = ::leave)
        val sender = if (draft.optBoolean("returnUnified")) draft.label("composeFrom")
            else model.outgoing()?.label("from").orEmpty()
        sender.ifBlank { owner.second }.takeIf { it.contains('@') }?.let { ui.toolbar.setHeading("New message", it) }
        if (model.localDraftBusy.value && !model.autosaving || model.busy.value && uncertain) enable(false)
        model.draftAttachment?.takeIf { it.first == createToken }?.let { watchAttachment(it.second) }
    }

    private fun snapshot() = JSONObject().apply {
        for ((key, field) in recipients) put(key, field.text.toString())
        put("subject", subject.text.toString())
        put("body", bodyText ?: body.text.toString().also { bodyText = it })
        put("parent", draft.label("parent"))
        put("returnUnified", draft.optBoolean("returnUnified"))
        put("composeFrom", draft.label("composeFrom"))
        put("receipt", true)
        put("draftEdited", edited)
        put("uncertain", uncertain)
        put("expanded", recipients.getValue("cc").visibility == View.VISIBLE)
        // Freeze the list for the worker. Encoded file payloads are immutable.
        put("attachments", JSONArray().apply {
            for (index in 0 until attachments.length()) put(attachments.getJSONObject(index))
        })
        put("composeOwner", JSONObject().put("host",owner.first).put("user",owner.second))
        put("localOwner", localOwner ?: JSONObject.NULL)
        put("localCreateToken", createToken)
        put("localSaveUncertain", localSaveUncertain())
        localReceipt()?.let { put("localDraft", it) }
    }

    private fun localReceipt(): JSONObject? {
        val retained = model.draft
        return if (retained?.optString("localCreateToken") == createToken) retained?.optJSONObject("localDraft")
            else draft.optJSONObject("localDraft")
    }
    private fun localSaveUncertain(): Boolean {
        val retained=model.draft
        return if (retained?.optString("localCreateToken")==createToken) retained?.optBoolean("localSaveUncertain") == true
            else draft.optBoolean("localSaveUncertain")
    }
    private fun hasContent() = body.text.isNotBlank() || subject.text.isNotBlank() ||
        attachments.length() != 0 || recipients.values.any { it.text.isNotBlank() }

    private fun retain(): JSONObject {
        val fields = snapshot()
        model.draft = fields
        captured = true
        return fields
    }

    private fun autosave(owner: JSONObject): JSONObject {
        if (captured && model.autosaving) return checkNotNull(model.draft)
        return retain().also { model.autosaveDraft(owner, it) }
    }

    private fun changed() {
        captured = false
        if (feedback.visibility == View.VISIBLE) feedback.visibility = View.GONE
        if (saveStatus.text.isNotEmpty()) saveStatus.text = ""
        debounce?.cancel()
        if (localOwner == null || leaving) return
        debounce = ui.lifecycleScope.launch {
            delay(750)
            if (!current() || leaving || !hasContent()) return@launch
            val fields = autosave(localOwner)
            if (model.autosaving) {
                saveStatus.text = "Saving draft…"
                model.localDraftBusy.first { !it }
            }
            if (current() && model.draft === fields && !leaving)
                saveStatus.text = if (!edited) "Draft saved on this device" else ""
        }
    }

    fun persistOnStop() {
        if (released || ui.editor !== this || model.localDraftBusy.value && !model.autosaving) return
        debounce?.cancel()
        saveStatus.text = ""
        if (edited && current() && localOwner != null && hasContent()) autosave(localOwner)
        else retain()
    }

    private fun leave() {
        if (leaving || waitingToSend || model.localDraftBusy.value && !model.autosaving || model.busy.value && uncertain) return
        if (loading != null) {
            closeAfterAttachment = true
            ui.notice("Waiting for the attachment before saving")
            return
        }
        if (!edited) return close()
        leaving = true
        debounce?.cancel()
        enable(false)
        if (current() && localOwner != null && hasContent()) {
            saveStatus.text = "Saving draft…"
            autosave(localOwner)
        }
        ui.lifecycleScope.launch {
            model.localDraftBusy.first { !it }
            if (!hasContent() && localReceipt() != null) model.busy.first { !it }
            if (released || ui.editor !== this@Composer) return@launch
            leaving = false
            val saved = localReceipt()
            when {
                !edited -> close()
                hasContent() || saved != null && (!current() || localOwner == null) ->
                    failure("Could not save your draft. Your edits are still here.")
                saved != null && localOwner != null -> removeLocal(localOwner, saved, sent = false)
                else -> {
                    if (localSaveUncertain()) ui.notice("A previous save may have completed. Check Drafts.")
                    close()
                }
            }
        }
    }

    private fun saveBeforeSend(submit: () -> Unit) {
        val owner = localOwner ?: return failure("Local drafts unavailable")
        if (!current() || !model.ownsLocalDraft(owner) || model.busy.value || model.localDraftBusy.value || loading != null) return
        val previous = localReceipt()
        val fields = retain().put("uncertain", true)
        saveStatus.text = "Saving draft…"
        enable(false)
        if (!model.runLocalDraft("draft-save", owner, previous, fields) { outcome ->
            outcome.onSuccess { result ->
                val saved = result.getJSONObject("draft")
                if (model.draft === fields) fields.put("localDraft", saved).put("localSaveUncertain", false).put("draftEdited", false)
                // A rotated composer retains this exact model snapshot. Never
                // resend or close the replacement activity automatically.
                if (current()) {
                    uncertain = saved.optBoolean("uncertain")
                    saveStatus.text = "Sending…"
                    submit()
                }
            }.onFailure { error ->
                if (previous == null && model.draft === fields) fields.put("localSaveUncertain",true)
                if (current()) failure(if (previous==null) "Local draft save unconfirmed. Check Drafts before discarding." else
                    error.message ?: "Local draft could not be saved")
                else if (model.draft === fields) model.events.trySend(JSONObject().put("error","Local draft could not be saved"))
            }
        }) enable()
    }

    fun completeSend() {
        val owner = localOwner
        val receipt = localReceipt()
        if (owner == null || receipt == null) { close(); ui.notice("Accepted by SMTP server"); return }
        removeLocal(owner, receipt, sent = true)
    }

    private fun removeLocal(owner: JSONObject, receipt: JSONObject, sent: Boolean) {
        if (!current() || model.localDraftBusy.value) return
        val fields = snapshot()
        model.draft = fields
        enable(false)
        if (!model.runLocalDraft("draft-delete", owner, receipt, sent = sent) { outcome ->
            val remove = outcome.isSuccess || sent
            val message = when {
                outcome.isSuccess && sent -> "Accepted by SMTP server"
                outcome.isSuccess -> "Local draft discarded"
                sent -> "Message sent. The local draft could not be removed."
                else -> outcome.exceptionOrNull()?.message ?: "Local draft could not be discarded"
            }
            if (current()) {
                if (remove) { close(); ui.notice(message) } else failure(message)
            } else if (model.draft === fields) {
                if (remove) {
                    model.draft = null
                    model.events.trySend(JSONObject().put("localDraftClosed",message))
                } else model.events.trySend(JSONObject().put("error",message))
            }
        }) {
            if (sent) { close(); ui.notice("Message sent. The local draft remains.") }
            else failure("Local draft could not be discarded")
        }
    }

    private fun showFiles() {
        fileRows.removeAllViews()
        attachments.objects().forEachIndexed { index, file ->
            fileRows.addView(NativeSettingsRow(ui, ui.palette.settingsControls).apply {
                bind(file.getString("name"), value = if(file.optString("kind")=="rfc822")
                    "Original message · Remove" else "Remove") {
                    if (current() && !model.busy.value && attachments.opt(index) === file) {
                        attachments.remove(index)
                        showFiles()
                        changed()
                    }
                }
            })
        }
    }

    fun attachmentPickerToken(): String? = createToken.takeIf {
        !leaving && current() && model.draft?.optString("localCreateToken") == it
    }

    fun attachFromPicker(token: String, uri: Uri): Boolean {
        if (attachmentPickerToken() != token) return false
        if (model.busy.value || !column.isEnabled) {
            ui.notice("Another mail operation is in progress. Choose the attachment again.")
            return true
        }
        attach(uri)
        return true
    }

    private fun attach(uri: Uri) {
        if (leaving || model.busy.value || !current() || !column.isEnabled) return
        if (loading != null) return ui.notice("Finish the current attachment first")
        if (attachments.length() >= 16) return failure("Attach up to 16 files")
        val limit = 12 * 1024 * 1024 - attachments.objects().sumOf { it.optInt("size") }
        val resolver = ui.applicationContext.contentResolver
        val read = model.viewModelScope.async { readMailAttachment(resolver, uri, limit) }
        model.draftAttachment = createToken to read
        watchAttachment(read)
    }

    private fun watchAttachment(read: Deferred<JSONObject?>) {
        val operationId = ++attachmentOperation
        val task = ui.lifecycleScope.launch(start = CoroutineStart.LAZY) {
            val job = coroutineContext[Job]!!
            var status: NativeCompactStatusSlot? = null
            val progress = launch {
                delay(250)
                if (current() && loading === job) {
                    val slot = NativeCompactStatusSlot(ui, ui.palette, AndroidUiFrameClock(Choreographer.getInstance()),
                        ui.lifecycleScope, { readCachedAnimatorDurationScale(ui) })
                    status = slot
                    slot.bind(EmailPageStatus.attachmentLoading(operationId), ui.palette)
                    attachmentProgress.addView(slot, LinearLayout.LayoutParams(0, -2, 1f))
                    attachmentProgress.addView(NativeText(ui, ui.palette.settingsControls, role = NativeTextRole.ACCENT).apply {
                        text = "Cancel"
                        gravity = Gravity.CENTER
                        minimumHeight = ui.dp(48)
                        setPadding(ui.dp(12), 0, ui.dp(12), 0)
                        setOnClickListener {
                            if (loading === job && model.draftAttachment?.second === read) {
                                model.draftAttachment = null
                                read.cancel()
                                job.cancel()
                                finishAttachment()
                            }
                        }
                    })
                    attachmentProgress.visibility = View.VISIBLE
                }
            }
            var attachmentError: Exception? = null
            val part = try {
                // During recreation the replacement editor is assigned after init.
                if (ui.editor !== this@Composer) yield()
                read.await()
            } catch (cancelled: CancellationException) { throw cancelled }
            catch (failure: Exception) { attachmentError = failure; null }
            finally {
                progress.cancel()
                status?.bind(NativeOperationStatus.Idle, ui.palette)
            }
            if (loading !== job || released || ui.editor !== this@Composer || model.draftAttachment?.second !== read) return@launch
            model.draftAttachment = null
            if (part == null || !current()) {
                closeAfterAttachment = false
                failure(if (!current()) "The sending account changed."
                    else attachmentError?.let { "Cannot attach file: ${mailDocumentReason(it)}" }
                        ?: "Cannot read attachment. Choose the file again.")
            } else {
                attachments.put(part)
                showFiles()
                changed()
                if (!ui.lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)) persistOnStop()
            }
            finishAttachment()
        }
        loading = task
        task.start()
    }

    private fun finishAttachment() {
        loading = null
        attachmentProgress.visibility = View.GONE
        attachmentProgress.removeAllViews()
        if (closeAfterAttachment) {
            closeAfterAttachment = false
            leave()
        }
    }

    private var waitingToSend = false

    private fun afterAutosave(action: () -> Unit) {
        if (waitingToSend || leaving || model.busy.value || loading != null) return
        if (!model.localDraftBusy.value) return action()
        if (!model.autosaving) return
        waitingToSend = true
        enable(false)
        ui.lifecycleScope.launch {
            model.localDraftBusy.first { !it }
            waitingToSend = false
            if (released || ui.editor !== this@Composer || leaving) return@launch
            enable()
            if (current() && !model.busy.value) action()
        }
    }

    private fun confirm() {
        if (leaving || waitingToSend || popup != null || model.busy.value ||
            model.localDraftBusy.value && !model.autosaving) return
        if (loading != null) return ui.notice("Wait for the attachment or cancel it before sending")
        if (!current()) return failure("The sending account changed. Reopen the composer.")
        if (listOf("to", "cc", "bcc").all { recipients.getValue(it).text.isBlank() }) {
            recipients.getValue("to").requestFocus()
            return failure("Add a recipient before sending.")
        }
        if (localReceipt() == null && localSaveUncertain())
            return failure("Local draft save unconfirmed. Check Drafts before sending.")
        feedback.visibility = View.GONE
        val signed = model.page.value.label("signedIn")
        val saved = model.outgoing()
        val sender = signed.ifEmpty { saved?.label("from").orEmpty() }
        val emptySubject = subject.text.isBlank()
        uncertain = uncertain || localReceipt()?.optBoolean("uncertain") == true
        val retry = uncertain
        val login = saved ?: JSONObject()
        fun send() {
            afterAutosave {
                if (!current()) return@afterAutosave
                if (!retry && (uncertain || localReceipt()?.optBoolean("uncertain") == true)) {
                    failure("Delivery uncertain. Check Sent before sending again.")
                    return@afterAutosave
                }
                if (localReceipt() == null && localSaveUncertain()) {
                    failure("Local draft save unconfirmed. Check Drafts before sending.")
                    return@afterAutosave
                }
                debounce?.cancel()
                val submit = {
                    uncertain = true
                    enable(false)
                    retain()
                    model.send("submit", login, changes = model.draft)
                }
                if (localOwner != null) saveBeforeSend(submit)
                else submit()
            }
        }
        val needsLogin = signed.isEmpty() && saved == null
        if (!retry && !emptySubject && !needsLogin) return send()
        val title = when {
            retry -> "Send another copy?"
            emptySubject -> "Send without a subject?"
            else -> "Send message"
        }
        val review = buildList {
            if (retry) add("The previous attempt may have succeeded. Check Sent before sending again.")
            if (retry && emptySubject) add("This message has no subject.")
            if (sender.isNotBlank()) add("From $sender")
        }
        val builder = MailSheet(ui).setTitle(title).setMessage(review.joinToString("\n\n"))
            .setNegativeButton("Cancel", null)
        var group: CredentialFieldGroup<Login>? = null
        if (needsLogin) {
            val specs = Login.entries.map {
                CredentialFieldSpec(it, it.label, if (it == Login.PASSWORD) CredentialKeyboard.PASSWORD else CredentialKeyboard.TEXT)
            }
            val credentials = CredentialFieldGroup(ui, ui.controls, specs) { id, text -> login.put(id.key, text) }
            group = credentials
            credentials.bind(Login.entries.map { CredentialFieldState(it, "") })
            builder.setView(ui.withLocalMailAccess(credentials.view))
        }
        popup = builder.setOnDismissListener { group?.close(); popup = null }
            .setPositiveButton(if (retry) "Send again" else "Send") { _, _ ->
                send()
            }.show()
    }

    fun enable(enabled: Boolean = true) {
        fun bind(view: android.view.View) {
            view.isEnabled = enabled
            if (view is ViewGroup) for (i in 0 until view.childCount) bind(view.getChildAt(i))
        }
        if (enabled && (released || ui.editor !== this || leaving || waitingToSend ||
            model.localDraftBusy.value && !model.autosaving || model.busy.value && uncertain)) return
        if (enabled) uncertain = uncertain || localReceipt()?.optBoolean("uncertain") == true
        bind(column)
    }

    fun failure(message: String) {
        enable()
        if (message.startsWith("Delivery uncertain")) uncertain = true
        saveStatus.text = ""
        feedback.setTextColor(ui.palette.error)
        feedback.text = message
        feedback.visibility = View.VISIBLE
        feedback.post {
            if (current() && feedback.isShown) feedback.requestRectangleOnScreen(
                android.graphics.Rect(0, 0, feedback.width, feedback.height))
        }
    }

    fun close() {
        // True close/discard retires the composer token. Activity recreation
        // only releases the view and deliberately does not retire it.
        if (model.draft?.optString("localCreateToken") == createToken)
            model.draft?.remove("localCreateToken")
        model.draftAttachment?.takeIf { it.first == createToken }?.let {
            model.draftAttachment = null
            it.second.cancel()
        }
        draft.remove("localCreateToken")
        model.draft = null
        model.flushDraftMirror()
        ui.editor = null
        release()
        if (draft.optBoolean("returnUnified")) model.finishUnifiedCompose()
        ui.mailbox()
    }

    override fun onDestroy(owner: LifecycleOwner) = release()

    private fun release() {
        released = true
        ui.lifecycle.removeObserver(this)
        loading?.cancel()
        loading = null
        popup?.dismiss()
        debounce?.cancel()
    }
}

/** The existing 12 MiB total bound is checked separately from provider I/O. */
internal suspend fun readMailAttachment(resolver: ContentResolver, uri: Uri, limit: Int): JSONObject {
    val job = kotlinx.coroutines.currentCoroutineContext()
    return runInterruptible(Dispatchers.IO) {
        val name = mailDocumentStage("Read file details") {
            resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
                ?.use { if (it.moveToFirst()) it.getString(0) else null }
                ?.takeIf { it.isNotBlank() && it != "." && it != ".." && it.toByteArray().size <= 255 &&
                    it.none { c -> c.isISOControl() || c in "/\\\u061c\u200e\u200f" || c in '\u202a'..'\u202e' || c in '\u2066'..'\u2069' }
                } ?: "attachment"
        }
        val data = java.io.ByteArrayOutputStream()
        var size = 0
        val source = mailDocumentStage("Open attachment") {
            checkNotNull(resolver.openInputStream(uri)) { "Provider returned no input stream." }
        }
        mailDocumentStage("Close attachment") {
            source.use {
                mailDocumentStage("Encode attachment") {
                    Base64OutputStream(data, Base64.NO_WRAP).use { encoded ->
                        val buffer = ByteArray(32768)
                        while (true) {
                            job.ensureActive()
                            val n = mailDocumentStage("Read attachment") { source.read(buffer) }
                            if (n < 0) break
                            if (n == 0) throw MailDocumentStageFailure("Read attachment", java.io.IOException("Input stream returned no data."))
                            if (n > limit - size) throw MailAttachmentLimit()
                            encoded.write(buffer, 0, n)
                            size += n
                        }
                    }
                }
            }
        }
        val mime = mailDocumentStage("Read file type") {
            resolver.getType(uri)?.takeIf { it.toByteArray().size <= 127 && it.none { c -> c.isISOControl() } }
        }
        JSONObject().put("name", name).put("type", mime.orEmpty())
            .put("size", size).put("data", data.toString("US-ASCII"))
    }
}
