package app.smallthingz.bettermail

import smallthingz.ui.email.NativeMailToolbar
import smallthingz.ui.email.MailChoiceDropdown
import smallthingz.ui.common.DropdownContent
import smallthingz.ui.components.NativeDropdownChoicePresentation
import smallthingz.ui.email.NativeSearchView
import smallthingz.ui.email.NativeMessageItemView
import smallthingz.ui.email.launchMailAuthorization
import smallthingz.ui.email.MailAccountCounts
import smallthingz.ui.email.MessageListProjection
import smallthingz.ui.email.PassiveNoticeOwnership
import smallthingz.ui.R as MailUi
import android.content.Intent
import android.graphics.Typeface
import android.net.Uri
import android.os.Bundle
import android.text.InputType
import android.text.TextUtils
import android.text.format.DateUtils
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
import android.widget.*
import smallthingz.ui.components.NativeBackPreview
import smallthingz.ui.components.NativeButtonTouchTarget
import androidx.core.view.doOnLayout
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.isVisible
import androidx.core.widget.doAfterTextChanged
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.launch
import kotlinx.coroutines.delay
import org.json.JSONArray
import org.json.JSONObject
import smallthingz.ui.common.ControlTheme
import smallthingz.ui.common.CredentialFieldGroup
import smallthingz.ui.common.CredentialFieldSpec
import smallthingz.ui.common.CredentialFieldState
import smallthingz.ui.common.CredentialKeyboard
import smallthingz.ui.components.NativeThemeMode
import smallthingz.ui.components.NativeIndeterminateLinearProgress
import smallthingz.ui.components.NativeFloatingActionRecipe
import smallthingz.ui.components.NativeMaterialButtonView
import smallthingz.ui.components.NativeText
import smallthingz.ui.dsl.UndoNoticeView
import smallthingz.ui.components.NativeTextField
import smallthingz.ui.components.NativeTextFieldStyle
import smallthingz.ui.components.NativeTextStyle
import smallthingz.ui.interaction.view.readCachedAnimatorDurationScale
import smallthingz.ui.platform.AndroidUiFrameClock
import smallthingz.ui.components.NativeGroupLayout
import smallthingz.ui.icons.MaterialRoundedIcon as Glyph
import smallthingz.ui.icons.MaterialRoundedIconDrawable
import com.google.android.material.color.DynamicColors

internal fun JSONArray.objects() = List(length()) { getJSONObject(it) }
internal fun JSONObject.label(key: String) = if (isNull(key)) "" else optString(key)

class MainActivity : AppCompatActivity() {
    // This model takes only Application (no SavedStateHandle). Keep the
    // ordinary retained Activity ViewModelStore, but bind the factory to
    // this exact Application instead of AndroidX's process singleton.
    internal val model by viewModels<MailModel> {
        androidx.lifecycle.ViewModelProvider.AndroidViewModelFactory(application)
    }
    internal val dark get() = NativeThemeMode.SYSTEM.isDark(resources.configuration)
    private lateinit var windowTheme: ControlTheme
    internal val controls get() = windowTheme
    internal val palette get() = windowTheme.palette
    private val appearance get() = windowTheme.uiAppearance
    internal fun dp(n: Int) = (n * windowTheme.textDensity.density + .5f).toInt()
    internal fun column() = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
    internal fun field(label: String, multiline: Boolean = false) = NativeTextField(this, palette.settingsControls,
        NativeTextFieldStyle(horizontalPaddingDp = 12f, textStyle = NativeTextStyle(16f), outlined = false)).apply {
        hint = label
        setSingleLine(!multiline)
        inputType = InputType.TYPE_CLASS_TEXT or if (multiline) InputType.TYPE_TEXT_FLAG_MULTI_LINE else InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS
        isSaveEnabled = false
    }
    internal fun glyph(icon: Glyph, color: Int = palette.onSurfaceVariant) = MaterialRoundedIconDrawable(icon, windowTheme.textDensity.density, color)
    private val root by lazy { column() }
    internal val toolbar by lazy { NativeMailToolbar(this) }
    internal val profilePicker = AccountProfilePicker(this)
    private val drawer by lazy { smallthingz.ui.email.NativeMailDrawer(toolbar, controls).apply {
        accountAvatar = { label, compact -> accountAvatarView(label, compact) }
        accountAlias = { label -> this@MainActivity.accountAlias(label) }
    } }
    private var openingPanel: View? = null

