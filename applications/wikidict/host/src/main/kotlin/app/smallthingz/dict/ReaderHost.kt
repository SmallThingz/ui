package app.smallthingz.dict

import android.text.format.Formatter
import android.view.Gravity
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import androidx.activity.ComponentActivity
import androidx.core.widget.doAfterTextChanged
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.repeatOnLifecycle
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.collectLatest
import smallthingz.ui.common.ScreenList
import smallthingz.ui.common.ScreenPullRefresh
import smallthingz.ui.common.ScreenControls
import smallthingz.ui.common.selectableText
import smallthingz.ui.common.SegmentOption
import smallthingz.ui.components.*
import smallthingz.ui.icons.MaterialRoundedIcon as Icon
import smallthingz.ui.text.NativeTypographyRole as Role

private enum class Page { Library, Sections, Browse, Search, Word, Saved, History, Learn, Settings }

internal class ReaderHost(
    private val activity: ComponentActivity, private val startup: ReaderStartup,
    private val edition: () -> Unit, private val file: () -> Unit,
) : DefaultLifecycleObserver {
    private val library get() = startup.stores!!.library
    private val learning get() = startup.stores!!.learning
    private val scope get() = activity.lifecycleScope
    private var page = Page.Library
    private var current: Entry? = null
    private val voice = Pronunciation(activity.applicationContext)
    private var imageJob: Job? = null
    private var selection: String? = null
    private var query = ""
    private var filter = ""
    private var address = ""
    private lateinit var downloadItem: CatalogItem
    private var editing: DictionaryInfo? = null
    private var installedSections: InstalledSections? = null
    private var downloadPlan: SectionDownload? = null
    private val downloadTags = mutableSetOf<Int>()
    private var adding = false
    private var filtering = false
    private var list: ScreenList? = null
    private var transferJob: Job? = null
    private var mode = NativeThemeMode.SYSTEM
    private var pending: Job? = null
    private var resultsJob: Job? = null
    private var controls: ScreenControls? = null
    private lateinit var body: LinearLayout
    private var scroll: ScrollView? = null
    private val ui get() = requireNotNull(controls)
    private val gap = (activity.resources.displayMetrics.density * 12).toInt()
    private var surface: View? = null
    private class Scene(val page: Page, val root: View, val controls: ScreenControls,
                        val body: LinearLayout, val list: ScreenList?, val scroll: ScrollView?,
                        val entry: Entry?, val mode: NativeThemeMode, val query: String, val filter: String, val filtering: Boolean)
    private val history = ArrayDeque<Scene>()
    private val container get() = activity.findViewById<FrameLayout>(android.R.id.content)
    private var direction = 1f
    private val panels by lazy {
        NativePageTransition.Panels(container, Gravity.RIGHT, renderOffset = { view, offset ->
            if (page == Page.Search) view.alpha = 1f - offset / container.width.coerceAtLeast(1)
            else view.translationX = offset * direction
        })
    }
    private val settlement = NativePageTransition.PredictiveSettlement.REMAINING_PROGRESS
    private var previewing = false
    private val motion = object : NativeBackPreview.Motion {
        override fun begin(edge: Int) {
            if (adding || filtering) return
            panels.cancel()
            val prior = history.lastOrNull() ?: return
            val front = surface ?: return
            direction = if (edge == androidx.activity.BackEventCompat.EDGE_RIGHT) -1f else 1f
            attachBehind(prior)
            previewing = panels.preview(prior.root, front, NativePageTransition.Direction.BACK) { restore(prior) }
        }
        override fun seek(progress: Float) {
            if (previewing) panels.seekPreview(progress)
        }
        override fun finish(committed: Boolean) {
            if (!previewing || committed) return
            previewing = false
            val prior = history.lastOrNull() ?: return
            panels.cancelPreview(settlement) { container.removeView(prior.root) }
        }
    }
    private val back = NativeBackPreview(false, { surface }, { surface }, motion) { navigateBack() }

    private fun attachBehind(scene: Scene) {
        surface?.run { animate().cancel(); alpha = 1f; translationX = 0f }
        scene.root.visibility = View.VISIBLE
        if (scene.root.parent == null) container.addView(scene.root, 0)
        scene.root.requestApplyInsets()
    }

    private fun navigateBack() {
        if (adding || filtering) {
            adding = false
            filtering = false
            filter = ""
            draw(true)
            return
        }
        if (previewing) {
            previewing = false
            panels.commitPreview(settlement)
            return
        }
        panels.cancel()
        val prior = history.lastOrNull() ?: return
        direction = 1f
        attachBehind(prior)
        panels.show(prior.root, requireNotNull(surface), NativePageTransition.Direction.BACK) { restore(prior) }
    }

    private fun restore(scene: Scene) {
        if (history.lastOrNull() !== scene) return
        history.removeLast()
        stopWork()
        voice.stop()
        container.removeView(surface)
        controls?.close()
        controls = scene.controls
        surface = scene.root
        page = scene.page
        body = scene.body
        list = scene.list
        scroll = scene.scroll
        current = scene.entry
        query = scene.query
        filter = scene.filter
        filtering = scene.filtering
        back.isEnabled = history.isNotEmpty() || filtering
        if (mode != scene.mode || page == Page.Library || page == Page.History || page == Page.Saved) draw(true)
    }

    private fun clearHistory() {
        history.forEach { it.controls.close() }
        history.clear()
    }

    init {
        activity.onBackPressedDispatcher.addCallback(activity, back)
        activity.lifecycle.addObserver(this)
        scope.launch {
            startup.changes.first { startup.stores != null }
            activity.repeatOnLifecycle(Lifecycle.State.STARTED) {
                while (isActive) {
                    learning.requestSync()
                    delay(60_000)
                }
            }
        }
        scope.launch {
            startup.changes.first { startup.stores != null }
            learning.syncRevision.collectLatest { revision ->
                if (revision == 0) return@collectLatest
                pool = emptyList()
                if (surface != null && page in setOf(Page.Settings, Page.History, Page.Saved, Page.Word)) draw(true)
            }
        }
        scope.launch {
            startup.changes.first { startup.stores != null }
            learning.syncStatus.collectLatest { if (page == Page.Settings) draw(true) }
        }
        scope.launch {
            var started = false
            var installed = emptyList<DictionaryInfo>()
            startup.changes.collectLatest {
                if (startup.stores == null) {
                    val screen = ScreenControls(activity, mode)
                    controls?.close()
                    controls = screen
                    val root = column()
                    root.gravity = Gravity.CENTER
                    root.addView(if (startup.failed) screen.button("Retry", true, click = startup::retry)
                        else screen.text("Opening library"))
                    screen.install(root)
                    return@collectLatest
                }
                val request = startup.importNavigationRequest
                if (request != 0L) {
                    go(Page.Library)
                    startup.consumeImportNavigation(request)
                    started = true
                    return@collectLatest
                }
                library.changes.collectLatest {
                    if (!started && (library.revision > 0 || library.initializationError != null)) {
                        started = true
                        installed = library.dictionaries
                        go(home())
                        lookupSelection()
                        if (installed.isEmpty() && library.sources.isNotEmpty()) library.refreshCatalogs()
                    } else if (started) {
                        val added = library.dictionaries.size > installed.size
                        val changed = installed != library.dictionaries
                        installed = library.dictionaries
                        if (changed) clearHistory()
                        if (added && (page == Page.Library || page == Page.Sections)) {
                            query = ""
                            go(home(), reset = true)
                            lookupSelection()
                        } else if (changed && page == Page.Sections) go(Page.Library, reset = true)
                        else if (changed || page == Page.Library && !adding) draw(true)
                    }
                }
            }
        }
    }

    override fun onStop(owner: LifecycleOwner) { voice.stop() }
    override fun onDestroy(owner: LifecycleOwner) {
        back.retirePreview()
        panels.close()
        clearHistory()
        voice.close()
        controls?.close()
    }
    private fun home() = if (library.dictionaries.isEmpty()) Page.Library else Page.Browse
    private fun column() = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL }
    private fun row() = LinearLayout(activity).apply { gravity = Gravity.CENTER_VERTICAL }
    private fun LinearLayout.flex(view: View) = addView(view, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
    private fun LinearLayout.line(view: View, space: Int = 0) =
        addView(view, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = space })
    private fun header(label: String) = body.line(ui.text(label, Role.TITLE_LARGE), gap)
    private fun language(name: String) = ui.text(name, Role.BODY_MEDIUM, muted = true)
    private fun note(label: String) = body.line(ui.text(label.lineSequence().first(), Role.BODY_MEDIUM, muted = true), gap)
    private fun searchFromHome() {
        query = ""
        if (page != Page.Browse) {
            while (history.isNotEmpty() && history.last().page != Page.Browse)
                history.removeLast().controls.close()
            if (history.isNotEmpty()) return go(Page.Search, reset = true)
            go(Page.Browse, reset = true)
        }
        go(Page.Search)
    }

    private fun go(next: Page, entry: Entry? = null, reset: Boolean = false) {
        back.retirePreview()
        panels.cancel()
        val old = surface
        if (old != null && !reset && (next != page || next == Page.Word)) {
            if (next != Page.Word && next != Page.Search) {
                val previous = history.indexOfLast { it.page == next }
                if (previous >= 0) {
                    while (history.lastIndex > previous) history.removeLast().controls.close()
                    navigateBack()
                    return
                }
            }
            history.addLast(Scene(page, old, ui, body, list, scroll, current, mode, query, filter, filtering))
            controls = null
        }
        current = entry
        adding = false
        filtering = false
        filter = ""
        if ((page == Page.Search && next != Page.Search) || next == Page.Sections) {
            activity.getSystemService(android.view.inputmethod.InputMethodManager::class.java)
                .hideSoftInputFromWindow(activity.window.decorView.windowToken, 0)
        }
        if (next == Page.Learn) pool = emptyList()
        voice.stop()
        val inline = next == Page.Search || next == page && next != Page.Word
        page = next
        draw(animate = !inline)
        if (next == Page.Library && library.dictionaries.isNotEmpty() && library.catalog.isEmpty()
            && library.busy == null && library.sources.isNotEmpty()) library.refreshCatalogs()
    }

    private fun stopWork() {
        pending?.cancel()
        imageJob?.cancel()
        transferJob?.cancel()
        resultsJob?.cancel()
    }

    private fun draw(keepScroll: Boolean = false, animate: Boolean = !keepScroll) {
        back.retirePreview()
        panels.cancel()
        stopWork()
        val y = if (keepScroll) scroll?.scrollY ?: 0 else 0
        controls?.close()
        mode = NativeThemeMode.valueOf(learning.data.settings.darkMode.uppercase())
        controls = ScreenControls(activity, mode)
        val root = column()
        body = column()
        list = when (page) {
            Page.Library, Page.Browse, Page.Search, Page.History, Page.Saved -> ScreenList(ui, body, gap)
            else -> null
        }
        val content = list?.view ?: ScrollView(activity).apply {
            body.setPadding(gap, 0, gap, gap)
            addView(body, MATCH_PARENT, WRAP_CONTENT)
        }
        scroll = content as? ScrollView
        val panel = if (page == Page.Library) ScreenPullRefresh(content, ui, scope,
            { !adding && library.busy == null && library.sources.isNotEmpty() },
            { library.refreshCatalogs() }) else content
        back.isEnabled = history.isNotEmpty() || adding || filtering
        val density = ui.theme.textDensity.density
        val barHeight = (ui.appearance.toolbars.centeredHeightDp * density).toInt()
        val raised = page != Page.Search && page != Page.Sections && home() == Page.Browse
        val lift = if (raised) (10 * density).toInt() else 0
        val dockHeight = barHeight + lift
        val dock = FrameLayout(activity)
        dock.addView(View(activity).apply { nativePanel(ui.colors) },
            FrameLayout.LayoutParams(MATCH_PARENT, barHeight, Gravity.BOTTOM))
        val actions = row()
        dock.addView(actions, MATCH_PARENT, MATCH_PARENT)
        if (page != Page.Search && page != Page.Sections) with(actions) {
            setPadding(gap, 0, gap, 0)
            fun tab(icon: Icon, label: String, target: Page) {
                val selected = page == target || target == Page.Settings && page == Page.Library && raised
                addView(ui.navigationItem(icon, label, selected) { go(target) },
                    LinearLayout.LayoutParams(0, barHeight, 1f).apply { gravity = Gravity.BOTTOM })
            }
            tab(Icon.Save, "Saved", Page.Saved)
            tab(Icon.RestartAlt, "History", Page.History)
            if (raised) {
                val diameter = barHeight + 2 * lift
                val slot = FrameLayout(activity).apply {
                    addView(ui.primaryNavigationAction(Icon.Search, "Search", ::searchFromHome),
                        FrameLayout.LayoutParams(diameter, diameter, Gravity.TOP or Gravity.CENTER_HORIZONTAL))
                }
                addView(slot, LinearLayout.LayoutParams(0, MATCH_PARENT, 1.5f))
            } else tab(Icon.FormatListBulleted, "Library", Page.Library)
            tab(Icon.PlayArrow, "Learn", Page.Learn)
            tab(Icon.Settings, "Settings", Page.Settings)
        }
        val header = if (page == Page.Word) column().apply {
            nativePanel(ui.colors)
            setPadding(gap, gap / 2, gap, gap / 2)
        } else null
        if (header != null && panel is ScrollView) {
            val articleBody = body
            val frame = FrameLayout(activity)
            frame.addView(panel, MATCH_PARENT, MATCH_PARENT)
            frame.addView(header, FrameLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT, Gravity.TOP))
            frame.addView(dock, FrameLayout.LayoutParams(MATCH_PARENT, dockHeight, Gravity.BOTTOM))
            panel.clipToPadding = false
            var hidden = false
            header.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ ->
                if (panel.paddingTop != header.height) {
                    panel.setPadding(0, header.height, 0, dockHeight)
                    if (hidden) header.translationY = -header.height.toFloat()
                }
            }
            var anchor = 0
            val reveal = barHeight / 2
            panel.setOnScrollChangeListener { _, _, offset, _, _ ->
                // Ignore elastic overscroll and small reversals at the end of a fling.
                val end = (articleBody.height + panel.paddingTop + panel.paddingBottom - panel.height).coerceAtLeast(0)
                val position = offset.coerceIn(0, end)
                anchor = if (hidden) maxOf(anchor, position) else minOf(anchor, position)
                if (hidden) {
                    if (position > 0 && anchor - position < reveal) return@setOnScrollChangeListener
                } else if (position - anchor < gap) return@setOnScrollChangeListener
                hidden = !hidden
                anchor = position
                header.animate().translationY(if (hidden) -header.height.toFloat() else 0f).setDuration(160).start()
                dock.animate().translationY(if (hidden) dockHeight.toFloat() else 0f).setDuration(160).start()
            }
            root.addView(frame, LinearLayout.LayoutParams(MATCH_PARENT, 0, 1f))
        } else {
            root.addView(panel, LinearLayout.LayoutParams(MATCH_PARENT, 0, 1f))
            root.addView(dock, MATCH_PARENT, dockHeight)
        }
        val transition = surface != null && animate
        surface = root
        ui.install(root)
        if (transition) {
            root.translationX = gap.toFloat()
            root.alpha = .5f
            root.animate().translationX(0f).alpha(1f).setDuration(180).start()
        }
        when (page) {
            Page.Library -> libraryPage()
            Page.Sections -> sections(actions)
            Page.Settings -> settings()
            Page.Browse -> search(null)
            Page.Search -> search(actions)
            Page.Word -> article(requireNotNull(header), requireNotNull(current))
            Page.Saved, Page.History -> saved(page == Page.History)
            Page.Learn -> practice()
        }
        if (y > 0) scroll?.let { it.post { it.scrollTo(0, y) } }
    }

    private fun confirm(label: String, remove: () -> Unit) {
        list?.clear()
        body.removeAllViews()
        header(label)
        body.line(row().apply {
            flex(ui.action(Icon.Close, "Cancel") { draw() })
            flex(ui.action(Icon.Check, "Confirm") { remove(); draw() })
        }, gap)
    }

    private fun libraryPage() {
        val idle = library.busy == null
        body.line(row().apply {
            flex(ui.text("Library", Role.TITLE_LARGE))
            addView(ui.action(if (filtering) Icon.Close else Icon.Search, if (filtering) "Close search" else "Search languages") {
                filtering = !filtering
                filter = ""
                adding = false
                draw()
            })
            lateinit var options: View
            options = ui.action(Icon.MoreVert, "Library menu", idle) {
                ui.menu(options, scope,
                    NativeMenuAction("Add custom source", Icon.Add) { adding = true; filtering = false; filter = ""; draw() },
                    NativeMenuAction("Install from file", Icon.Download, onClick = file),
                    NativeMenuAction("Install from folder", Icon.Folder, onClick = edition))
            }
            addView(options)
        }, gap)
        library.initializationError?.let(::note)
        library.error?.let(::note)
        if (!idle || library.hasRetainedDownload) {
            val colors = ui.colors
            val density = activity.resources.displayMetrics.density
            val title = library.busy ?: "Download paused"
            val status = ui.row(title, accessory = ui.action(Icon.Close, "Cancel") { library.cancel() })
            val bar = NativeDeterminateLinearProgress(activity, colors.primary, colors.field, density)
            body.line(status)
            body.line(bar)
            transferJob = scope.launch {
                library.transfer.collect { (value, detail) ->
                    val fraction = value.coerceIn(0f, 1f)
                    status.bind(title, detail, value = if (fraction > 0f) "${(fraction*100).toInt()}%" else null)
                    bar.bind(fraction, colors.primary, colors.field, density, 1L, fraction >= 1f)
                }
            }
        }
        if (adding) library.sources.forEach { url ->
            if (url == Catalog.DEFAULT) body.line(ui.row("Wiktionary"))
            else body.line(ui.row(url, accessory = ui.action(Icon.Close, "Remove source", idle) { library.removeSource(url) }))
        }
        if (adding) {
            val url = ui.field("HTTPS catalogue URL", suggestions = false)
            url.setText(address)
            url.doAfterTextChanged { address = it.toString() }
            body.line(url, gap)
            body.line(row().apply {
                flex(ui.action(Icon.Close, "Cancel") { adding = false; draw() })
                flex(ui.action(Icon.Add, "Add") {
                    try {
                        library.addSource(address)
                        address = ""
                        adding = false
                        library.refreshCatalogs()
                        draw()
                    } catch (_: Exception) { url.error = "Use an HTTPS URL" }
                })
            })
            url.requestFocus()
        }
        if (library.dictionaries.isNotEmpty()) header("Installed")
        library.dictionaries.forEach { d ->
            body.line(ui.row(d.language, "${d.count} words · ${Formatter.formatShortFileSize(activity, d.bytes)}",
                row().apply {
                    if (library.canManage(d.id)) addView(ui.action(Icon.Settings, "Manage sections for ${d.language}", idle) {
                        openSections(CatalogItem("", d.language), d)
                    })
                    addView(ui.action(Icon.Delete, "Remove ${d.language}", idle) {
                        confirm("Remove ${d.language}?") { library.remove(d.id) }
                    })
                }) { go(Page.Search) })
        }
        if (adding) return
        val source = library.catalog
        val installed = library.dictionaries.map { it.id.substringBefore('-') }.toSet()
        val pairs = library.dictionaries.map { "${it.language} (${it.code} → ${it.edition.substringBefore("wiktionary")})" }.toSet()
        fun show() {
            resultsJob?.cancel()
            resultsJob = scope.launch {
                val terms = filter.trim().split(' ').filter { it.isNotEmpty() }
                val items = if (terms.isEmpty()) source else withContext(Dispatchers.Default) {
                    source.filter { item -> terms.all { item.label.contains(it, ignoreCase = true) } }
                }
                list?.submit(items) { item ->
                    val present = item.sha256 in installed || item.sectionHash != null && item.label in pairs
                    val size = (item.packed.takeIf { it > 0 } ?: item.bytes)?.let { Formatter.formatShortFileSize(activity, it) }
                    bind(item.label, size)
                    setAccessory(ui.action(if (present) Icon.Check else Icon.Download,
                        if (present) "Installed ${item.label}" else "Download ${item.label}", idle && !present) {
                        if (item.sectionHash == null) library.download(item) else openSections(item)
                    })
                }
            }
        }
        if (filtering) {
            val input = ui.searchField("Find a language or pair", filter, suggestions = false)
            input.doAfterTextChanged { filter = it.toString(); show() }
            body.line(ui.clearableSearch(input) { filtering = false; draw(true) }, gap)
            input.post {
                if (input.isAttachedToWindow && idle) {
                    input.requestFocus()
                    activity.getSystemService(android.view.inputmethod.InputMethodManager::class.java)
                        .showSoftInput(input, android.view.inputmethod.InputMethodManager.SHOW_IMPLICIT)
                }
            }
        }
        show()
    }

    private fun openSections(item: CatalogItem, dictionary: DictionaryInfo? = null) {
        editing = dictionary
        installedSections = null
        downloadItem = item
        downloadPlan = null
        downloadTags.clear()
        go(Page.Sections)
    }

    private fun sections(actions: LinearLayout) {
        val dictionary = editing
        val installed = installedSections
        val item = downloadItem
        header(item.label)
        actions.setPadding(gap, 0, gap, 0)
        actions.addView(ui.action(Icon.Close, "Cancel", click = ::navigateBack))
        val plan = downloadPlan
        if (plan == null) {
            val loading = ui.text("Loading sections", muted = true)
            actions.flex(loading)
            val spinner = ui.spinner(scope)
            actions.addView(spinner, gap * 2, gap * 2)
            val catalog = library.catalog
            pending = scope.launch {
                try {
                    val initial = if (dictionary != null && installed == null) withContext(Dispatchers.IO) {
                        library.installedSections(dictionary, catalog)
                    } else null
                    val loaded = withContext(Dispatchers.IO) {
                        library.sectionUpdates(initial?.plan ?: SectionDownload.load(item),
                            initial?.tags ?: installed?.tags.orEmpty())
                    }
                    if (page != Page.Sections || downloadItem !== item) return@launch
                    downloadPlan = loaded
                    downloadItem = loaded.item
                    if (initial != null) {
                        installedSections = initial
                        downloadTags.addAll(initial.tags)
                    } else if (dictionary == null) loaded.parts.drop(1).mapTo(downloadTags) { it.tag }
                    draw()
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    loading.setText("Sections unavailable")
                    actions.removeView(spinner)
                    actions.addView(ui.action(Icon.RestartAlt, "Retry") { draw() })
                    if (installed != null) actions.addView(ui.action(Icon.Settings, "Installed sections") {
                        downloadPlan = installed.plan
                        draw()
                    })
                    if (dictionary == null) body.line(ui.group(ui.row("All sections", Formatter.formatShortFileSize(activity, item.packed),
                        ui.action(Icon.Download, "Download all sections") {
                            navigateBack()
                            library.download(item)
                        })), gap)
                }
            }
            return
        }
        val labels = listOf("Examples", "Etymology", "Pronunciation", "Headword forms", "Synonyms",
            "Antonyms", "Usage notes", "Related terms", "Derived terms", "Translations",
            "Inflected forms", "References", "Links", "Other")
        fun bytes(size: Long) = Formatter.formatShortFileSize(activity, size)
        fun summary() = when {
            installed?.tags == downloadTags -> "Installed"
            installed != null && installed.additions(downloadTags).isEmpty() -> "On device"
            !plan.available(downloadTags, installed) -> "Updates unavailable"
            else -> bytes(plan.bytes(downloadTags, installed))
        }
        val total = ui.text(summary(), Role.TITLE_MEDIUM)
        actions.flex(total)
        val apply = ui.action(if (installed == null) Icon.Download else Icon.Check,
            if (installed == null) "Download selected sections" else "Apply sections") {
            val tags = downloadTags.toSet()
            navigateBack()
            library.download(plan, tags, installed)
        }
        fun update() {
            total.setText(summary())
            apply.visibility = if (downloadTags == installed?.tags || !plan.available(downloadTags, installed))
                View.INVISIBLE else View.VISIBLE
        }
        actions.addView(apply)
        update()
        body.line(ui.group(ui.row("Definitions", if (installed != null) "Installed" else bytes(plan.parts.first().size))), gap)
        if (item.sectionHash != null && plan.updates == null) {
            val running = library.pendingUpdates()
            fun reload() {
                pending?.cancel()
                pending = scope.launch {
                    running?.join()
                    val refreshed = withContext(Dispatchers.IO) {
                        library.sectionUpdates(plan, installed?.tags.orEmpty(), retry = running == null)
                    }
                    if (page == Page.Sections && downloadPlan === plan) {
                        if (installed == null && plan.whole(downloadTags) && refreshed.parts.any { it.tag == 16 })
                            downloadTags.add(16)
                        downloadPlan = refreshed
                        draw(true)
                    }
                }
            }
            if (running != null) {
                body.line(ui.group(ui.row("Checking for updates", accessory = ui.spinner(scope))), gap)
                reload()
            } else body.line(ui.group(ui.row("Section updates unavailable",
                accessory = ui.action(Icon.RestartAlt, "Retry section updates", click = ::reload))), gap)
        }
        if (plan.header == null && item.sectionHash != null && item.sha256 != dictionary?.id?.substringBefore('-')) {
            body.line(ui.group(ui.row("Available sections", accessory = ui.action(Icon.Add, "Find available sections") {
                downloadPlan = null
                draw()
            })), gap)
        }
        val optional = plan.parts.drop(1)
        if (optional.isEmpty()) return
        fun preset() = if (downloadTags.isEmpty()) "All sections" else "Definitions only"
        val master = ui.button(preset()) {
            if (downloadTags.isEmpty()) optional.mapTo(downloadTags) { it.tag } else downloadTags.clear()
            draw()
        }
        body.line(row().apply {
            flex(ui.text("Sections", Role.TITLE_MEDIUM))
            addView(master)
        }, gap)
        body.line(ui.group(*optional.map { part ->
            val detail = if (installed != null && part.tag in installed.tags) "Installed" else bytes(part.size)
            ui.toggle("${labels[part.tag - 3]}  $detail", part.tag in downloadTags) { enabled ->
                if (enabled) downloadTags.add(part.tag) else downloadTags.remove(part.tag)
                update()
                master.bind(preset(), true, ui.colors.buttonPalette)
            }
        }.toTypedArray()))
    }

    private fun search(actions: LinearLayout?) {
        val empty = ui.text("No matches", muted = true).apply { visibility = View.GONE }
        body.line(empty, gap)
        val screen = requireNotNull(list)
        var cursor: Iterator<List<WordHit>>? = null
        val hits = ArrayList<WordHit>()
        val batchSize = 80
        var loading: Job? = null
        fun load() {
            if (screen !== list || loading?.isActive == true) return
            val source = cursor ?: return
            loading = scope.launch {
                try {
                    val batch = withContext(Dispatchers.IO) {
                        if (source.hasNext()) source.next() else emptyList()
                    }
                    if (batch.size < batchSize) cursor = null
                    empty.visibility = if (hits.isEmpty() && batch.isEmpty()) View.VISIBLE else View.GONE
                    if (batch.isNotEmpty()) {
                        hits.addAll(batch)
                        screen.appended(hits.size)
                    }
                } catch (e: CancellationException) { throw e }
                catch (_: Exception) { cursor = null; if (screen === list) note("Search failed") }
            }
        }
        fun refresh() {
            loading?.cancel()
            loading = null
            hits.clear()
            screen.submit(hits) { hit -> bind(hit.title, value = hit.language, onClick = { open { hit } }) }
            screen.view.scrollToPosition(0)
            cursor = library.matching(if (actions == null) "" else query).chunked(batchSize).iterator()
            load()
        }
        screen.onNearEnd(20, ::load)
        refresh()
        if (actions == null) return
        val input = ui.searchField("Search words", query, suggestions = false)
        actions.apply {
            setPadding(gap, 0, gap / 2, 0)
            flex(ui.clearableSearch(input, clearFirst = false) {
                activity.getSystemService(android.view.inputmethod.InputMethodManager::class.java)
                    .hideSoftInputFromWindow(input.windowToken, 0)
                navigateBack()
            })
            addView(ui.action(Icon.Shuffle, "Random word") { open { library.random() } })
            alpha = 0f
            scaleX = .8f
            animate().alpha(1f).scaleX(1f).setDuration(160).start()
        }
        input.doAfterTextChanged { query = it.toString(); refresh() }
        input.setOnEditorActionListener { _, _, _ ->
            open { library.search(query, 1).firstOrNull() }
            true
        }
        input.post {
            if (input.isAttachedToWindow && input.requestFocus()) {
                activity.getSystemService(android.view.inputmethod.InputMethodManager::class.java)
                    .showSoftInput(input, android.view.inputmethod.InputMethodManager.SHOW_IMPLICIT)
            }
        }
    }

    fun define(word: String) {
        selection = word
        if (startup.stores != null && library.revision > 0) lookupSelection()
    }

    private fun lookupSelection() {
        val word = selection ?: return
        if (library.dictionaries.isEmpty()) return
        selection = null
        query = word
        go(Page.Search)
        open { library.exact(word) }
    }

    private fun follow(target: String) {
        val title = target.substringBefore('#').replace('_', ' ').trim()
        if (title.isEmpty()) return
        open {
            val hit = library.exact(title, current?.origin?.language)
            if (hit == null) {
                query = title
                go(Page.Search)
            }
            hit
        }
    }

    private fun open(resolve: suspend () -> WordHit?) {
        pending?.cancel()
        pending = scope.launch {
            try {
                val hit = resolve()
                if (hit == null) {
                    if (page != Page.Search) note("Word unavailable")
                    return@launch
                }
                val entry = library.read(hit)
                if (page == Page.Word && current?.key == entry.key) return@launch
                learning.record(entry)
                go(Page.Word, entry)
            } catch (e: CancellationException) { throw e }
            catch (_: Exception) { note("Unable to open word") }
        }
    }

    private fun article(header: LinearLayout, entry: Entry) {
        val hit = entry.origin
        val code = library.dictionaries.firstOrNull { it.id == hit.dictionary }?.code.orEmpty()
        val unavailable = ui.text("No voice for this language", muted = true).apply { visibility = View.GONE }
        header.line(row().apply {
            addView(ui.action(Icon.ArrowBack, "Back", click = ::navigateBack))
            flex(ui.selectableText(activity, hit.title, Role.HEADLINE_SMALL))
            if (code.isNotBlank() && code != "und") addView(FrameLayout(activity).apply {
                val spinner = ui.spinner(scope).apply {
                    visibility = View.GONE
                    contentDescription = "Preparing pronunciation"
                }
                lateinit var speaker: View
                speaker = ui.action(Icon.VolumeUp, "Pronounce") {
                    unavailable.visibility = View.GONE
                    speaker.visibility = View.INVISIBLE
                    spinner.visibility = View.VISIBLE
                    voice.speak(hit.title, code) { ok ->
                        spinner.visibility = View.GONE
                        speaker.visibility = View.VISIBLE
                        if (!ok) unavailable.visibility = View.VISIBLE
                    }
                }
                addView(speaker)
                addView(spinner, FrameLayout.LayoutParams(gap * 2, gap * 2, Gravity.CENTER))
            })
            val saved = learning.isBookmarked(entry)
            addView(ui.action(if (saved) Icon.Check else Icon.Save, if (saved) "Unsave" else "Save") {
                learning.toggleBookmark(entry)
                draw(true)
            })
        })
        header.line(unavailable)
        val prefs = learning.data.settings
        if (prefs.onlineImages) {
            val picture = android.widget.ImageView(activity).apply {
                adjustViewBounds = true
                maxHeight = gap * 15
                scaleType = android.widget.ImageView.ScaleType.FIT_CENTER
                visibility = View.GONE
            }
            body.line(picture, gap)
            imageJob = scope.launch { picture.illustrate(hit) }
        }
        val spacing = gap / 3
        entry.sections.forEachIndexed { index, section ->
            val examples = mutableListOf<NativeExpansionView>()
            val heading = row().apply {
                flex(ui.text(section.title, Role.TITLE_MEDIUM, singleLine = false))
                if (index == 0) addView(language(hit.language))
            }
            body.line(heading, gap / 2)
            var sense = 0
            val lines = section.lines
            var i = 0
            while (i < lines.size) {
                val line = lines[i++]
                if (line.tag == 3) {
                    val first = i - 1
                    while (i < lines.size && lines[i].tag == 3) i++
                    val group = lines.subList(first, i)
                    val block = detailBlock(group, !prefs.collapseDetails)
                    examples.add(block)
                    body.line(block)
                } else if (line.tag <= 2) {
                    val text = ui.selectableText(activity, line.linkedText(::follow), Role.BODY_MEDIUM).apply {
                        setTextColor(ui.colors.readingInk)
                    }
                    if (line.tag == 2) body.line(row().apply {
                        gravity = Gravity.TOP
                        addView(ui.text("${++sense}.  ", Role.TITLE_SMALL))
                        flex(text)
                    }, spacing)
                    else body.line(text, spacing)
                }
            }
            if (examples.isNotEmpty()) heading.foldingAction("${section.title} examples", !prefs.collapseDetails, examples)
            val details = lines.filter { it.tag >= 4 }.groupBy { it.tag }
            for ((tag, group) in details) {
                val (label, folded) = when (tag) {
                    4 -> "Etymology" to prefs.collapseEtymology
                    5 -> "Pronunciation" to prefs.collapsePronunciation
                    6 -> "Headword forms" to prefs.collapseHeadwords
                    7 -> "Synonyms" to prefs.collapseSynonyms
                    8 -> "Antonyms" to prefs.collapseAntonyms
                    9 -> "Usage notes" to prefs.collapseUsage
                    10 -> "Related terms" to prefs.collapseRelated
                    11 -> "Derived terms" to prefs.collapseDerived
                    12 -> "Translations" to prefs.collapseTranslations
                    13 -> "Inflected forms" to prefs.collapseForms
                    14 -> "References" to prefs.collapseReferences
                    else -> "Other" to true
                }
                val block = detailBlock(group, !folded)
                body.line(row().apply {
                    flex(ui.text(label, Role.TITLE_MEDIUM))
                    foldingAction(label, !folded, listOf(block))
                }, if (tag == details.keys.first()) gap / 2 else 0)
                body.line(block)
            }
        }
    }

    private fun detailBlock(lines: List<Line>, expanded: Boolean) = ui.expansion(scope, expanded) {
        column().apply {
            setPaddingRelative(gap * 2, 0, gap / 2, gap / 3)
            for (item in lines)
                line(ui.selectableText(activity, item.linkedText(::follow), Role.BODY_MEDIUM).apply {
                    if (item.tag == 3) setTextColor(ui.colors.exampleInk)
                }, gap / 4)
        }
    }

    private fun LinearLayout.foldingAction(label: String, initial: Boolean, blocks: List<NativeExpansionView>) {
        var expanded = initial
        lateinit var arrow: View
        fun toggle() {
            expanded = !expanded
            blocks.forEach { it.visible(expanded) }
            arrow.animate().rotation(if (expanded) 180f else 0f).setDuration(180).start()
            arrow.stateDescription = if (expanded) "Expanded" else "Collapsed"
        }
        arrow = ui.action(Icon.ArrowDropDown, label, click = ::toggle)
        arrow.rotation = if (initial) 180f else 0f
        arrow.stateDescription = if (initial) "Expanded" else "Collapsed"
        addView(arrow, LinearLayout.LayoutParams(gap * 4, (44 * ui.theme.textDensity.density).toInt()))
        setOnClickListener { toggle() }
    }

    private fun saved(history: Boolean) {
        body.line(row().apply {
            flex(ui.text(if (history) "History" else "Saved", Role.TITLE_LARGE))
            if (history && learning.data.history.isNotEmpty()) addView(ui.action(Icon.Delete, "Clear history") {
                confirm("Clear history?", learning::clearHistory)
            })
        }, gap)
        val words = if (history) learning.data.history else learning.data.bookmarks
        if (words.isEmpty()) note("No words")
        list?.submit(words) { word ->
            bind(word.title, value = word.language, onClick = { open { library.savedWord(word) } })
            setAccessory(ui.action(Icon.Delete, "Remove ${word.title}") {
                if (history) learning.removeHistory(word.key) else learning.removeBookmark(word.key)
                draw(true)
            })
        }
    }

    private fun settings() {
        val s = learning.data.settings
        fun selected() = NativeThemeMode.valueOf(learning.data.settings.darkMode.uppercase())
        header("Settings")
        body.line(ui.themeSelector(::selected) { choice ->
            learning.updateSettings { it.copy(darkMode = choice.name.lowercase()) }
            body.post { if (!activity.isDestroyed && page == Page.Settings) draw(true) }
        }, gap)
        body.line(ui.group(ui.row("Library", accessory = ui.action(Icon.Forward, "Open library") {
            go(Page.Library)
        }) { go(Page.Library) }, ui.toggle("Online Wiktionary images", s.onlineImages) { v ->
            learning.updateSettings { it.copy(onlineImages = v) }
        }, ui.row("Sync", if (SyncProvider.installed(activity)) learning.syncStatus.value else "Not installed") {
            (activity as MainActivity).requestSyncAccess(onDenied = {
                val reason = if (SyncProvider.installed(activity)) "Sync permission required" else "Install the sync provider first"
                android.widget.Toast.makeText(activity, reason, android.widget.Toast.LENGTH_SHORT).show()
            }) { learning.requestSync() }
        }), gap)
        header("Collapse Sections")
        body.line(ui.group(
            ui.toggle("Examples", s.collapseDetails) { v -> learning.updateSettings { it.copy(collapseDetails = v) } },
            ui.toggle("Usage notes", s.collapseUsage) { v -> learning.updateSettings { it.copy(collapseUsage = v) } },
            ui.toggle("Pronunciation", s.collapsePronunciation) { v -> learning.updateSettings { it.copy(collapsePronunciation = v) } },
            ui.toggle("Etymology", s.collapseEtymology) { v -> learning.updateSettings { it.copy(collapseEtymology = v) } },
            ui.toggle("Headword forms", s.collapseHeadwords) { v -> learning.updateSettings { it.copy(collapseHeadwords = v) } },
            ui.toggle("Inflected forms", s.collapseForms) { v -> learning.updateSettings { it.copy(collapseForms = v) } },
            ui.toggle("Synonyms", s.collapseSynonyms) { v -> learning.updateSettings { it.copy(collapseSynonyms = v) } },
            ui.toggle("Antonyms", s.collapseAntonyms) { v -> learning.updateSettings { it.copy(collapseAntonyms = v) } },
            ui.toggle("Related terms", s.collapseRelated) { v -> learning.updateSettings { it.copy(collapseRelated = v) } },
            ui.toggle("Derived terms", s.collapseDerived) { v -> learning.updateSettings { it.copy(collapseDerived = v) } },
            ui.toggle("Translations", s.collapseTranslations) { v -> learning.updateSettings { it.copy(collapseTranslations = v) } },
            ui.toggle("References", s.collapseReferences) { v -> learning.updateSettings { it.copy(collapseReferences = v) } },
        ), gap)
        header("History")
        val limits = listOf(100, 1000, 2000, 3000, 4000, 5000, 6000, 10000, 20000, 30000, 40000, 50000, 60000, 100000)
        val remember = ui.expandableToggle(scope, "Remember words", s.historyEnabled, { enabled ->
            learning.updateSettings { it.copy(historyEnabled = enabled) }
        }) {
            column().apply {
                setPadding(gap, 0, gap, gap)
                limit("Words", learning.data.settings.historyLimit, limits, this) { v ->
                    learning.updateSettings { it.copy(historyLimit = v) }
                }
            }
        }
        body.line(ui.group(remember), gap)
    }

    private fun limit(title: String, value: Int, options: List<Int>, target: LinearLayout = body, save: (Int) -> Unit) {
        val index = options.indices.minBy { kotlin.math.abs(options[it] - value) }
        fun caption(i: Int) = "$title  ${"%,d".format(options[i])}"
        val label = ui.text(caption(index), Role.TITLE_MEDIUM)
        target.line(label, gap)
        target.line(NativeSlider(activity, ui.colors.pageControls).apply {
            max = options.lastIndex
            progress = index
            contentDescription = title
            stateDescription = caption(index)
            setOnSeekBarChangeListener(object : android.widget.SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(bar: android.widget.SeekBar, i: Int, user: Boolean) {
                    label.setText(caption(i))
                    bar.stateDescription = caption(i)
                }
                override fun onStartTrackingTouch(bar: android.widget.SeekBar) {}
                override fun onStopTrackingTouch(bar: android.widget.SeekBar) {}
            })
            onValueCommitted = { save(options[it]) }
        })
    }

    private var game = 0
    private var pool = emptyList<SavedWord>()
    private var turns = 0
    private var right = 0
    private fun practice() {
        val s = learning.data.settings
        body.line(row().apply {
            flex(ui.text("Learn", Role.TITLE_LARGE))
            addView(ui.action(Icon.RestartAlt, "Reset scores") { pending?.cancel(); confirm("Reset scores?") {
                learning.clearStudy()
                turns = 0
                right = 0
            } })
        }, gap)
        limit("Questions", s.quizLength, (3..50).toList()) { v ->
            learning.updateSettings { it.copy(quizLength = v) }
            body.post { if (page == Page.Learn) draw(true) }
        }
        body.line(ui.text("Practice words", Role.TITLE_MEDIUM), gap)
        body.line(ui.segments(listOf(SegmentOption("all", "All"), SegmentOption("history", "History"),
            SegmentOption("bookmarks", "Saved")), s.randomPool) { v ->
            learning.updateSettings { it.copy(randomPool = v) }
            pool = emptyList()
            turns = 0
            right = 0
            body.post { if (page == Page.Learn) draw() }
        })
        body.line(ui.segments(listOf(SegmentOption(0, "Quiz"), SegmentOption(1, "Cards"), SegmentOption(2, "Scramble")), game) {
            game = it
            turns = 0
            right = 0
            body.post { if (page == Page.Learn) draw() }
        }, gap)
        val target = learning.data.settings.quizLength
        if (turns >= target) {
            header("$right / $turns")
            body.line(ui.action(Icon.RestartAlt, "Play again") { turns = 0; right = 0; pool = emptyList(); draw() })
            return
        }
        pending = scope.launch {
            if (pool.isEmpty()) {
                val sample = mutableListOf<Entry>()
                if (learning.data.settings.randomPool == "all") repeat(24) {
                    try { library.random()?.let { sample += library.read(it) } }
                    catch (e: CancellationException) { throw e }
                    catch (_: Exception) { return@repeat }
                }
                pool = learning.pool(sample)
            }
            val words = when (game) {
                2 -> playableScrambleWords(pool)
                else -> pool.filter { it.clue.isNotBlank() }.distinctBy { it.title }
            }
            val word = words.randomOrNull()
            if (word == null || game == 0 && words.size < 2) {
                note("More words needed")
                return@launch
            }
            note("$right / $turns")
            var answered = false
            fun answer(correct: Boolean) {
                if (answered) return
                answered = true
                learning.answer(word.key, correct)
                turns++
                if (correct) right++
                header(if (correct) "Correct" else word.title)
                body.line(ui.action(Icon.Forward, "Next") { draw() })
                scroll?.let { it.post { it.fullScroll(View.FOCUS_DOWN) } }
            }
            when (game) {
                0 -> {
                    body.line(ui.text(word.clue, singleLine = false), gap)
                    val choices = words.filterNot { it.key == word.key }.shuffled().take(3) + word
                    choices.shuffled().forEach { choice ->
                        body.line(ui.button(choice.title) { answer(choice.key == word.key) })
                    }
                }
                1 -> {
                    header(word.title)
                    body.line(ui.action(Icon.Visibility, "Reveal") {
                        if (body.findViewWithTag<View>("clue") == null) {
                            body.line(ui.text(word.clue, singleLine = false).apply { tag = "clue" })
                            body.line(row().apply {
                                flex(ui.button("Again") { answer(false) })
                                flex(ui.button("Got it") { answer(true) })
                            })
                            body.line(ui.action(Icon.Forward, "Read") { open { library.savedWord(word) } })
                        }
                    })
                }
                2 -> {
                    header(scramble(word.title))
                    val guess = ui.field("Answer", suggestions = false)
                    body.line(guess, gap)
                    body.line(ui.action(Icon.Check, "Check") { answer(scrambleAnswerMatches(guess.text.toString(), word.title)) })
                }
            }
        }
    }
}
