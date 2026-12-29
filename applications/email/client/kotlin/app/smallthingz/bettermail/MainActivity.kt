package app.smallthingz.bettermail

import smallthingz.ui.email.NativeMailToolbar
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
import androidx.activity.addCallback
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
import smallthingz.ui.components.NativeFloatingActionRecipe
import smallthingz.ui.components.NativeIndeterminateLinearProgress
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
    internal val model by viewModels<MailModel>()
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
    } }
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
            if (authorizing) model.stopPolling() else accounts()
        }
    }
    private fun startCompose(index: Int? = null) {
        if (!inPage && editor == null && !model.reading)
            model.composeFrom(index) { editor = Composer(this, it) }
    }

    private val compose by lazy {
        val buttons = appearance.buttons
        val recipe = buttons.tonal.copy(surface = buttons.largeRaisedIcon.surface)
        NativeMaterialButtonView(this, recipe, windowTheme.textDensity, windowTheme.sharedFontResolver) {
            if (model.page.value.optBoolean("unified")) {
                val labels = model.accounts.value.toList()
                val connected = labels.indices.filterNot { labels[it].endsWith(" · Sign in") }
                if (connected.isEmpty()) accounts()
                else if (connected.size == 1) startCompose(connected.single())
                else choose("Send from", connected.map { labels[it] }) { index ->
                    if (model.accounts.value == labels) startCompose(connected[index])
                }
            } else startCompose()
        }.apply {
            setLeadingIcon(glyph(Glyph.Edit, palette.onPrimaryContainer))
            contentDescription = "Compose"
        }
    }
    private val rows = Messages()
    private var web: MessageReader? = null
    private var authorizing = false
    internal var editor: Composer? = null
    private val back by lazy {
        onBackPressedDispatcher.addCallback(this, false) {
            pageBack?.let { it(); return@addCallback }
            if (model.reading) {
                if (!model.returnToUnified()) {
                    model.reading = false
                    render()
                }
                return@addCallback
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
    }
    private val documents = ReaderDocuments(this)
    private val attach = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) editor?.attach(uri)
    }
    private var credentialFilePassword: String? = null
    private fun credentialPickerResult(uri: android.net.Uri?, export: Boolean, encrypted: Boolean) {
        val passphrase = credentialFilePassword.also { credentialFilePassword = null }
        if (uri == null) return
        // The picker can outlive the Activity. Never fall back to plaintext on recreation.
        if (encrypted && passphrase.isNullOrEmpty()) {
            notice("File passphrase expired. Choose the file again.")
            return
        }
        lifecycleScope.launch {
            val password = passphrase.takeIf { encrypted }
            runCatching {
                if (export) model.exportCredentials(uri, password) else model.importCredentials(uri, password)
            }.onSuccess { notice(if (export) "Credentials exported" else "Credentials imported") }
                .onFailure { notice(if (export) "Could not export credentials" else "Could not import credentials") }
        }
    }
    private fun exportPicker(encrypted: Boolean) = registerForActivityResult(
        ActivityResultContracts.CreateDocument(if (encrypted) "application/octet-stream" else "application/json")
    ) { credentialPickerResult(it, true, encrypted) }
    private val exportCredentialsFile = exportPicker(false)
    private val importCredentialsFile = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) lifecycleScope.launch {
            val encrypted = try {
                kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                    checkNotNull(contentResolver.openInputStream(uri)).use(CredentialFileCrypto::isEncrypted)
                }
            } catch (cancelled: kotlinx.coroutines.CancellationException) { throw cancelled }
            catch (_: Exception) { return@launch notice("Could not read backup") }
            if (encrypted) encryptedCredentials(uri) else credentialPickerResult(uri, false, false)
        }
    }
    private val exportEncryptedFile = exportPicker(true)
    internal fun exportCredentials() = exportCredentialsFile.launch("bettermail-credentials.json")
    internal fun importCredentials() = importCredentialsFile.launch(arrayOf("*/*"))
    private enum class CredentialFileField { PASSPHRASE }
    internal fun encryptedCredentials(restore: Uri? = null) {
        val specs = listOf(CredentialFieldSpec(CredentialFileField.PASSPHRASE, "File passphrase", CredentialKeyboard.PASSWORD))
        var password = ""
        val form = CredentialFieldGroup(this, controls, specs) { _, text -> password = text }
        form.bind(listOf(CredentialFieldState(CredentialFileField.PASSPHRASE, "")))
        showPage(if (restore == null) "Encrypt backup" else "Unlock backup", form.view,
            action = "Continue", submit = {
                if (password.isNotEmpty()) {
                    credentialFilePassword = password
                    if (restore == null) exportEncryptedFile.launch("bettermail-credentials.bmcr")
                    else credentialPickerResult(restore, false, true)
                    mailbox()
                }
            }, cleanup = { form.close(); password = "" })
    }
    internal fun pickFile() = attach.launch(arrayOf("*/*"))

    private val centeralPermission = registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) model.synchronizeCredentialsEventually()
    }

    private val localMailPermission = registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        notice(if(granted) "Local network mail access allowed" else
            "Local network mail servers remain blocked. You can manage this permission in Android settings.")
    }
    internal fun requestLocalMailPermission() {
        if(android.os.Build.VERSION.SDK_INT<37)return
        val permission=android.Manifest.permission.ACCESS_LOCAL_NETWORK
        if(androidx.core.content.ContextCompat.checkSelfPermission(this,permission)==android.content.pm.PackageManager.PERMISSION_GRANTED){
            MailSheet(this).setTitle("Local network access")
                .setMessage("Local network mail access is allowed. Public mail servers do not need this permission. You can change it in Android settings.")
                .setNegativeButton("Close",null).setPositiveButton("Android settings"){_,_->
                    runCatching { startActivity(Intent(android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                        android.net.Uri.fromParts("package",packageName,null))) }
                }.show()
            return
        }
        MailSheet(this).setTitle("Allow local mail servers?")
            .setMessage("Only needed for mail servers on your home or office local network. Public mail services do not need it. Android will ask for local network access.")
            .setNegativeButton("Cancel",null).setPositiveButton("Continue"){_,_->
                localMailPermission.launch(permission)
            }.show()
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
        val centeralAccess = "com.smallthingz.centeral.permission.USE_PROVIDER"
        if (checkSelfPermission(centeralAccess) != android.content.pm.PackageManager.PERMISSION_GRANTED &&
            packageManager.resolveContentProvider("com.smallthingz.centeral.ipc", 0) != null) {
            centeralPermission.launch(centeralAccess)
        }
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
        content.addView(compose, NativeFloatingActionRecipe.Default.layoutParams(this))
        list.setPadding(0, 0, 0, dp(96))
        list.clipToPadding = false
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
                            if (model.synchronizePreferences()) {
                                applyPresentationSettings(before, mailSettings.presentation())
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
                launch { model.hidden.collect { if (!inPage) render() } }
                launch { model.page.collect {
                    // Projection owns exact-page replay and refresh identity checks.
                    if (it === model.page.value) render()
                } }
                launch { model.accounts.collect {
                    drawer.onAccountsChanged(model.accounts.value)
                    render()
                } }
                launch { model.accountCounts.collect { drawer.refreshAccountCounts() } }
                launch { model.localDraftBusy.collect { busy -> editor?.enable(!busy) } }
                launch { model.busy.collect { busy ->
                    progressSlot.setBackgroundColor(if (busy && editor == null) palette.primary else android.graphics.Color.TRANSPARENT)
                    // Mailbox scrolling, local selection and settings do not
                    // need to become inert during a backend operation.
                    compose.bind("Compose", true, palette.buttonPalette)
                    if (!busy) { authorizing = false; editor?.enable() }
                    if (!busy || !model.page.value.has("folders")) render()
                } }
                launch { for (event in model.events) handle(event) }
            }
        }
        if (model.draft != null) editor = Composer(this, model.draft!!)
        else when (model.route) {
            "settings" -> settings()
            "display", "interactions" -> settings() // migrate old in-memory routes
            "connections" -> connections()
            "storage" -> storageSettings()
            "servers" -> serverSettings()
            "account-folders" -> folderSettings()
            "local-drafts" -> model.page.value.optJSONObject("draftOwner")?.let { showLocalDrafts(it) } ?: serverSettings()
        }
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
                    bottomMargin = if (compose.isVisible) dp(88) else 0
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
            rows.projection.scrollAnchorAt(first, page, refreshOrigin) else null
        if (rows.projection.update(page, model.filter, labels, rows.selection,
                orderKey = mailSettings.pageOrder to hidden, refreshOrigin = refreshOrigin,
                order = { entries -> orderMailPage(entries.filterNot {
                    (it.optInt("accountIndex", -1) to it.optString("key")) in hidden
                }, mailSettings.pageOrder) })) {
            rows.page = page
            val retainedCursor = cursorAnchor?.let(rows.projection::resolveScrollAnchor)?.let(rows.items::get)
                ?: cursor?.takeIf { it in rows.items }
            rows.cursor = if (model.reading && !rows.arrowQueued && !(model.navigationWaiting && retainedCursor != null))
                model.readerRow(rows.items) else retainedCursor
            rows.notifyDataSetChanged()
            anchor?.let(rows.projection::resolveScrollAnchor)?.let { pos ->
                if (pos != first) list.setSelectionFromTop(pos, offset - list.paddingTop)
            }
        }
    }

    private fun updateSearchEmptyState() {
        if (inPage) return
        val page = model.page.value
        val mailbox = page.optBoolean("unified") ||
            page.optJSONArray("folders")?.optJSONObject(page.optInt("folder", -1)) != null
        val reading = model.reading && page.optJSONArray("rows")?.optJSONObject(page.optInt("selected", -1)) != null
        if (mailbox) updateMailboxEmptyState(reading)
    }

    private fun updateMailboxEmptyState(reading: Boolean) {
        val message = rows.projection.emptyMessage(model.filter)
        if (reading || message == null) {
            empty.isVisible = false
            return
        }
        empty.isVisible = true
        val existing = empty.getChildAt(0) as? NativeText
        if (empty.childCount == 1 && existing != null) {
            if (existing.text.toString() != message) existing.text = message
            return
        }
        empty.removeAllViews()
        empty.addView(NativeText(this, palette.pageControls).apply {
            text = message
            gravity = Gravity.CENTER
            // The empty-state label can own TalkBack focus instead of the list.
            ViewCompat.addAccessibilityAction(this, "Refresh messages") { _, _ ->
                if (canRefreshMailbox()) { refresh(); true } else false
            }
        })
    }

    private var pageBack: (() -> Unit)? = null
    private var releasePage: (() -> Unit)? = null
    private var pageScroll: ScrollView? = null
    internal val inPage get() = pageBack != null

    internal fun showPage(
        title: String, body: View, route: String = "", onBack: () -> Unit = ::mailbox,
        action: String? = null, submit: (() -> Unit)? = null, cleanup: () -> Unit = {},
    ) {
        clearPage()
        model.route = route
        pageBack = onBack
        releasePage = cleanup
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
        toolbar.setNavigationOnClickListener { onBack() }
        if (action != null && submit != null) toolbar.menu.add(action).apply {
            if (action == "Send") setIcon(MailUi.drawable.ic_send) else setIcon(glyph(Glyph.Check))
            setShowAsAction(android.view.MenuItem.SHOW_AS_ACTION_ALWAYS)
            setOnMenuItemClickListener {
                if (!model.busy.value && !model.localDraftBusy.value) submit()
                else notice("Another mail operation is in progress. This action was not sent.")
                true
            }
        }
        back.isEnabled = true
        mailboxGesture.cancelPull()
        list.isVisible = false
        empty.isVisible = false
        compose.isVisible = false
        web?.isVisible = false
        val spacing = appearance.settingsSelectors.retentionSection
        val inset = dp(spacing.sideInsetDp)
        val scroll = ScrollView(this).apply {
            isVerticalScrollBarEnabled = false
            clipToPadding = false
            setPadding(inset, dp(spacing.stackedGapDp), inset, dp(24))
            addView(body, -1, -2)
            accessibilityPaneTitle = title
        }
        pageScroll = scroll
        content.addView(scroll, -1, -1)
        if (android.animation.ValueAnimator.areAnimatorsEnabled()) {
            scroll.alpha = 0f
            scroll.animate().alpha(1f).setDuration(140).start()
        }
    }

    private fun clearPage() {
        pageBack = null
        pageScroll?.let { content.removeView(it) }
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
        clearPage()
        model.route = ""
        ViewCompat.getWindowInsetsController(root)?.hide(WindowInsetsCompat.Type.ime())
        render()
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
        if (!inPage && editor == null && model.reading &&
            MessageListProjection.admitsReaderAction(page, model.page.value, row)) return true
        notice("Message changed. Choose the message again.")
        return false
    }

    private fun canTrash(page: JSONObject) = if (page.optBoolean("unified"))
        UnifiedFolders.current(page) != "trash" else page.optBoolean("trash")

    internal fun afterTransfer() {
        rows.selection.clear()
        if (!model.returnToUnified()) render()
    }

    private fun render() {
        if (inPage) return
        val page = model.page.value
        val folders = page.optJSONArray("folders")?.objects().orEmpty()
        val folder = folders.getOrNull(page.optInt("folder", -1))
        val unified = page.optBoolean("unified")
        val mailbox = unified || folder != null
        val row = page.optJSONArray("rows")?.optJSONObject(page.optInt("selected",-1))
        val reading = model.reading && row != null
        if (!reading || rows.selection.isNotEmpty() || rows.cursor != null) refreshListProjection()
        val selecting = !reading && rows.selection.isNotEmpty()
        back.isEnabled = reading || selecting || model.searching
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
        if (unified) toolbar.setHeading("Unified " + (folder?.label("name") ?: "Inbox"))
        else toolbar.setHeading(folder?.label("name") ?: "BetterMail", model.activeUser.takeIf { folder != null })
        var actionId = 100
        toolbar.navigationIcon = null
        fun action(title: String, symbol: Glyph? = null, icon: Int = 0, handler: () -> Unit) {
            toolbar.menu.add(0, when (title) { "Settings" -> MailUi.id.home_settings; "Select all" -> MailUi.id.select_all; else -> actionId++ }, 0, title).apply {
                if (symbol != null) { setIcon(glyph(symbol)); setShowAsAction(android.view.MenuItem.SHOW_AS_ACTION_IF_ROOM) }
                if (icon != 0) setIcon(icon)
                // The model owns request admission, deferred navigation and
                // explicit conflicts. Do not globally block independent UI.
                setOnMenuItemClickListener { handler(); true }
            }
        }
        fun destinations(actions: MailActions) {
            val options = actions.destinations
            if (options.available) {
                action("Move to", Glyph.Folder) { actions.move() }
                action("Copy to", Glyph.ContentCopy) { actions.move(copy = true) }
            }
            options.archive?.let { action("Archive", icon = R.drawable.ic_archive) { actions.batch("move", it, "Archive") } }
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
            if (canTrash(page)) action("Trash", Glyph.Delete) { actions.trash() }
            destinations(actions)
            action(if (allStarred) "Remove stars" else "Star", icon = if (allStarred) R.drawable.ic_star_border else R.drawable.ic_star) { actions.batch(if (allStarred) "unstar" else "star") }
            action("Select all", Glyph.SelectAll) {
                rows.items.mapTo(rows.selection) { it.getInt("id") }
                render()
            }
            if (unified) action("Select account messages", icon = R.drawable.ic_done_all) {
                val accounts = entries.map { it.getInt("accountIndex") }.toSet()
                rows.items.filter { it.getInt("accountIndex") in accounts }.mapTo(rows.selection) { it.getInt("id") }
                render()
            }
            toolbar.setSelectionActions()
        } else if (reading) {
            toolbar.setNavigationIcon(glyph(Glyph.ArrowBack))
            toolbar.navigationContentDescription = "Back"
            toolbar.setNavigationOnClickListener { back.handleOnBackPressed() }
            val actions = MailActions(this, page, listOf(row))
            destinations(actions)
            val starred = row.optBoolean("star")
            action(if (starred) "Remove star" else "Star", icon = if (starred) R.drawable.ic_star_border else R.drawable.ic_star) {
                if (admitReaderAction(page, row)) model.send("star", row.getInt("id"))
            }
            if (rows.selection.isNotEmpty() && canTrash(model.listPage())) {
                action("Trash ${rows.selection.size} selected", Glyph.Delete) { rows.trashChecked() }
            } else if (page.optBoolean("trash")) action("Trash", Glyph.Delete) { actions.trash() }
            if (page.optJSONArray("files")?.length() ?: 0 > 0) {
                toolbar.menu.add(0, actionId++, 0, "Attachments").apply {
                    setIcon(R.drawable.ic_attachment)
                    setShowAsAction(android.view.MenuItem.SHOW_AS_ACTION_IF_ROOM)
                    setOnMenuItemClickListener { attachments(page); true }
                }
            }
            action(if (row.optBoolean("read")) "Mark unread" else "Mark read",
                icon = if (row.optBoolean("read")) R.drawable.ic_markunread else R.drawable.ic_drafts) {
                if (admitReaderAction(page, row)) model.send("seen", row.getInt("id"))
            }
            val images = toolbar.menu.add(0, actionId++, 0, "Load images").apply {
                    setIcon(R.drawable.ic_image)
                isVisible = false
                setOnMenuItemClickListener { reader().images(); true }
            }
            page.optJSONObject("original")?.let { original ->
                action("Save as .eml", Glyph.Save) { documents.save(original) }
            }
            val format = if (page.originalSourceId() != null && (page.label("rich").isNotEmpty() || page.optBoolean("responsive"))) {
                toolbar.menu.add(0, actionId++, 0, "Show plain text").apply {
                    setIcon(R.drawable.ic_description)
                    setOnMenuItemClickListener { reader().toggleFormat(); true }
                }
            } else null
            if (page.originalSourceId() != null) action("Show headers", Glyph.Info) { showMessageHeaders(page) }
            action("Print", icon = R.drawable.ic_print) { reader().printAdmission(page)?.let { printMessage(page, it) } }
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
                            back.isEnabled = true
                            model.searching = true
                            return true
                        }
                        override fun onMenuItemActionCollapse(item: android.view.MenuItem): Boolean {
                            model.searching = false
                            back.isEnabled = model.reading || rows.selection.isNotEmpty()
                            return true
                        }
                    })
                }
                if (searchMenuPage?.get() !== page) searchMenuPage = java.lang.ref.WeakReference(page)
                val pageSortId = actionId++
                toolbar.menu.add(0, pageSortId, 0, "Sort this page").apply {
                    setIcon(MailUi.drawable.ic_filter_list)
                    setShowAsAction(android.view.MenuItem.SHOW_AS_ACTION_IF_ROOM)
                    setOnMenuItemClickListener {
                        val orders = MailPageOrder.entries
                        val selected = mailSettings.pageOrder
                        choose("Sort this page", orders.map { if (it == selected) "✓  ${it.title}" else it.title }) { index ->
                            // Sorting is only a local display order. Use the
                            // newest visible page if a refresh finished.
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
                val selected = visible.indexOf(page.optInt("folder", -1))
                val chooseFolder: () -> Unit = {
                    if (!drawer.admitsFolderPage(page, model.page.value) || inPage || model.reading || rows.selection.isNotEmpty()) {
                        notice("Mailbox changed. Open the folder list again.")
                    } else drawer.folders(page, visible.map { folders[it].label("name") },
                        selected, { folders[visible[it]].optInt("unread") }) { position ->
                        val index = visible.getOrNull(position) ?: return@folders
                        if (drawer.admitsFolderPage(page, model.page.value) && !inPage && !model.reading && rows.selection.isEmpty() && index in folders.indices) {
                            list.setSelection(0)
                            if (unified) model.unifiedFolder(page, index) else model.send("folder", index)
                        } else notice("Mailbox changed. Open the folder list again.")
                    }
                }
                val folderAction = chooseFolder.takeIf { visible.size > 1 || selected == -1 && visible.isNotEmpty() }
                if (unified) drawer.bind("Unified inbox", folderAction, page)
                else drawer.bind(model.activeUser, folderAction, page,
                    "${model.activeUser} · ${model.activeHost}")
                val entries = page.getJSONArray("rows").objects().filterNot {
                    (it.optInt("accountIndex", -1) to it.optString("key")) in model.hidden.value
                }
                if (entries.isNotEmpty()) {
                    val unread = entries.filterNot { it.optBoolean("read") }
                    if (unread.isNotEmpty()) action("Mark page as read", icon = R.drawable.ic_drafts) { MailActions(this, page, unread).markPageRead() }
                }
                val stars = entries.filter { it.optBoolean("star") }
                if (stars.isNotEmpty()) action("Starred on page (${stars.size})", icon = R.drawable.ic_star) {
                    choose("Starred", stars.map { it.label("subject").ifBlank { "(No subject)" } }) {
                        if (model.page.value === page) model.send("read", stars[it].getInt("id"))
                    }
                }
                if (page.optBoolean("newer")) action("Newer", icon = R.drawable.ic_chevron_left) { model.send("newer") }
                if (page.optBoolean("older")) action("Older", icon = R.drawable.ic_chevron_right) { model.send("older") }
            }
            if (authorizing) {
                if (mailbox) action("Cancel sign-in", Glyph.Close) { model.stopPolling() }
            }
            else if (mailbox || model.accounts.value.isNotEmpty()) action("Settings", Glyph.Settings) { settings() }
            if (search.query.toString() != model.filter) search.setQuery(model.filter, false)
        }
        if (!reading && web?.isVisible == true) web?.clear()
        web?.isVisible = reading
        list.isVisible = !reading && mailbox
        if (model.searching && !selecting && !reading)
            toolbar.menu.findItem(99)?.takeUnless { it.isActionViewExpanded }?.expandActionView()
        val restoring = !mailbox && model.busy.value && !authorizing
        compose.isVisible = mailbox && !authorizing && !reading && !selecting && !model.searching
        if (mailbox) updateMailboxEmptyState(reading)
        else {
            empty.isVisible = !restoring && !reading
            if (empty.isVisible) {
                empty.removeAllViews()
                empty.addView(ImageView(this).apply { setImageResource(R.drawable.ic_email_launcher_foreground)
                    setBackgroundResource(R.drawable.email_launcher_plate) }, dp(84), dp(84))
                connect.bind(when {
                        authorizing -> "Cancel sign-in"
                        model.accounts.value.isEmpty() -> "Add account"
                        else -> "Choose account"
                }, true, palette.buttonPalette)
                empty.addView(connect, LinearLayout.LayoutParams(-2, -2).apply { topMargin = dp(16) })
            }
        }
    }

    internal fun reply(page: JSONObject) {
        if (model.page.value !== page) return
        val all = page.optJSONObject("replyAllFields")
        val direct = page.getJSONObject("replyFields")
        if (all == null) editor = Composer(this, direct)
        else choose("Reply", listOf("Reply to sender", "Reply all")) { index ->
            if (model.page.value === page) editor = Composer(this, if (index == 0) direct else all)
        }
    }

    internal fun attachments(page: JSONObject) = documents.show(page)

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
        content.addView(it)
        web = it
    }

    internal fun choose(title: String, names: List<String>, onPick: (Int) -> Unit) {
        MailSheet(this).setTitle(title).setItems(names.toTypedArray()) { _, i -> onPick(i) }.show()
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
        if (labels.isEmpty()) return signIn()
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
            add = { if (valid()) signIn() },
            unified = { if (valid()) { list.setSelection(0); model.unified() } },
            select = { if (valid()) { list.setSelection(0); model.signIn(it) } })
    }

    private enum class Login { USER, HOST, PASSWORD }

    private fun signIn() {
        choose("Add account", listOf("Google", "Microsoft", "IMAP over TLS")) { i ->
            val manual = i == 2
            val specs = listOf(
                CredentialFieldSpec(Login.USER, if (manual) "Username" else "Email", CredentialKeyboard.TEXT),
                CredentialFieldSpec(Login.HOST, "IMAP server · 993", CredentialKeyboard.URI),
                CredentialFieldSpec(Login.PASSWORD, "App password"),
            ).take(if (manual) 3 else 1)
            val values = mutableMapOf<Login, String>()
            val form = CredentialFieldGroup(this, controls, specs) { id, text -> values[id] = text }
            fun bind(validate: Boolean) = form.bind(specs.map {
                val value = values[it.id].orEmpty()
                CredentialFieldState(it.id, value, error = if (validate && value.isBlank()) "Required" else null)
            })
            bind(false)
            val formView = if(manual) withLocalMailAccess(form.view) else form.view
            showPage(if (manual) "IMAP over TLS" else if (i == 0) "Google" else "Microsoft",
                formView, action = "Continue", submit = submit@{
                if (specs.any { values[it.id].isNullOrBlank() }) { bind(true); return@submit }
                val login = JSONObject().put("user", values.getValue(Login.USER).trim())
                if (manual) model.send("connect", login.put("host", values.getValue(Login.HOST).trim()).put("password", values[Login.PASSWORD]))
                else model.send("oauth", login.put("provider", if (i == 0) "google" else "microsoft"))
                mailbox()
            }, cleanup = { form.close(); values.clear() })
        }
    }

    private inner class Messages : BaseAdapter() {
        val projection = MessageListProjection()
        val items get() = projection.items
        var page: JSONObject? = null
        var cursor: JSONObject? = null

        private var pendingArrow: Runnable? = null
        val arrowQueued get() = pendingArrow != null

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

        fun step(delta: Int) {
            val start = cursor ?: if (model.reading) model.readerRow(items) else null
            if (model.reading && start == null) return
            val index = if (start == null) list.firstVisiblePosition.coerceAtLeast(0)
                else items.indexOf(start).takeIf { it >= 0 }?.plus(delta) ?: return
            val row = items.getOrNull(index) ?: return
            if (index !in list.firstVisiblePosition..list.lastVisiblePosition) list.setSelection(index)
            open(row, arrow = true)
        }

        fun checkCursor() {
            val row = if (model.reading) cursor ?: model.readerRow(items) else cursor ?: items.getOrNull(list.firstVisiblePosition)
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
        override fun getCount() = items.size
        override fun getItem(position: Int) = items[position]
        override fun getItemId(position: Int) = items[position].getLong("id")
        private val backgrounds by lazy {
            resources.getIntArray(if (dark) MailUi.array.contact_picture_fallback_background_colors_dark
                else MailUi.array.contact_picture_fallback_background_colors_light)
        }
        override fun getView(position: Int, convert: View?, parent: ViewGroup): View {
            val unified = page?.optBoolean("unified") == true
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
            val item = items[position]
            val binding = projection.actionBindingAt(position, item)
            val message = NativeMessageItemView.Message(
                item.getInt("id"), item.label("subject"),
                if (recipe.names) item.label("sender") else item.label("address").ifBlank { item.label("sender") },
                item.label("address"),
                item.label("preview"), item.optBoolean("read"), item.optBoolean("star"),
                active = item === cursor, answered = item.optBoolean("answered"), forwarded = item.optBoolean("forwarded"),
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
        app.smallthingz.mcp.provider.McpUi.attach(this)
        web?.let { reader -> reader.post { reader.scheduleResponsiveLook() } }
    }

    override fun onPause() {
        web?.retireView()
        app.smallthingz.mcp.provider.McpUi.detach(this)
        super.onPause()
    }

    override fun onStop() {
        drawer.close()
        editor?.persistOnStop()
        super.onStop()
    }

    override fun onDestroy() {
        clearPage()
        compose.close()
        connect.close()
        web?.let { content.removeView(it); it.destroy() }
        super.onDestroy()
    }
}