    private fun showOpening(row: PendingMailRead?) {
        openingPanel?.let { root.removeView(it) }
        openingPanel = null
        if (!inPage && editor == null) back.isEnabled = row != null || model.reading || rows.selection.isNotEmpty() ||
            model.searching || drafts.localOnly === model.page.value
        if (row == null || inPage || editor != null || model.reading) return
        val lines = column()
        fun line(value: String, style: NativeTextStyle) {
            if (value.isBlank()) return
            lines.addView(NativeText(this, palette.pageControls, style).apply {
                text = value
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
            }, -1, -2)
        }
        val subject = row.subject.ifBlank { "(No subject)" }
        line(subject, NativeTextStyle(16f, 22f, weight = 600))
        line(row.sender, NativeTextStyle(14f, 20f))
        line(row.preview.takeUnless { it == subject }.orEmpty(), NativeTextStyle(14f, 20f))
        val panel = LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL
            setPaddingRelative(dp(16), dp(6), dp(16), dp(6))
            accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
            addView(lines, LinearLayout.LayoutParams(0, -2, 1f))
            addView(smallthingz.ui.components.nativeActionSpinner(this@MainActivity, palette.primary).apply {
                contentDescription = "Loading message"
            }, LinearLayout.LayoutParams(dp(24), dp(24)).apply { marginStart = dp(12) })
        }
        openingPanel = panel
        // Dock beneath the list so an incoming preview never moves the tapped row.
        root.addView(panel, root.indexOfChild(content) + 1, LinearLayout.LayoutParams(-1, -2))
    }

    private val progressSlot by lazy { FrameLayout(this) }
    // The retained search menu item is only transferable to an exact
    // refresh successor of its mailbox page. No previous payload is kept
    // alive solely to retain its search field.
    private var searchMenuPage: java.lang.ref.WeakReference<JSONObject>? = null
    private val search by lazy { NativeSearchView(this).apply {
        queryHint = "Search this page"
        setOnQueryTextListener(object : NativeSearchView.OnQueryTextListener {
            override fun onQueryTextSubmit(query: String) = true
            override fun onQueryTextChange(query: String): Boolean {
                model.filter = query
                val oldSelection = rows.selection.size
                refreshListProjection()
                // Keep the expanded search and its focus. Only a real
                // selection change needs rebuilding the selection toolbar.
                if (oldSelection != rows.selection.size) render()
                else updateSearchEmptyState()
                return true
            }
        })
    } }
    private val list by lazy { ListView(this).apply { divider = null; isVerticalScrollBarEnabled = false } }
    private val content by lazy { FrameLayout(this) }
    private val empty by lazy { column().apply { gravity = Gravity.CENTER } }
    private val mailboxGesture by lazy {
        MailboxPullRefresh(this, { model.page.value }, ::canRefreshMailbox, { !list.canScrollVertically(-1) }, ::refresh)
    }
    private val connect by lazy {
        NativeMaterialButtonView(this, appearance.buttons.filled, windowTheme.textDensity, windowTheme.sharedFontResolver) {
            if (!authorizing && model.localVaultChecked.value) {
                if (model.vaultUnavailable.value != null) importCredentials() else accounts()
            }
        }
    }
    private var signInBar: LinearLayout? = null
    private var cancelSignIn: NativeMaterialButtonView? = null
    private fun updateSignInStatus() {
        if (authorizing && signInBar == null) {
            val cancel = NativeMaterialButtonView(this, appearance.buttons.text, windowTheme.textDensity, windowTheme.sharedFontResolver) {
                if (authorizing) model.stopPolling()
            }.apply {
                bind("Cancel", true, palette.buttonPalette)
                contentDescription = "Cancel sign-in"
            }
            cancelSignIn = cancel
            val status = NativeText(this, palette.pageControls, NativeTextStyle(14f, 20f)).apply {
                accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
                text = "Waiting for sign-in"
            }
            signInBar = LinearLayout(this).apply {
                gravity = Gravity.CENTER_VERTICAL
                setPaddingRelative(dp(16), 0, dp(8), 0)
                addView(status, LinearLayout.LayoutParams(0, -2, 1f))
                addView(NativeButtonTouchTarget(cancel), -2, -2)
                root.addView(this, root.indexOfChild(content), LinearLayout.LayoutParams(-1, -2))
            }
        }
        signInBar?.isVisible = authorizing
    }
    private fun startCompose(index: Int? = null) {
        if (!inPage && editor == null && !model.reading)
            model.composeFrom(index) { editor = Composer(this, it) }
    }

    private val composePlacement = NativeFloatingActionRecipe.Default
    private fun composeAnchor(): View = compose
    private fun composeClearance() = dp(appearance.buttons.largeRaisedIcon.surface.minimumHeightDp +
        composePlacement.edgeMarginDp + composePlacement.contentGapDp)

    private fun setComposeVisible(visible: Boolean) {
        compose.isVisible = visible
        val clearance = if (visible) composeClearance() else 0
        if (list.paddingBottom != clearance) list.setPadding(0, 0, 0, clearance)
        (notices.layoutParams as? FrameLayout.LayoutParams)?.let { placement ->
            if (placement.bottomMargin != clearance) {
                placement.bottomMargin = clearance
                notices.layoutParams = placement
            }
        }
    }
    private val compose by lazy {
        val tonal = appearance.buttons.tonal
        val recipe = tonal.copy(surface = appearance.buttons.largeRaisedIcon.surface)
        NativeMaterialButtonView(this, recipe, windowTheme.textDensity, windowTheme.sharedFontResolver) {
            if (model.page.value.optBoolean("unified")) {
                val labels = model.accounts.value.toList()
                val connected = labels.indices.filterNot { labels[it].endsWith(" · Sign in") }
                if (connected.isEmpty()) accounts()
                else if (connected.size == 1) startCompose(connected.single())
                else choose("Send from", connected.map { index ->
                    val address = labels[index]
                    accountAlias(address)?.let { "$it\n$address" } ?: address
                }, composeAnchor()) { index ->
                    if (model.accounts.value == labels) startCompose(connected[index])
                }
            } else startCompose()
        }.apply {
            setLeadingIcon(glyph(Glyph.Edit, palette.onPrimaryContainer))
            contentDescription = "Compose"
            tooltipText = contentDescription
        }
    }
    private val drafts = DraftFolder(this) { if (!inPage) render() }
    private val rows = Messages()
    private var web: MessageReader? = null
    private var authorizing = false
    internal var editor: Composer? = null
    internal val motion = MailPageMotion(this).apply { surface = ::backSurface }
    private fun backSurface(): MailPageMotion.Surface {
        if (toolbar.hasExpandedActionView()) return MailPageMotion.Surface(toolbar)
        motion.nested?.let { return it }
        val mail = web?.takeIf { model.reading }
        val page = pageScroll
        if (page != null) (motion.parent ?: mail)?.let { return MailPageMotion.Surface(page, it) }
        val front = page ?: mail ?: return MailPageMotion.Surface(toolbar)
        return MailPageMotion.Surface(front, mailboxGesture, listOf(if (rows.count > 0) list else empty))
    }

    private var readerBackOwner: Any? = null
    private val back by lazy {
        NativeBackPreview(false, { backSurface().front }, {
            pageScroll ?: if (model.reading) readerBackOwner else toolbar
        }, motion) { navigateBack() }.also { onBackPressedDispatcher.addCallback(this, it) }
    }

    private fun navigateBack() {
        motion.reset()
        pageBack?.let { it(); return }
        model.openingRow.value?.let { if (model.cancelOpening(it.generation)) return }
        if (drafts.localOnly === model.page.value && !model.searching && !model.reading) {
            drafts.localOnly = null
            render()
            return
        }
        if (model.reading) {
            rows.leaveReader()
            model.leaveReader()
            render()
            return
        }
        if (!model.reading && rows.selection.isEmpty()) {
            model.searching = false
            toolbar.collapseActionView()
            ViewCompat.getWindowInsetsController(search)?.hide(WindowInsetsCompat.Type.ime())
        }
        model.reading = false
        rows.selection.clear()
        render()
    }

    private val documentsOwner = lazy { ReaderDocuments(this) }
    private val documents by documentsOwner
    private val documentPickerOwner = lazy { MailDocumentPicker(this, documents::write) }
    private val documentPicker by documentPickerOwner
    private var credentialFilePassword: String? = null
    private var vaultRecoveryTicket: MailModel.RecoveryTicket? = null
    private fun retireVaultRecovery() {
        model.retireVaultRecovery(vaultRecoveryTicket)
        vaultRecoveryTicket = null
    }
    private fun credentialPickerResult(uri: android.net.Uri?, export: Boolean, encrypted: Boolean) {
        val passphrase = credentialFilePassword.also { credentialFilePassword = null }
        if (uri == null) { if (!export) retireVaultRecovery(); return }
        // The picker can outlive the Activity. Never fall back to plaintext on recreation.
        if (encrypted && passphrase.isNullOrEmpty()) {
            if (!export) retireVaultRecovery()
            notice("File passphrase expired. Choose the file again.")
            return
        }
        val recovery = if (export) null else vaultRecoveryTicket.also { vaultRecoveryTicket = null }
        lifecycleScope.launch {
            val password = passphrase.takeIf { encrypted }
            runCatching {
                if (export) { model.exportCredentials(uri, password); "Credentials exported" }
                else {
                    val summary = model.importCredentials(uri, password, recovery)
                    if (summary.archivedOriginal) "Imported ${summary.added}; already present ${summary.same}; preserved conflicts ${summary.conflicts}. Original encrypted accounts preserved."
                    else "Imported ${summary.added}; already present ${summary.same}; preserved conflicts ${summary.conflicts}."
                }
            }.onSuccess { notice(it) }
                .onFailure {
                    if (it is kotlinx.coroutines.CancellationException) throw it
                    else notice((it as? CredentialImportFailure)?.stage?.notice
                        ?: (it as? VaultUnavailable)?.failure?.notice
                        ?: if (export) "Could not export credentials" else "Could not import credentials")
                }
        }
    }
    private fun exportPicker(encrypted: Boolean) = registerForActivityResult(
        ActivityResultContracts.CreateDocument(if (encrypted) "application/octet-stream" else "application/json")
    ) { credentialPickerResult(it, true, encrypted) }
    private val exportCredentialsFile = exportPicker(false)
    private val importCredentialsFile = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri == null) retireVaultRecovery()
        else lifecycleScope.launch {
            val encrypted = try {
                kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                    checkNotNull(contentResolver.openInputStream(uri)).use(CredentialFileCrypto::isEncrypted)
                }
            } catch (cancelled: kotlinx.coroutines.CancellationException) { throw cancelled }
            catch (_: Exception) { retireVaultRecovery(); return@launch notice("Could not read backup") }
            if (encrypted) encryptedCredentials(uri) else credentialPickerResult(uri, false, false)
        }
    }
    private data class RecoveryRequest(val keys: java.security.KeyPair, val challenge: ByteArray, val started: Long,
                                       val ticket: MailModel.RecoveryTicket?)
    private var recoveryRequest: RecoveryRequest? = null
    private var recoveryPreparing = false
    private fun retireBridgeRequest(request: RecoveryRequest?) {
        if (request == null) return
        request.challenge.fill(0)
        model.retireVaultRecovery(request.ticket)
    }
    private val recoveryResult = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        val request = recoveryRequest.also { recoveryRequest = null } ?: return@registerForActivityResult
        if (result.resultCode != android.app.Activity.RESULT_OK ||
            android.os.SystemClock.elapsedRealtime() - request.started !in 0..CredentialRecovery.SESSION_MS ||
            !CredentialRecovery.trusted(this, CredentialRecovery.OLD)) {
            retireBridgeRequest(request)
            notice("Credential recovery was not completed.")
            return@registerForActivityResult
        }
        val data = result.data
        val key = data?.getByteArrayExtra("key")
        val nonce = data?.getByteArrayExtra("nonce")
        val content = data?.getByteArrayExtra("content")
        if (key == null || nonce == null || content == null) {
            retireBridgeRequest(request)
            notice("Credential recovery response was invalid.")
            return@registerForActivityResult
        }
        // The request remains activity-local and single-use. No plaintext or
        // key is serialized into saved state or written to a portable file.
        lifecycleScope.launch {
            try {
                val summary = model.importRecoveredCredentials(CredentialRecovery.Sealed(key, nonce, content),
                    request.keys.private, request.challenge, request.started, request.ticket)
                val preserved = if (summary.archivedOriginal) " Original encrypted data preserved." else ""
                notice("Recovered ${summary.added}; already present ${summary.same}; conflicts ${summary.conflicts}; incomplete ${summary.retained} retained in previous app." + preserved)
            } catch (cancelled: kotlinx.coroutines.CancellationException) { throw cancelled }
            catch (failure: CredentialImportFailure) { notice(failure.stage.notice) }
            catch (failure: VaultUnavailable) { notice(failure.failure.notice) }
            catch (_: Exception) { notice("Credential recovery was not completed.") }
            finally { retireBridgeRequest(request) }
        }
    }
    private fun launchPreviousRecovery(replaceUnreadable: Boolean) {
        if (recoveryPreparing || recoveryRequest != null) return
        recoveryPreparing = true
        lifecycleScope.launch {
            var ticket: MailModel.RecoveryTicket? = null
            try {
                if (replaceUnreadable) ticket = model.prepareVaultRecovery()
                val request = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) {
                    RecoveryRequest(CredentialRecovery.keys(), CredentialRecovery.challenge(),
                        android.os.SystemClock.elapsedRealtime(), ticket)
                }
                recoveryRequest = request
                recoveryResult.launch(Intent().setClassName(CredentialRecovery.OLD,
                    "app.smallthingz.bettermail.CredentialRecoveryExportActivity")
                    .putExtra("public", request.keys.public.encoded).putExtra("challenge", request.challenge))
            } catch (cancelled: kotlinx.coroutines.CancellationException) {
                retireBridgeRequest(recoveryRequest)
                recoveryRequest = null
                model.retireVaultRecovery(ticket)
                throw cancelled
            } catch (failure: Exception) {
                retireBridgeRequest(recoveryRequest)
                recoveryRequest = null
                model.retireVaultRecovery(ticket)
                notice((failure as? VaultUnavailable)?.failure?.notice ?: "Previous MyMail could not start secure recovery.")
            } finally { recoveryPreparing = false }
        }
    }
    internal fun recoverPreviousInstallation() {
        if (recoveryPreparing || recoveryRequest != null) return
        if (!CredentialRecovery.trusted(this, CredentialRecovery.OLD)) {
            notice("Verified previous MyMail installation was not found.")
            return
        }
        if (model.vaultUnavailable.value == null) {
            launchPreviousRecovery(false)
        } else {
            MailSheet(this).setTitle("Restore saved accounts")
                .setMessage("The existing encrypted accounts cannot be unlocked. Recover from the verified previous MyMail installation using a new key? Both original encrypted stores and keys will be preserved.")
                .setNegativeButton("Cancel", null)
                .setPositiveButton("Recover") { _, _ -> launchPreviousRecovery(true) }.show()
        }
    }
    private val exportEncryptedFile = exportPicker(true)
    internal fun exportCredentials() = exportCredentialsFile.launch("mymail-credentials.json")
    internal fun importCredentials() {
        retireVaultRecovery()
        if (model.vaultUnavailable.value == null) {
            importCredentialsFile.launch(arrayOf("*/*"))
            return
        }
        MailSheet(this).setTitle("Restore saved accounts")
            .setMessage("The existing encrypted accounts cannot be unlocked. Restore from a verified backup using a new key? The original encrypted data and key will be preserved.")
            .setNegativeButton("Cancel", null)
            .setPositiveButton("Choose backup") { _, _ ->
                lifecycleScope.launch {
                    try {
                        vaultRecoveryTicket = model.prepareVaultRecovery()
                        importCredentialsFile.launch(arrayOf("*/*"))
                    } catch (cancelled: kotlinx.coroutines.CancellationException) { retireVaultRecovery(); throw cancelled }
                    catch (failure: Exception) {
                        retireVaultRecovery()
                        notice((failure as? VaultUnavailable)?.failure?.notice ?: "Recovery confirmation expired. Choose Restore again.")
                    }
                }
            }.show()
    }
    private enum class CredentialFileField { PASSPHRASE }
    internal fun encryptedCredentials(restore: Uri? = null) {
        val specs = listOf(CredentialFieldSpec(CredentialFileField.PASSPHRASE, "File passphrase", CredentialKeyboard.PASSWORD))
        var password = ""
        val form = CredentialFieldGroup(this, controls, specs) { _, text -> password = text }
        form.bind(listOf(CredentialFieldState(CredentialFileField.PASSPHRASE, "")))
        showPage(if (restore == null) "Encrypt backup" else "Unlock backup", form.view,
            onBack = { if (restore != null) retireVaultRecovery(); settings() }, action = "Continue", submit = {
                if (password.isNotEmpty()) {
                    credentialFilePassword = password
                    if (restore == null) exportEncryptedFile.launch("mymail-credentials.bmcr")
                    else credentialPickerResult(restore, false, true)
                    mailbox()
                }
            }, cleanup = { if (restore != null) retireVaultRecovery(); form.close(); password = "" })
    }
    internal fun pickFile() {
        val token = editor?.attachmentPickerToken() ?: return notice("Draft changed. Open the composer again.")
        documentPicker.launch(MailDocumentRequest.Attach(token))
    }

    internal fun pickReaderDocument(page: JSONObject, parts: List<JSONObject>, directory: Boolean) {
        val owner = model.captureReaderDocument(page) ?: return notice("Message changed. Choose the file again.")
        if (parts.isEmpty()) return
        documentPicker.launch(MailDocumentRequest.Save(owner, parts.map { MailAttachmentPart.capture(it) }, directory))
    }

    internal fun reviewMySyncConnection() {
        lifecycleScope.launch {
            val reviewed=try { model.discoverMySyncReview() }
                catch(cancelled:kotlinx.coroutines.CancellationException){throw cancelled}
                catch (failure:Exception) { notice(failure.message ?: "MySync unavailable"); return@launch }
            if(isFinishing||isDestroyed)return@launch
            MailSheet(this@MainActivity).setTitle("Review MySync connection")
                .setMessage("Account: ${reviewed.account.take(16)}\nDevice: ${reviewed.local.take(16)}\nProvider: ${reviewed.signer.take(16)}")
                .setNegativeButton("Cancel",null)
                .setPositiveButton("Connect") { _,_ ->
                    lifecycleScope.launch {
                        try {
                            model.confirmMySyncReview(reviewed)
                            model.publishCredentialsToCenteral(reviewed.signer)
                        }catch(cancelled:kotlinx.coroutines.CancellationException){throw cancelled}
                        catch(failure:Exception) { notice(failure.message ?: "MySync connection changed") }
                    }
                }.show()
        }
    }

    private val localMailPermission = registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        notice(if (granted) "Local network access allowed" else "Local network access denied")
    }

    internal fun requestLocalMailPermission() {
        if (android.os.Build.VERSION.SDK_INT < 37) return
        val permission = android.Manifest.permission.ACCESS_LOCAL_NETWORK
        if (androidx.core.content.ContextCompat.checkSelfPermission(this, permission) != android.content.pm.PackageManager.PERMISSION_GRANTED)
            return localMailPermission.launch(permission)
        runCatching {
            startActivity(Intent(android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                android.net.Uri.fromParts("package", packageName, null)))
        }.onFailure { notice("Could not open Android settings") }
    }

    private fun Intent.composeLink(): String? {
        if (action != Intent.ACTION_SENDTO && action != Intent.ACTION_VIEW ||
            flags and Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY != 0) return null
        val uri = data ?: return null
        if (!uri.scheme.equals("mailto", true) || uri.encodedSchemeSpecificPart.orEmpty().startsWith("//")) return null
        return uri.toString().takeUnless { it.any(Char::isISOControl) }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        intent.composeLink()?.let(model::enqueueMailto)
    }

    override fun onCreate(state: Bundle?) {
        delegate.localNightMode = mailSettings.nightMode
        DynamicColors.applyToActivityIfAvailable(this)
        super.onCreate(state)
        // The Activity uses the normal Android/AppCompat recreation path for
        // uiMode, font and display configuration changes. Resolve once from
        // this new configured window before binding views to the retained model.
        windowTheme = ControlTheme.resolve(this, NativeThemeMode.SYSTEM, smallthingz.ui.email.mailAppearance)
        // A configuration recreation retains the model/foreground lease.
        // The authorization event is consumed once; do not relaunch browser.
        authorizing = model.signInInProgress
        window.setBackgroundDrawable(appearance.backdrops.windowBackground(palette))
        root.background = appearance.backdrops.pageBackground(palette)
        root.addView(toolbar)
        root.addView(progressSlot, -1, 1)
        root.addView(content, LinearLayout.LayoutParams(-1, 0, 1f))
        mailboxGesture.addView(list, FrameLayout.LayoutParams(-1, -1))
        mailboxGesture.addView(empty, FrameLayout.LayoutParams(-1, -1))
        mailboxGesture.attachIndicator()
        content.addView(mailboxGesture, FrameLayout.LayoutParams(-1, -1))
        // A gesture-only refresh remains available to TalkBack without
        // adding a visible refresh button or an extra toolbar action.
        ViewCompat.addAccessibilityAction(list, "Refresh messages") { _, _ ->
            if (canRefreshMailbox()) { refresh(); true } else false
        }
        content.addView(compose, composePlacement.layoutParams(this))
        list.clipToPadding = false
        setComposeVisible(false)
        list.adapter = rows
        ViewCompat.setOnApplyWindowInsetsListener(root) { view, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.ime() or WindowInsetsCompat.Type.displayCutout())
            view.setPadding(bars.left, bars.top, bars.right, bars.bottom)
            insets
        }
        setContentView(root)
        model.start(if (state == null) intent.composeLink() else null)
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.RESUMED) {
                model.readyLink.collect { openPendingLink() }
            }
        }
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                launch {
                    model.accounts.collectLatest {
                        while (true) {
                            delay(1000)
                            val before = mailSettings.presentation()
                            val order = mailSettings.pageOrder
                            if (model.synchronizePreferences()) {
                                drawer.refreshAccountAvatar()
                                applyPresentationSettings(before, mailSettings.presentation())
                                if (order != mailSettings.pageOrder) render()
                                if (delegate.localNightMode != mailSettings.nightMode)
                                    delegate.localNightMode = mailSettings.nightMode
                            }
                            delay(59_000)
                        }
                    }
                }
                launch {
                    while (true) {
                        delay(1_000)
                        if (hasWindowFocus() && !model.localDraftBusy.value && !model.signInInProgress &&
                            !list.isPressed && !mailboxGesture.touchActive && canRefreshMailbox()) model.refreshIfDue()
                    }
                }
                launch { model.openingRow.collect { showOpening(it) } }
                launch { model.hidden.collect { if (!inPage) render() } }
                launch { model.page.collect {
                    // Projection owns exact-page replay and refresh identity checks.
                    if (it === model.page.value) {
                        if (pageMessage != null && pageMessage !== it) mailbox() else render()
                    }
                } }
                launch { model.accounts.collect {
                    drawer.onAccountsChanged(model.accounts.value)
                    render()
                } }
                launch { model.vaultUnavailable.collect { if (!inPage) render() } }
                launch { model.localVaultChecked.collect { if (!inPage) render() } }
                launch { model.accountCounts.collect { drawer.refreshAccountCounts() } }
                launch { model.draftRevision.collect { if (!inPage && drafts.visible.isNotEmpty()) render() } }
                launch { model.localDraftBusy.collect { busy -> if (!model.autosaving) editor?.enable(!busy) } }
                launch { model.busy.collect { busy ->
                    progressSlot.setBackgroundColor(if (busy && editor == null) palette.primary else android.graphics.Color.TRANSPARENT)
                    // Mailbox scrolling, local selection and settings do not
                    // need to become inert during a backend operation.
                    compose.bind("", true, palette.buttonPalette)
                    if (!busy) { authorizing = false; editor?.enable() }
                    if (!busy || !model.page.value.has("folders")) render()
                } }
                launch { for (event in model.events) handle(event) }
            }
        }
        if (model.draft != null) editor = Composer(this, model.draft!!)
        else when (model.route) {
            "add-account", "settings-add-account" -> addAccount(fromSettings = model.route == "settings-add-account")
            "settings" -> settings()
            "display", "interactions" -> settings() // migrate old in-memory routes
            "connections" -> connections()
            "storage" -> storageSettings()
            "servers" -> serverSettings()
            "profile" -> profileSettings()
            "auto-refresh" -> refreshSettings()
            "incoming-server" -> accountServer(false)
            "outgoing-server" -> accountServer(true)
            "account-folders" -> folderSettings()
            "message-details", "message-headers", "attachments" -> {
                val page = model.page.value
                val selected = page.optJSONArray("rows")?.optJSONObject(page.optInt("selected", -1))
                when {
                    !model.reading || selected == null -> mailbox()
                    model.route == "message-details" -> messageDetails(page)
                    model.route == "message-headers" && page.originalSourceId() != null -> showMessageHeaders(page)
                    model.route == "attachments" && (page.optJSONArray("files")?.length() ?: 0) > 0 -> attachments(page)
                    else -> mailbox()
                }
            }
        }
        if (model.documentPicker.pending != null) documentPicker.restore()
        else if (state?.getBoolean("mail-document-picker-pending") == true)
            notice("File picker interrupted. Choose the file again.")
    }

    override fun onSaveInstanceState(outState: Bundle) {
        outState.putBoolean("mail-document-picker-pending", model.documentPicker.pending != null)
        super.onSaveInstanceState(outState)
    }

    private val notices by lazy { column() }
    private val messages = PassiveNoticeOwnership()
    private val undoMessages = PassiveNoticeOwnership()

    internal fun notice(text: String, undo: (() -> Unit)? = null) {
        val key = Any()
        val owner = if (undo == null) messages else undoMessages
        val job = lifecycleScope.launch(start = CoroutineStart.LAZY) {
            val host = UndoNoticeView(this@MainActivity, palette)
            try {
                val placement = FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM).apply {
                    bottomMargin = if (compose.isVisible) composeClearance() else 0
                }
                if (notices.parent == null) content.addView(notices, placement)
                else notices.layoutParams = placement
                notices.bringToFront()
                notices.addView(host, if (undo == null) 0 else notices.childCount, LinearLayout.LayoutParams(-1, -2))
                host.show(key, text, undo?.let { "Undo" }, { owner.dismiss(key) },
                    undo?.let { action -> { if (owner.dismiss(key)) action() } })
                val timeout = if (undo != null) 4300 else if (android.os.Build.VERSION.SDK_INT >= 29)
                    getSystemService(android.view.accessibility.AccessibilityManager::class.java)
                        ?.getRecommendedTimeoutMillis(4500, android.view.accessibility.AccessibilityManager.FLAG_CONTENT_TEXT) ?: 4500
                else 4500
                delay(timeout.toLong())
            } finally {
                host.clear()
                notices.removeView(host)
                if (notices.childCount == 0) content.removeView(notices)
                owner.finish(key)
            }
        }
        owner.replace(key) { job.cancel() }
        job.start()
    }

    private suspend fun handle(event: JSONObject) {
        when {
            event.has("draftSynced") -> {
                val owner = event.optJSONObject("draftOwner") ?: return
                if (editor == null && !inPage && model.ownsLocalDraft(owner))
                    notice(if (event.optBoolean("draftSynced")) "Draft saved to provider" else "Saved on this device. Provider sync pending.")
            }
            event.has("localDraftClosed") -> {
                if (model.draft == null) editor?.close()
                notice(event.getString("localDraftClosed"))
            }
            event.has("documentError") -> notice(event.getString("documentError"))
            event.has("error") -> editor?.failure(event.getString("error")) ?: notice(event.getString("error"))
            event.has("authorize") -> {
                val lease = event.optString("oauthLease")
                if (OAuthForeground.leases.find(lease) == null) return
                authorizing = true
                render()
                val url = Uri.parse(event.getString("authorize"))
                lifecycleScope.launch {
                    fun visible() = lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED) &&
                        !isFinishing && !isDestroyed
                    val launched = launchMailAuthorization(
                        eligible = { url.scheme == "https" && visible() && OAuthForeground.leases.find(lease) != null },
                        promote = { OAuthForeground.promoteAndClaimBrowser(this@MainActivity, lease) },
                        launchBrowser = { runCatching { startActivity(Intent(Intent.ACTION_VIEW, url)) }.isSuccess },
                        cancelLease = { model.stopPolling(lease) },
                    )
                    if (!launched && visible()) notice("Could not open sign-in. Try again.")
                }
            }
            event.has("editor") -> editor = Composer(this, event.getJSONObject("editor"))
            event.optBoolean("sent") -> editor?.completeSend() ?: notice("Accepted by SMTP server")
        }
    }

    private var pageLabels = emptyList<String>()
    private fun accountLabel(row: JSONObject) = pageLabels.getOrNull(row.optInt("accountIndex", -1)).orEmpty()

    private fun refreshListProjection() {
        val page = model.listPage()
        val oldDraftCount = drafts.visible.size
        drafts.bind(page, model.filter)
        val hidden = model.hiddenFor(page)
        // Unified row indexes belong to this page, even if saved accounts just changed order.
        val labels = if (page.optBoolean("unified")) {
            val sources = page.optJSONArray("accountCounts")?.objects().orEmpty()
            val names = MutableList(maxOf(model.accounts.value.size, sources.size)) { "" }
            for (source in sources) {
                val index = source.optInt("index", -1)
                if (index in names.indices) names[index] = source.optJSONObject("owner")?.label("user").orEmpty()
            }
            names
        } else model.accounts.value.map { it.substringBefore(" · ") }
        pageLabels = labels
        val first = list.firstVisiblePosition
        val offset = list.getChildAt(0)?.top ?: list.paddingTop
        // Reader replies create a new page object. The projection independently
        // checks owner, folder, page number and unique keys before carrying checks.
        val refreshOrigin = if (model.reading) rows.page else model.refreshSelectionOrigin(page)
        val cursor = rows.cursor
        val oldPosition = if (cursor != null && page !== rows.page) rows.items.indexOf(cursor) else -1
        val cursorAnchor = if (oldPosition >= 0)
            rows.projection.scrollAnchorAt(oldPosition, page, refreshOrigin) else null
        val anchor = if (first > 0 || offset < list.paddingTop)
            rows.projection.scrollAnchorAt(first - oldDraftCount, page, refreshOrigin) else null
        if (rows.projection.update(page, model.filter, labels, rows.selection,
                orderKey = Triple(mailSettings.pageOrder to hidden, drafts.visible, drafts.localOnly === page),
                refreshOrigin = refreshOrigin,
                order = { entries ->
                    val visible = when {
                        drafts.localOnly === page -> emptyList()
                        hidden.isEmpty() && drafts.visible.isEmpty() -> entries
                        // Measured small input: preserve the original direct
                        // scan for 0–2 drafts, avoiding any indexing/callback cost.
                        else -> if (drafts.visible.size <= 2) entries.filterNot { row ->
                            (hidden.isNotEmpty() && (row.optInt("accountIndex", -1) to row.optString("key")) in hidden) ||
                                drafts.visible.any { entry -> entry.mirrors(page, row) }
                        } else smallthingz.ui.email.filterDraftMirrors(page, entries, drafts.visible,
                            hidden = { row -> hidden.isNotEmpty() && (row.optInt("accountIndex", -1) to row.optString("key")) in hidden },
                            ownerFor = { record -> UnifiedMailboxRoute.owner(record) },
                            folderKey = UnifiedMailboxRoute::folderKey)
                    }
                    orderMailPage(visible, mailSettings.pageOrder)
                })) {
            rows.page = page
            val retainedCursor = cursorAnchor?.let(rows.projection::resolveScrollAnchor)?.let(rows.items::get)
                ?: cursor?.takeIf { it in rows.items }
            rows.cursor = if (model.reading && !rows.arrowQueued && !(model.navigationWaiting && retainedCursor != null))
                model.readerRow(rows.items) else retainedCursor
            rows.notifyDataSetChanged()
            anchor?.let(rows.projection::resolveScrollAnchor)?.let { pos ->
                val position = pos + drafts.visible.size
                if (position != first) list.setSelectionFromTop(position, offset - list.paddingTop)
            }
        }
    }

    private fun updateSearchEmptyState() {
        if (inPage) return
        val page = model.page.value
        val mailbox = drafts.localOnly === page || page.optBoolean("unified") ||
            page.optJSONArray("folders")?.optJSONObject(page.optInt("folder", -1)) != null
        val reading = model.reading && page.optJSONArray("rows")?.optJSONObject(page.optInt("selected", -1)) != null
        if (mailbox) updateMailboxEmptyState(reading)
    }

    private var mailboxEmptyAction: NativeMaterialButtonView? = null

    private fun resetEmptyState() {
        mailboxEmptyAction?.close()
        mailboxEmptyAction = null
        empty.removeAllViews()
    }

    private fun updateMailboxEmptyState(reading: Boolean) {
        if (motion.revealing(empty)) return
        val message = rows.projection.emptyMessage(model.filter)
        if (reading || message == null || drafts.visible.isNotEmpty()) {
            empty.isVisible = false
            return
        }
        empty.isVisible = true
        val filtered = model.filter.isNotBlank()
        val label = when {
            filtered -> "Clear search"
            canRefreshMailbox() -> "Refresh"
            else -> null
        }
        val existing = empty.getChildAt(1) as? NativeText
        if (existing?.text?.toString() == message && mailboxEmptyAction?.contentDescription == label) return
        resetEmptyState()
        empty.addView(ImageView(this).apply {
            setImageResource(if (filtered) R.drawable.ic_search else R.drawable.ic_email)
            imageTintList = android.content.res.ColorStateList.valueOf(palette.onSurfaceVariant)
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        }, LinearLayout.LayoutParams(dp(32), dp(32)))
        empty.addView(NativeText(this, palette.pageControls, NativeTextStyle(18f, 24f)).apply {
            text = message
            gravity = Gravity.CENTER
            accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
            if (!filtered) ViewCompat.addAccessibilityAction(this, "Refresh messages") { _, _ ->
                if (canRefreshMailbox()) { refresh(); true } else false
            }
        }, LinearLayout.LayoutParams(-2, -2).apply { topMargin = dp(6) })
        if (label != null) {
            val style = appearance.buttons.text
            val recipe = style.copy(surface = style.surface.copy(minimumHeightDp = 48))
            val action = NativeMaterialButtonView(this, recipe, windowTheme.textDensity, windowTheme.sharedFontResolver) {
                if (filtered) search.setQuery("", false) else refresh()
            }
            action.bind(label, true, palette.buttonPalette)
            mailboxEmptyAction = action
            action.contentDescription = label
            empty.addView(action, LinearLayout.LayoutParams(-2, -2))
        }
    }

    private var pageBack: (() -> Unit)? = null
    private var releasePage: (() -> Unit)? = null
    private var pageScroll: View? = null
    private var pageMessage: JSONObject? = null
    internal val inPage get() = pageBack != null

    internal fun showPage(
        title: String, body: View, route: String = "", onBack: () -> Unit = ::mailbox,
        action: String? = null, submit: (() -> Unit)? = null, selfScrolling: Boolean = false,
        message: JSONObject? = null, cleanup: () -> Unit = {},
    ) {
        back.retirePreview()
        val previousOffset = motion.leave(model.route, pageScroll, route)
        clearPage()
        model.route = route
        pageBack = onBack
        pageMessage = message
        releasePage = cleanup
        choices?.close()
        choices = null
        drawer.close()
        drawer.bind(null, null)
        toolbar.collapseActionView()
        searchMenuPage = null
        toolbar.setMailboxActions()
        toolbar.menu.clear()
        toolbar.setHeadingView(null)
        toolbar.setHeading(title)
        toolbar.setNavigationIcon(glyph(Glyph.ArrowBack))
        toolbar.navigationContentDescription = "Back"
        toolbar.setNavigationOnClickListener { back.handleOnBackPressed() }
        if (action == "Send") toolbar.menu.add(0, R.drawable.ic_attachment, 0, "Attach file").apply {
            setIcon(R.drawable.ic_attachment)
            setShowAsAction(android.view.MenuItem.SHOW_AS_ACTION_ALWAYS)
            setOnMenuItemClickListener { if (editor != null) pickFile(); true }
        }
        if (action != null && submit != null) toolbar.menu.add(action).apply {
            if (action == "Send") setIcon(MailUi.drawable.ic_send) else setIcon(glyph(Glyph.Check))
            setShowAsAction(android.view.MenuItem.SHOW_AS_ACTION_ALWAYS)
            setOnMenuItemClickListener {
                if (route == "profile" || route == "auto-refresh" ||
                    !model.busy.value && (!model.localDraftBusy.value || action == "Send" && model.autosaving)) submit()
                else notice("Another mail operation is in progress. This action was not sent.")
                true
            }
        }
        back.isEnabled = true
        mailboxGesture.cancelPull()
        list.isVisible = false
        empty.isVisible = false
        setComposeVisible(false)
        web?.isVisible = false
        val spacing = appearance.settingsSelectors.retentionSection
        val inset = dp(spacing.sideInsetDp)
        val scroll = if (selfScrolling) body else ScrollView(this).apply {
            isVerticalScrollBarEnabled = false
            clipToPadding = false
            setPadding(inset, dp(spacing.stackedGapDp), inset, dp(24))
            addView(body, -1, -2)
            accessibilityPaneTitle = title
        }
        pageScroll = scroll
        scroll.background = appearance.backdrops.pageBackground(palette)
        content.addView(scroll, -1, -1)
        if (previousOffset != null) scroll.doOnLayout { it.scrollTo(0, previousOffset) }
        motion.enter(scroll, previousOffset != null)
    }

    private fun clearPage() {
        pageBack = null
        pageMessage = null
        pageScroll?.let { it.animate().cancel(); it.translationX = 0f; content.removeView(it) }
        pageScroll = null
        releasePage?.invoke()
        releasePage = null
    }

    private fun openPendingLink() {
        val link = model.readyLink.value ?: return
        if (lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED) &&
            !inPage && editor == null && !isFinishing && !isDestroyed)
            model.takeMailto(link)?.let { editor = Composer(this, it) }
    }

    internal fun mailbox() {
        val returning = inPage
        back.retirePreview()
        motion.clear()
        clearPage()
        model.route = ""
        ViewCompat.getWindowInsetsController(root)?.hide(WindowInsetsCompat.Type.ime())
        render()
        if (returning) motion.enter(web?.takeIf { model.reading } ?: mailboxGesture, true)
        model.resumeMailbox()
        openPendingLink()
    }

    internal fun applyPresentationSettings(previous: MailPresentation, current: MailPresentation) {
        if (previous.rows != current.rows) {
            // All native row views are still recycled by their exact recipe;
            // preserve the list owner, selection and visible anchor instead
            // of replacing the adapter for a changed preview or swipe policy.
            val first = list.firstVisiblePosition
            val top = list.getChildAt(0)?.top
            rows.notifyDataSetChanged()
            if (top != null && first in 0 until rows.count)
                list.setSelectionFromTop(first, top - list.paddingTop)
        }
        if (previous.fontPercent != current.fontPercent)
            web?.applyMessageTextSize(current.fontPercent)
    }

    private fun admitReaderAction(page: JSONObject, row: JSONObject): Boolean {
        if (!inPage && editor == null && model.reading && web?.ownsActions(page) == true &&
            MessageListProjection.admitsReaderAction(page, model.page.value, row)) return true
        notice("Message changed. Choose the message again.")
        return false
    }

    private fun canTrash(page: JSONObject) = if (page.optBoolean("unified"))
        UnifiedFolders.current(page) != "trash" else page.optBoolean("trash")

    internal fun captureTransferReader(): TransferReader? {
        val source = model.listPage()
        if (source !== rows.page) refreshListProjection()
        val visible = rows.items.toList()
        return TransferReader(source, visible, model.readerRow(visible) ?: return null)
    }

    internal fun afterTransfer(reader: TransferReader?) {
        rows.selection.clear()
        if (reader != null && reader.source === model.listPage()) {
            val next = reader.next(model.hiddenFor(reader.source))
            if (next != null) {
                rows.leaveReader()
                rows.cursor = next
                if (next !== reader.current || reader.source.optBoolean("unified"))
                    model.openRow(reader.source, next)
                render()
                return
            }
        }
        rows.leaveReader()
        model.leaveReader()
        render()
    }

    private fun render() {
        updateSignInStatus()
        if (inPage) return
        val page = model.page.value
        val folders = page.optJSONArray("folders")?.objects().orEmpty()
        val folder = folders.getOrNull(page.optInt("folder", -1))
        val unified = page.optBoolean("unified")
        val mailbox = unified || folder != null || drafts.localOnly === page
        val row = page.optJSONArray("rows")?.optJSONObject(page.optInt("selected",-1))
        val reading = model.reading && row != null
        if (reading && openingPanel != null) showOpening(null)
        // Cache and live replies can replace the page during a Back gesture.
        // Resolve once per render, never in the per-frame progress callback.
        readerBackOwner = if (reading) CachedMailNavigation.reader(page, page.getInt("selected"))
            ?.let { Triple(it.owner, it.folder, it.key) } ?: page else null
        if (!reading || rows.selection.isNotEmpty() || rows.cursor != null) refreshListProjection()
        val selecting = !reading && rows.selection.isNotEmpty()
        back.isEnabled = model.openingRow.value != null || reading || selecting || model.searching || drafts.localOnly === page
        if (reading || !mailbox) toolbar.setMailboxActions()
        val previousSearchPage = searchMenuPage?.get()
        val previousSearchItem = toolbar.menu.findItem(99)
        val retainedSearch = previousSearchItem?.takeIf { item ->
            mailbox && !reading && !selecting && model.searching && item.isActionViewExpanded &&
                item.actionView === search && previousSearchPage != null &&
                (previousSearchPage === page || model.refreshSelectionOrigin(page) === previousSearchPage)
        }
        if (retainedSearch != null) {
            // Menu.clear collapses the framework action view and destroys its
            // query even when the exact mailbox did not change. Retain only
            // this local search owner; every page-bound command is rebuilt.
            for (index in toolbar.menu.size() - 1 downTo 0) {
                val item = toolbar.menu.getItem(index)
                if (item !== retainedSearch) toolbar.menu.removeItem(item.itemId)
            }
        } else {
            // Retire a real old owner through its ordinary collapse listener;
            // Menu.clear alone bypasses it and can reopen an empty search.
            if (previousSearchItem?.isActionViewExpanded == true) previousSearchItem.collapseActionView()
            searchMenuPage = null
            toolbar.menu.clear()
        }
        if (reading || selecting || !mailbox) drawer.bind(null, null)
        toolbar.setHeadingView(if (reading) reader().senderHeading else null)
        if (drafts.localOnly === page) toolbar.setHeading(if (unified) "Unified Drafts" else "Drafts")
        else if (unified) toolbar.setHeading("Unified " + (folder?.label("name") ?: "Inbox"))
        else toolbar.setHeading(folder?.label("name") ?: "MyMail", model.activeUser.takeIf { folder != null })
        var actionId = 100
        toolbar.navigationIcon = null
        val primaryActions = mutableListOf<Int>()
        fun action(title: String, symbol: Glyph? = null, icon: Int = 0, primary: Boolean = false,
                   readerTarget: Boolean = reading, handler: () -> Unit) {
            toolbar.menu.add(0, when (title) { "Settings" -> MailUi.id.home_settings; "Select all" -> MailUi.id.select_all; else -> actionId++ }, 0, title).apply {
                if (primary) primaryActions.add(itemId)
                if (symbol != null) { setIcon(glyph(symbol)); setShowAsAction(android.view.MenuItem.SHOW_AS_ACTION_IF_ROOM) }
                if (icon != 0) setIcon(icon)
                // The model owns request admission, deferred navigation and
                // explicit conflicts. Do not globally block independent UI.
                setOnMenuItemClickListener {
                    if (!readerTarget || row != null && admitReaderAction(page, row)) handler()
                    true
                }
            }
        }
        fun destinations(actions: MailActions) {
            val options = actions.destinations
            if (options.available) {
                action("Move to", Glyph.Folder) { actions.move() }
                action("Copy to", Glyph.ContentCopy) { actions.move(copy = true) }
            }
            options.archive?.let { action("Archive", icon = R.drawable.ic_archive, primary = selecting) { actions.batch("move", it, "Archive") } }
            options.spam?.let { action("Move to spam", icon = R.drawable.ic_report) { actions.batch("move", it, "Spam") } }
        }
        if (selecting) {
            val entries = page.getJSONArray("rows").objects().filter { it.getInt("id") in rows.selection }
            val actions = MailActions(this, page, entries)
            toolbar.setHeading(entries.size.toString())
            toolbar.setNavigationIcon(glyph(Glyph.Close))
            toolbar.navigationContentDescription = "Clear selection"
            toolbar.setNavigationOnClickListener { rows.clearSelection() }
            val allRead = entries.all { it.optBoolean("read") }
            val allStarred = entries.all { it.optBoolean("star") }
            action(if (allRead) "Mark unread" else "Mark read", if (allRead) Glyph.VisibilityOff else Glyph.Visibility) {
                actions.batch(if (allRead) "unread" else "read")
            }
            if (canTrash(page)) action("Trash", Glyph.Delete, primary = true) { actions.trash() }
            destinations(actions)
            action(if (allStarred) "Remove stars" else "Star", icon = if (allStarred) R.drawable.ic_star_border else R.drawable.ic_star) { actions.batch(if (allStarred) "unstar" else "star") }
            action("Select all", Glyph.SelectAll) {
                rows.items.mapTo(rows.selection) { it.getInt("id") }
                render()
            }
            if (unified) {
                val accounts = entries.map { it.getInt("accountIndex") }.toSet()
                if (rows.items.any { it.getInt("accountIndex") !in accounts }) {
                    action("Select account messages", icon = R.drawable.ic_done_all) {
                        rows.items.filter { it.getInt("accountIndex") in accounts }.mapTo(rows.selection) { it.getInt("id") }
                        render()
                    }
                }
            }
            toolbar.setSelectionActions(primaryActions)
        } else if (reading) {
            toolbar.setNavigationIcon(glyph(Glyph.ArrowBack))
            toolbar.navigationContentDescription = "Back"
            toolbar.setNavigationOnClickListener { back.handleOnBackPressed() }
            val actions = MailActions(this, page, listOf(row))
            ProviderDraft.capture(page)?.let { source ->
                action("Edit a copy", icon = R.drawable.ic_drafts) {
                    editDraftCopy(page, source)
                }
            }
            destinations(actions)
            val starred = row.optBoolean("star")
            action(if (starred) "Remove star" else "Star", icon = if (starred) R.drawable.ic_star_border else R.drawable.ic_star) {
                model.send("star", row.getInt("id"))
            }
            if (rows.selection.isNotEmpty() && canTrash(model.listPage())) {
                action("Trash ${rows.selection.size} selected", Glyph.Delete, primary = true, readerTarget = false) {
                    if (rows.selection.isNotEmpty()) rows.trashChecked()
                }
            } else if (page.optBoolean("trash")) action("Trash", Glyph.Delete, primary = true) { actions.trash() }
            if (page.optJSONArray("files")?.length() ?: 0 > 0) {
                toolbar.menu.add(0, actionId++, 0, "Attachments").apply {
                    setIcon(R.drawable.ic_attachment)
                    setShowAsAction(android.view.MenuItem.SHOW_AS_ACTION_IF_ROOM)
                    setOnMenuItemClickListener { if (admitReaderAction(page, row)) attachments(page); true }
                }
            }
            action(if (row.optBoolean("read")) "Mark unread" else "Mark read",
                icon = if (row.optBoolean("read")) R.drawable.ic_markunread else R.drawable.ic_drafts) {
                model.send("seen", row.getInt("id"))
            }
            val images = toolbar.menu.add(0, actionId++, 0, "Load images").apply {
                    setIcon(R.drawable.ic_image)
                isVisible = false
                setOnMenuItemClickListener { if (admitReaderAction(page, row)) reader().images(); true }
            }
            page.optJSONObject("original")?.let { original ->
                action("Save as .eml", Glyph.Save) { documents.save(page, original) }
            }
            val format = if (page.originalSourceId() != null && (page.label("rich").isNotEmpty() || page.optBoolean("responsive"))) {
                toolbar.menu.add(0, actionId++, 0, "Show plain text").apply {
                    setIcon(R.drawable.ic_description)
                    setOnMenuItemClickListener { if (admitReaderAction(page, row)) reader().toggleFormat(); true }
                }
            } else null
            if (page.originalSourceId() != null) action("Show headers", Glyph.Info) { showMessageHeaders(page) }
            action("Print", icon = R.drawable.ic_print) { reader().printAdmission(page)?.let { printMessage(page, it) } }
            toolbar.setSelectionActions(primaryActions)
            reader().display(page, images, format)
            reader().senderHeading.bindChecks(rows.selection.size, rows.selection.isNotEmpty() &&
                model.readerRow(rows.items)?.optInt("id", -1) in rows.selection)
        } else {
            if (mailbox) {
                toolbar.setNavigationIcon(R.drawable.ic_menu)
                toolbar.navigationContentDescription = "Accounts"
                toolbar.setNavigationOnClickListener { accounts() }
                if (retainedSearch == null) toolbar.menu.add(0, 99, 0, "Search").apply {
                    setIcon(R.drawable.ic_search)
                    setShowAsAction(android.view.MenuItem.SHOW_AS_ACTION_IF_ROOM or android.view.MenuItem.SHOW_AS_ACTION_COLLAPSE_ACTION_VIEW)
                    actionView = search
                    setOnActionExpandListener(object : android.view.MenuItem.OnActionExpandListener {
                        override fun onMenuItemActionExpand(item: android.view.MenuItem): Boolean {
                            if (inPage || toolbar.menu.findItem(99) !== item) return false
                            back.isEnabled = true
                            model.searching = true
                            setComposeVisible(false)
                            return true
                        }
                        override fun onMenuItemActionCollapse(item: android.view.MenuItem): Boolean {
                            model.searching = false
                            if (!inPage) {
                                back.isEnabled = model.reading || rows.selection.isNotEmpty() || drafts.localOnly === model.page.value
                                if (searchMenuPage?.get() === model.page.value && !model.reading &&
                                    rows.selection.isEmpty() && editor == null) setComposeVisible(!authorizing)
                            }
                            return true
                        }
                    })
                }
                if (searchMenuPage?.get() !== page) searchMenuPage = java.lang.ref.WeakReference(page)
                val pageSortId = actionId++
                toolbar.menu.add(0, pageSortId, 0, "Sort by").apply {
                    setIcon(MailUi.drawable.ic_filter_list)
                    setShowAsAction(android.view.MenuItem.SHOW_AS_ACTION_IF_ROOM)
                    setOnMenuItemClickListener {
                        val orders = MailPageOrder.entries
                        val anchor = toolbar.findViewById<View>(pageSortId) ?: toolbar
                        choose("Sort by", orders.map { it.title }, anchor, mailSettings.pageOrder.ordinal) { index ->
                            if (!inPage && !model.reading && rows.selection.isEmpty()) {
                                mailSettings.set("pageOrder", orders[index].ordinal)
                                refreshListProjection()
                                updateSearchEmptyState()
                                list.setSelection(0)
                            }
                        }
                        true
                    }
                }
                toolbar.setMailboxActions(searchId = 99, sortId = pageSortId, settingsId = MailUi.id.home_settings)
                val hidden = if (unified || model.activeHost.isEmpty()) emptySet()
                    else model.hiddenFolders(model.activeHost, model.activeUser)
                val visible = folders.indices.filter { UnifiedFolders.visible(folders[it], hidden) }
                val providerDrafts = draftFolder(page) ?: -1
                val names = visible.map { folders[it].label("name") }.toMutableList()
                if (providerDrafts !in visible && (unified || page.has("draftOwner"))) names.add("Drafts")
                val selected = if (drafts.localOnly === page) {
                    if (providerDrafts in visible) visible.indexOf(providerDrafts) else names.lastIndex
                } else visible.indexOf(page.optInt("folder", -1))
                val shortcuts = mutableMapOf<Int, () -> Unit>()
                fun shortcut(label: String, action: () -> Unit) {
                    shortcuts[names.size] = action
                    names += label
                }
                val stars = rows.items.filter { it.optBoolean("star") }
                if (stars.isNotEmpty() && visible.none {
                    folders[it].optString("unifiedFolder") == "starred" || folders[it].label("name").equals("Starred", true)
                })
                    shortcut("Starred on page (${stars.size})") {
                        choose("Starred", stars.map { it.label("subject").ifBlank { "(No subject)" } }) {
                            if (model.page.value === page) model.openRow(page, stars[it])
                        }
                    }
                if (page.optBoolean("newer")) shortcut("Newer") { model.send("newer") }
                if (page.optBoolean("older")) shortcut("Older") { model.send("older") }
                val chooseFolder: () -> Unit = {
                    if (!drawer.admitsFolderPage(page, model.page.value) || inPage || model.reading || rows.selection.isNotEmpty()) {
                        notice("Mailbox changed. Open the folder list again.")
                    } else drawer.folders(page, names, selected,
                        { visible.getOrNull(it)?.let { i -> folders[i].optInt("unread") } ?: 0 }) { position ->
                        if (!drawer.admitsFolderPage(page, model.page.value) || inPage || model.reading ||
                            rows.selection.isNotEmpty() || position !in names.indices) {
                            notice("Mailbox changed. Open the folder list again.")
                            return@folders
                        }
                        shortcuts[position]?.let { it(); return@folders }
                        list.setSelection(0)
                        val index = visible.getOrNull(position)
                        // A local draft remains accessible even if this provider has
                        // no Drafts folder or its first download fails offline.
                        drafts.localOnly = page.takeIf { index == null ||
                            index == providerDrafts && index != page.optInt("folder", -1) }
                        model.filter = ""
                        render()
                        if (index != null && index != page.optInt("folder", -1)) {
                            if (unified) model.unifiedFolder(page, index) else model.send("folder", index)
                        }
                    }
                }
                val folderAction = chooseFolder.takeIf { names.size > 1 || selected == -1 && names.isNotEmpty() }
                if (unified) drawer.bind("Unified inbox", folderAction, page)
                else drawer.bind(model.activeUser, folderAction, page,
                    "${model.activeUser} · ${model.activeHost}")
            }
            if (!authorizing) action("Settings", Glyph.Settings) { settings() }
            if (search.query.toString() != model.filter) search.setQuery(model.filter, false)
        }
        val wasReading = web?.isVisible == true
        if (reading != wasReading) {
            back.retirePreview()
            motion.reset()
            if (reading) motion.enter(reader(), false) else {
                web?.clear()
                motion.enter(mailboxGesture, true)
            }
        }
        web?.isVisible = reading
        if (!motion.revealing(list)) list.isVisible = !reading && mailbox
        if (model.searching && !selecting && !reading)
            toolbar.menu.findItem(99)?.takeUnless { it.isActionViewExpanded }?.expandActionView()
        val restoring = !mailbox && model.busy.value && !authorizing
        setComposeVisible(mailbox && model.localVaultChecked.value && model.vaultUnavailable.value == null && !authorizing && !reading && !selecting && !model.searching)
        if (mailbox) updateMailboxEmptyState(reading)
        else {
            empty.isVisible = !restoring && !reading
            if (empty.isVisible) {
                resetEmptyState()
                empty.addView(ImageView(this).apply { setImageResource(R.drawable.ic_email_launcher_foreground)
                    setBackgroundResource(R.drawable.email_launcher_plate) }, dp(84), dp(84))
                val locked = model.vaultUnavailable.value
                if (locked != null) {
                    empty.addView(NativeText(this, palette.pageControls, NativeTextStyle(14f, 20f)).apply {
                        text = locked.notice
                        gravity = Gravity.CENTER
                    }, LinearLayout.LayoutParams(-1, -2).apply {
                        topMargin = dp(12); marginStart = dp(24); marginEnd = dp(24)
                    })
                }
                if (!model.localVaultChecked.value) {
                    empty.addView(smallthingz.ui.components.nativeActionSpinner(this, palette.primary).apply {
                        contentDescription = "Checking saved accounts"
                    }, LinearLayout.LayoutParams(dp(24), dp(24)).apply { topMargin = dp(12) })
                } else if (!authorizing && locked != VaultFailure.COMMIT_UNCERTAIN) {
                    val actionLabel = if (locked != null) "Restore backup" else if (model.accounts.value.isEmpty()) "Add account" else "Choose account"
                    // The shared standalone native button exposes this exact
                    // current action name, role and click; never label a
                    // recovery control as an Add account left over from startup.
                    connect.contentDescription = actionLabel
                    connect.bind(actionLabel, true, palette.buttonPalette)
                    empty.addView(connect, LinearLayout.LayoutParams(-2, -2).apply { topMargin = dp(16) })
                }
                if (!authorizing && page.has("draftOwner")) {
                    empty.addView(smallthingz.ui.components.NativeSettingsRow(this, palette.settingsControls).apply {
                        bind("Drafts", icon = getDrawable(R.drawable.ic_drafts)) {
                            if (model.page.value === page) {
                                drafts.localOnly = page
                                render()
                            }
                        }
                    })
                }
            }
        }
    }

    internal fun reply(page: JSONObject, anchor: View = toolbar) {
        if (model.page.value !== page) return
        val all = page.optJSONObject("replyAllFields")
        val direct = page.getJSONObject("replyFields")
        if (all == null) editor = Composer(this, direct)
        else choose("Reply", listOf("Reply to sender", "Reply all"), anchor) { index ->
            if (model.page.value === page) editor = Composer(this, if (index == 0) direct else all)
        }
    }

    internal fun attachments(page: JSONObject) = documents.show(page)

    internal fun adjacentMessage(delta: Int): JSONObject? {
        if (inPage || editor != null || !model.reading || delta !in listOf(-1, 1)) return null
        if (rows.page !== model.listPage()) refreshListProjection()
        return rows.neighbor(delta)
    }

    internal fun stepMessage(delta: Int) {
        if (!model.reading || inPage || editor != null) return
        refreshListProjection()
        rows.step(delta)
    }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        if (event.hasNoModifiers() && !inPage && editor == null && !authorizing && !model.searching &&
            !drawer.isShowing && !toolbar.hasFocus() && currentFocus?.onCheckIsTextEditor() != true &&
            (list.isShown || model.reading)) {
            val delta = when (event.keyCode) {
                KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_DPAD_LEFT -> -1
                KeyEvent.KEYCODE_DPAD_DOWN, KeyEvent.KEYCODE_DPAD_RIGHT -> 1
                KeyEvent.KEYCODE_SPACE, KeyEvent.KEYCODE_FORWARD_DEL, KeyEvent.KEYCODE_DEL -> 0
                else -> return super.dispatchKeyEvent(event)
            }
            if (event.action == KeyEvent.ACTION_DOWN && (delta != 0 || event.repeatCount == 0)) {
                refreshListProjection()
                when {
                    delta != 0 -> rows.step(delta)
                    model.reading && (event.keyCode == KeyEvent.KEYCODE_SPACE || rows.selection.isEmpty()) &&
                        web?.ownsActions(model.page.value) != true -> return true
                    event.keyCode == KeyEvent.KEYCODE_SPACE -> rows.checkCursor()
                    else -> rows.trashChecked()
                }
            }
            return true
        }
        return super.dispatchKeyEvent(event)
    }

    private fun reader() = web ?: MessageReader(this).also {
        it.isVisible = false
        it.background = appearance.backdrops.pageBackground(palette)
        content.addView(it)
        web = it
    }

    private var choices: MailChoiceDropdown? = null
    internal fun choose(title: String, names: List<String>, anchor: View = toolbar,
                        selected: Int = -1, onPick: (Int) -> Unit) {
        if (names.isEmpty()) return
        choices?.close()
        val control = MailChoiceDropdown(anchor, controls)
        choices = control
        control.show(DropdownContent(title, selected, names.indices.toList()) { names[it] },
            NativeDropdownChoicePresentation(minimumWidthDp = 220),
            showSelectionMark = selected in names.indices, keepOrder = true,
            onTerminal = { if (choices === control) choices = null }, onSelected = onPick)
    }

    private fun canRefreshMailbox(): Boolean {
        val page = model.page.value
        return !inPage && editor == null && !model.reading && !model.searching &&
            !authorizing && !model.signInInProgress &&
            (page.optBoolean("unified") || page.optJSONArray("folders")?.optJSONObject(page.optInt("folder", -1)) != null)
    }

    internal fun scheduleAutoRefresh() = model.scheduleAutoRefresh()

    internal fun refresh() {
        if (!canRefreshMailbox()) return
        model.requestRefresh()
    }

    internal fun accounts() {
        val labels = model.accounts.value.toList()
        if (labels.isEmpty()) return addAccount()
        val page = model.page.value
        val unified = page.optBoolean("unified")
        val selected = if (unified) {
            if (UnifiedFolders.current(page) == UnifiedFolders.INBOX) labels.size else -1
        } else labels.indexOf("${model.activeUser} · ${model.activeHost}")
        fun valid() = model.accounts.value == labels
        drawer.accounts(labels, selected, counts = { index ->
            if (!valid()) MailAccountCounts() else model.countsForAccount(index).let {
                MailAccountCounts(it.unread, it.starred, it.observedAtMillis)
            }
        },
            add = { if (valid()) addAccount() },
            unified = { if (valid()) { list.setSelection(0); model.unified() } },
            select = { if (valid()) { list.setSelection(0); model.signIn(it) } })
    }

    private inner class Messages : BaseAdapter() {
        val projection = MessageListProjection()
        val items get() = projection.items
        var page: JSONObject? = null
        var cursor: JSONObject? = null

        private var pendingArrow: Runnable? = null
        val arrowQueued get() = pendingArrow != null

        fun leaveReader() {
            pendingArrow?.let(root::removeCallbacks)
            pendingArrow = null
            cursor = null
            list.clearChoices()
            list.isPressed = false
        }

        private fun open(row: JSONObject, arrow: Boolean = false) {
            val view = page ?: return
            pendingArrow?.let(root::removeCallbacks)
            pendingArrow = null
            cursor = row
            notifyDataSetChanged()
            if (!arrow) return model.openRow(view, row)
            // Advance synchronously. Coalesce key repeats arriving in the same
            // frame, before the first network or cache reply can move the cursor.
            val task = Runnable {
                pendingArrow = null
                // A reply may have replaced the page during this frame.
                // Projection only retains a cursor with the same unique mailbox key.
                val target = cursor ?: return@Runnable
                val current = page ?: return@Runnable
                if (!inPage && editor == null && !model.searching && !isDestroyed && target in items)
                    model.openRow(current, target)
            }
            pendingArrow = task
            root.postOnAnimation(task)
        }

        fun neighbor(delta: Int): JSONObject? {
            val start = cursor ?: if (model.reading) model.readerRow(items) ?: return null else null
            val index = if (start == null) (list.firstVisiblePosition - drafts.visible.size).coerceAtLeast(0)
                else items.indexOf(start).takeIf { it >= 0 }?.plus(delta) ?: return null
            return items.getOrNull(index)
        }

        fun step(delta: Int) {
            val row = neighbor(delta) ?: return
            val position = items.indexOf(row) + drafts.visible.size
            if (position !in list.firstVisiblePosition..list.lastVisiblePosition) list.setSelection(position)
            open(row, arrow = true)
        }

        fun checkCursor() {
            val row = if (model.reading) cursor ?: model.readerRow(items) else cursor ?: items.getOrNull(list.firstVisiblePosition - drafts.visible.size)
            if (row == null) return
            cursor = row
            toggle(row.getInt("id"))
        }

        fun trashChecked() {
            val view = page ?: return
            val entries = if (selection.isNotEmpty()) items.filter { it.getInt("id") in selection }
                else listOfNotNull(cursor ?: if (model.reading) model.readerRow(items) else null)
            if (entries.isEmpty() || selection.isNotEmpty() && entries.size != selection.size) return
            if (!canTrash(view)) return notice("No Trash folder available.")
            MailActions(this@MainActivity, view, entries).trash()
        }
        val selection: MutableSet<Int> = linkedSetOf()
        fun clearSelection() {
            if (selection.isEmpty()) return
            selection.clear()
            render()
        }
        private fun toggle(id: Int) {
            if (page !== model.listPage() || items.none { it.optInt("id", -1) == id }) return
            if (!selection.add(id)) selection.remove(id)
            render()
        }
        private fun timestamp(millis: Long): String {
            val time = java.time.Instant.ofEpochMilli(millis).atZone(java.time.ZoneId.systemDefault()).toLocalDate()
            val flags = when (java.time.temporal.ChronoUnit.DAYS.between(time, java.time.LocalDate.now())) {
                0L -> DateUtils.FORMAT_SHOW_TIME
                in 1L..6L -> DateUtils.FORMAT_SHOW_WEEKDAY or DateUtils.FORMAT_ABBREV_WEEKDAY
                else -> DateUtils.FORMAT_SHOW_DATE or DateUtils.FORMAT_ABBREV_MONTH
            }
            return DateUtils.formatDateTime(this@MainActivity, millis, flags)
        }
        override fun getCount() = items.size + drafts.visible.size
        override fun getItem(position: Int) = drafts.visible.getOrNull(position)?.item ?: items[position - drafts.visible.size]
        override fun getItemId(position: Int) = if (position < drafts.visible.size) -1L - position else getItem(position).getLong("id")
        override fun getViewTypeCount() = 2
        override fun getItemViewType(position: Int) = if (position < drafts.visible.size) 1 else 0
        private val backgrounds by lazy {
            resources.getIntArray(if (dark) MailUi.array.contact_picture_fallback_background_colors_dark
                else MailUi.array.contact_picture_fallback_background_colors_light)
        }
        override fun getView(position: Int, convert: View?, parent: ViewGroup): View {
            val unified = page?.optBoolean("unified") == true
            val local = drafts.visible.getOrNull(position)
            if (local != null) {
                val origin = checkNotNull(page)
                val view = convert as? smallthingz.ui.components.NativeSettingsRow
                    ?: smallthingz.ui.components.NativeSettingsRow(this@MainActivity, palette.settingsControls)
                local.bind(this@MainActivity, view, unified) {
                    if (!inPage && editor == null && selection.isEmpty() && origin === model.page.value &&
                        local in drafts.visible) model.openSavedDraft(origin, local)
                }
                return view
            }
            fun swipe(action: Int): ((Int) -> Unit)? = when (action) {
                1 -> { id -> model.send("seen", id) }
                2 -> ::toggle
                3 -> { id -> model.send("star", id) }
                4 -> { id ->
                    val page = model.page.value
                    val entry = page.optJSONArray("rows")?.optJSONObject(id)
                    if (entry != null && canTrash(page))
                        MailActions(this@MainActivity, page, listOf(entry)).trash()
                    else notice("No Trash folder available.")
                }
                else -> null
            }
            val prefs = mailSettings
            val recipe = prefs.rowPresentation()
            val row = (convert as? NativeMessageItemView)?.takeIf { it.unified == unified && it.tag == recipe } ?: NativeMessageItemView(
                this@MainActivity, palette, backgrounds,
                onOpen = { id -> items.firstOrNull { it.optInt("id", -1) == id }?.let(::open) },
                onSelect = ::toggle,
                onStar = { model.send("star", it) },
                onSeen = { model.send("seen", it) },
                showAvatar = true, senderFirst = prefs.senderAboveSubject,
                previewLines = recipe.previewLines, swipe = recipe.swipe, unified = unified,
                swipeLeft = swipe(recipe.left), swipeRight = swipe(recipe.right),
            ).also { it.tag = recipe }
            val messagePosition = position - drafts.visible.size
            val item = items[messagePosition]
            val binding = projection.actionBindingAt(messagePosition, item)
            val message = NativeMessageItemView.Message(
                item.getInt("id"), item.label("subject"),
                if (recipe.names) item.label("sender") else item.label("address").ifBlank { item.label("sender") },
                item.label("address"),
                item.label("preview"), item.optBoolean("read"), item.optBoolean("star"),
                active = false, answered = item.optBoolean("answered"), forwarded = item.optBoolean("forwarded"),
                attachments = item.optBoolean("attachments"), threadCount = item.optInt("threadCount"),
                account = accountLabel(item),
            )
            row.bind(message, message.id in selection, if (item.isNull("date")) "" else timestamp(item.getLong("date")),
                binding) { id ->
                val admitted = !inPage && editor == null && !model.reading &&
                    projection.admitsAction(binding, model.page.value, id)
                if (!admitted) notice("Message changed. Choose the message again.")
                admitted
            }
            return row
        }
    }

    override fun onResume() {
        super.onResume()
        model.initialCredentialForegroundResume()
        app.smallthingz.mcp.provider.McpUi.attach(this)
        web?.let { reader -> reader.post { reader.scheduleResponsiveLook() } }
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        if (!hasFocus && documentsOwner.isInitialized()) documents.retireOpening()
        super.onWindowFocusChanged(hasFocus)
    }

    override fun onPause() {
        if (documentsOwner.isInitialized()) documents.retireOpening()
        back.retirePreview()
        motion.reset()
        web?.retireView()
        app.smallthingz.mcp.provider.McpUi.detach(this)
        super.onPause()
    }

    override fun onStop() {
        choices?.close()
        choices = null
        drawer.close()
        editor?.persistOnStop()
        super.onStop()
    }

    override fun onDestroy() {
        retireBridgeRequest(recoveryRequest)
        recoveryRequest = null
        retireVaultRecovery()
        if (documentPickerOwner.isInitialized()) documentPicker.close()
        motion.clear()
        clearPage()
        mailboxEmptyAction?.close()
        compose.close()
        connect.close()
        cancelSignIn?.close()
        web?.let { content.removeView(it); it.destroy() }
        super.onDestroy()
    }
}
