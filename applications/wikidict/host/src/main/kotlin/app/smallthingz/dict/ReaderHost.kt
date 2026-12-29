package app.smallthingz.dict

import android.text.format.Formatter
import android.view.Gravity
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.view.inputmethod.EditorInfo
import android.widget.LinearLayout
import android.widget.ScrollView
import androidx.activity.ComponentActivity
import androidx.activity.addCallback
import androidx.core.widget.doAfterTextChanged
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.collectLatest
import smallthingz.ui.common.ScreenControls
import smallthingz.ui.common.SegmentOption
import smallthingz.ui.components.*
import smallthingz.ui.icons.MaterialRoundedIcon as Icon
import smallthingz.ui.text.NativeTypographyRole as Role

private enum class Page { Library, Search, Word, Saved, History, Learn, Settings }

internal class ReaderHost(
    private val activity: ComponentActivity, private val startup: ReaderStartup,
    private val edition: () -> Unit, private val file: () -> Unit,
) : DefaultLifecycleObserver {
    private val library get() = startup.stores!!.library
    private val learning get() = startup.stores!!.learning
    private val scope get() = activity.lifecycleScope
    private var page = Page.Library
    private var previous = Page.Search
    private var current: Entry? = null
    private var query = ""
    private var filter = ""
    private var address = ""
    private var adding = false
    private var mode = NativeThemeMode.SYSTEM
    private var pending: Job? = null
    private var resultsJob: Job? = null
    private var controls: ScreenControls? = null
    private lateinit var body: LinearLayout
    private lateinit var scroll: ScrollView
    private val ui get() = requireNotNull(controls)
    private val gap = (activity.resources.displayMetrics.density * 12).toInt()
    private val back = activity.onBackPressedDispatcher.addCallback(activity, false) {
        when {
            adding -> { adding = false; draw() }
            page == Page.Word -> go(previous)
            else -> go(home())
        }
    }

    init {
        activity.lifecycle.addObserver(this)
        scope.launch {
            var started = false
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
                        go(home())
                        if (library.sources.isNotEmpty()) library.refreshCatalogs()
                    } else if (started && page == Page.Library && !adding) {
                        delay(50)
                        draw(keepScroll = true)
                    }
                }
            }
        }
    }

    override fun onDestroy(owner: LifecycleOwner) { controls?.close() }
    private fun home() = if (library.dictionaries.isEmpty()) Page.Library else Page.Search
    private fun column() = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL }
    private fun row() = LinearLayout(activity).apply { gravity = Gravity.CENTER_VERTICAL }
    private fun LinearLayout.flex(view: View) = addView(view, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
    private fun LinearLayout.line(view: View, space: Int = 0) =
        addView(view, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = space })
    private fun header(label: String) = body.line(ui.text(label, Role.TITLE_LARGE), gap)
    private fun language(name: String) = ui.text(name, Role.BODY_MEDIUM, muted = true)
    private fun note(label: String) = body.line(ui.text(label.lineSequence().first(), Role.BODY_MEDIUM, muted = true), gap)
    private fun go(next: Page) {
        adding = false
        if (next == Page.Learn) pool = emptyList()
        page = next
        draw()
    }

    private fun draw(keepScroll: Boolean = false) {
        pending?.cancel()
        resultsJob?.cancel()
        val y = if (keepScroll && ::scroll.isInitialized) scroll.scrollY else 0
        controls?.close()
        mode = NativeThemeMode.valueOf(learning.data.settings.darkMode.uppercase())
        controls = ScreenControls(activity, mode)
        val root = column()
        body = column().apply { setPadding(gap, 0, gap, gap) }
        scroll = ScrollView(activity).apply { addView(body, MATCH_PARENT, WRAP_CONTENT) }
        root.addView(scroll, LinearLayout.LayoutParams(MATCH_PARENT, 0, 1f))
        back.isEnabled = page != home() || adding
        val dock = row().apply {
            nativePanel(ui.colors)
            fun tab(icon: Icon, label: String, target: Page) {
                flex(ui.action(icon, label) { go(target) })
            }
            tab(Icon.Save, "Saved", Page.Saved)
            tab(Icon.RestartAlt, "History", Page.History)
            tab(Icon.FormatListBulleted, "Dictionary", home())
            tab(Icon.PlayArrow, "Learn", Page.Learn)
            tab(Icon.Settings, "Settings", Page.Settings)
        }
        root.line(dock)
        ui.install(root)
        when (page) {
            Page.Library -> libraryPage()
            Page.Settings -> settings()
            Page.Search -> search()
            Page.Word -> article(requireNotNull(current))
            Page.Saved, Page.History -> saved(page == Page.History)
            Page.Learn -> practice()
        }
        if (y > 0) scroll.post { scroll.scrollTo(0, y) }
    }

    private fun confirm(label: String, remove: () -> Unit) {
        body.removeAllViews()
        header(label)
        body.line(row().apply {
            flex(ui.button("Cancel") { draw() })
            flex(ui.button("Confirm", true) { remove(); draw() })
        }, gap)
    }

    private fun libraryPage() {
        val idle = library.busy == null
        body.line(row().apply {
            flex(ui.text("Library", Role.TITLE_LARGE))
            addView(ui.action(Icon.Folder, "Import dictionary", idle, file))
            addView(ui.action(Icon.Loop, "Refresh", idle && library.sources.isNotEmpty()) { library.refreshCatalogs() })
        }, gap)
        library.initializationError?.let(::note)
        library.error?.let(::note)
        if (!idle || library.hasRetainedDownload) {
            body.line(ui.row(library.busy ?: "Download paused", library.transferDetail,
                ui.action(Icon.Close, "Cancel") { library.cancel() }))
            val colors = ui.colors
            val density = activity.resources.displayMetrics.density
            body.line(NativeDeterminateLinearProgress(activity, colors.primary, colors.field, density).apply {
                bind(library.progress.coerceIn(0f,1f), colors.primary, colors.field, density, 1L, false)
            })
        }
        if (library.sources.isEmpty()) {
            body.line(ui.group(ui.row("No catalogue", accessory = ui.button("Add catalogue", true) {
                adding = true
                draw()
            })), gap)
        } else {
            body.line(row().apply {
                flex(ui.text("Catalogues", Role.TITLE_MEDIUM))
                addView(ui.action(Icon.Add, "Add catalogue") { adding = true; draw() })
            })
            library.sources.forEach { url ->
                body.line(ui.row(if (url == Catalog.DEFAULT) "Wiktionary" else url, accessory = ui.action(Icon.Close, "Remove source", idle) { library.removeSource(url) }))
            }
        }
        if (adding) {
            val url = ui.field("HTTPS catalogue URL")
            url.setText(address)
            url.doAfterTextChanged { address = it.toString() }
            body.line(url, gap)
            body.line(row().apply {
                flex(ui.button("Cancel") { adding = false; draw() })
                flex(ui.button("Add", true) {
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
                ui.action(Icon.Delete, "Remove ${d.language}", idle) {
                    confirm("Remove ${d.language}?") { library.remove(d.id) }
                }) { go(Page.Search) })
        }
        if (library.catalog.isNotEmpty()) {
            val matches = column()
            val input = ui.field("Find a language or pair").apply { setText(filter) }
            body.line(input, gap)
            body.line(matches)
            fun show() {
                matches.removeAllViews()
                val terms = filter.trim().split(' ').filter { it.isNotEmpty() }
                val items = if (terms.isEmpty()) library.catalog else library.catalog.filter { item ->
                    terms.all { item.label.contains(it, ignoreCase = true) }
                }
                val hashes = library.dictionaries.map { it.id.substringBefore('-') }.toSet()
                paged(items, target = matches) { item ->
                    val installed = item.sha256 in hashes
                    ui.row(item.label, (item.packed.takeIf { it > 0 } ?: item.bytes)?.let { Formatter.formatShortFileSize(activity, it) },
                        ui.action(if (installed) Icon.Check else Icon.Save, if (installed) "Installed" else "Download ${item.label}",
                            idle && !installed) { library.download(item) })
                }
            }
            input.doAfterTextChanged {
                filter = it.toString()
                resultsJob?.cancel()
                resultsJob = scope.launch { delay(120); show() }
            }
            show()
        }
        library.emptyEditions.forEach { empty ->
            body.line(ui.row(empty.edition, "No entries", ui.action(Icon.Delete, "Remove summary") {
                library.removeEmptyEdition(empty.edition)
            }))
        }
        body.line(ui.button("Import edition folder", enabled = idle, click = edition), gap)
    }

    private fun <T> paged(items: List<T>, start: Int = 0, target: LinearLayout = body, make: (T) -> View) {
        val end = minOf(start + 40, items.size)
        for (i in start until end) target.line(make(items[i]))
        if (end < items.size) {
            lateinit var more: View
            more = ui.button("Show more") { target.removeView(more); paged(items, end, target, make) }
            target.line(more)
        }
    }

    private fun search() {
        val input = ui.field("Search all dictionaries").apply {
            imeOptions = EditorInfo.IME_ACTION_SEARCH
            setText(query)
            setSelection(query.length)
        }
        body.line(row().apply {
            flex(input)
            addView(ui.action(Icon.Loop, "Random word") { open { library.random() } })
            addView(ui.action(Icon.Folder, "Library") { go(Page.Library) })
        }, gap)
        val matches = column()
        body.line(matches, gap)
        var hits = emptyList<WordHit>()
        fun refresh() {
            resultsJob?.cancel()
            resultsJob = scope.launch {
                if (query.isNotEmpty()) delay(65)
                try {
                    hits = library.search(query)
                    matches.removeAllViews()
                    if (hits.isEmpty()) matches.line(ui.text("No matches", muted = true))
                    hits.forEach { hit ->
                        matches.line(ui.row(hit.title, accessory = language(hit.language)) { open { hit } })
                    }
                } catch (e: CancellationException) { throw e }
                catch (_: Exception) { note("Search failed") }
            }
        }
        input.doAfterTextChanged { query = it.toString(); refresh() }
        input.setOnEditorActionListener { _, _, _ ->
            open { library.search(query, 1).firstOrNull() }
            true
        }
        refresh()
    }

    private fun open(resolve: suspend () -> WordHit?) {
        pending?.cancel()
        pending = scope.launch {
            try {
                val hit = resolve()
                if (hit == null) { note("Word unavailable"); return@launch }
                val entry = library.read(hit)
                previous = page
                current = entry
                learning.record(entry)
                library.rememberWord(hit)
                go(Page.Word)
            } catch (e: CancellationException) { throw e }
            catch (_: Exception) { note("Unable to open word") }
        }
    }

    private fun article(entry: Entry) {
        val hit = entry.origin
        body.line(row().apply {
            addView(ui.action(Icon.ArrowBack, "Back") { go(previous) })
            flex(ui.text(hit.title, Role.HEADLINE_MEDIUM))
            addView(language(hit.language))
            val saved = learning.isBookmarked(entry)
            addView(ui.action(if (saved) Icon.Check else Icon.Save, if (saved) "Unsave" else "Save") {
                learning.toggleBookmark(entry)
                draw(true)
            })
        }, gap)
        val prefs = learning.data.settings
        for (section in entry.sections) {
            header(section.title)
            var number = 0
            val details = mutableListOf<View>()
            section.lines.filter { it.tag < 4 }.forEach { line ->
                val text = if (line.tag == 2) "${++number}. ${line.text}" else line.text
                val example = line.tag == 3
                val view = ui.text(text, if (example) Role.BODY_MEDIUM else Role.BODY_LARGE, false, example)
                if (example) {
                    details += view
                    if (prefs.collapseDetails) view.visibility = View.GONE
                }
                body.line(view, gap)
            }
            if (details.isNotEmpty()) body.line(ui.button("Examples") {
                details.forEach { it.visibility = if (it.visibility == View.GONE) View.VISIBLE else View.GONE }
            })
            section.lines.filter { it.tag >= 4 }.groupBy { it.tag }.forEach { (tag, lines) ->
                val label = listOf("Etymology", "Pronunciation", "Headword", "Synonyms", "Antonyms")[tag-4]
                val folded = when (tag) { 4 -> prefs.collapseEtymology; 5 -> prefs.collapsePronunciation; 6 -> prefs.collapseHeadwords; 7 -> prefs.collapseSynonyms; else -> prefs.collapseAntonyms }
                val block = column()
                fun expand() {
                    if (block.childCount == 0) lines.forEach { block.line(ui.text(it.text, singleLine = false), gap) }
                    block.visibility = View.VISIBLE
                }
                block.visibility = View.GONE
                if (!folded) expand()
                body.line(ui.row(label, accessory = ui.action(Icon.ArrowDropDown, label) {
                    if (block.visibility == View.GONE) expand() else block.visibility = View.GONE
                }))
                body.line(block)
            }
        }
    }
    private fun saved(history: Boolean) {
        body.line(row().apply {
            flex(ui.text(if (history) "History" else "Saved", Role.TITLE_LARGE))
            if (history && learning.data.history.isNotEmpty()) addView(ui.button("Clear history") {
                confirm("Clear history?", learning::clearHistory)
            })
        }, gap)
        val words = if (history) learning.data.history else learning.data.bookmarks
        if (words.isEmpty()) note("No words")
        paged(words) { word ->
            ui.row(word.title, accessory = row().apply {
                addView(language(word.language.orEmpty()))
                addView(ui.action(Icon.Delete, "Remove ${word.title}") {
                    if (history) learning.removeHistory(word.key) else learning.removeBookmark(word.key)
                    draw(true)
                })
            }) { open { library.savedWord(word) } }
        }
    }

    private fun settings() {
        val s = learning.data.settings
        fun selected() = NativeThemeMode.valueOf(learning.data.settings.darkMode.uppercase())
        header("Settings")
        body.line(ui.group(ui.row("Dictionaries") { go(Page.Library) }), gap)
        body.line(ui.themeSelector(::selected) { choice ->
            learning.updateSettings { it.copy(darkMode = choice.name.lowercase()) }
            body.post { if (!activity.isDestroyed && page == Page.Settings) draw(true) }
        }, gap)
        header("Collapse when opening a word")
        body.line(ui.group(
            ui.toggle("Examples", s.collapseDetails) { v -> learning.updateSettings { it.copy(collapseDetails = v) } },
            ui.toggle("Pronunciation", s.collapsePronunciation) { v -> learning.updateSettings { it.copy(collapsePronunciation = v) } },
            ui.toggle("Etymology", s.collapseEtymology) { v -> learning.updateSettings { it.copy(collapseEtymology = v) } },
            ui.toggle("Headword forms", s.collapseHeadwords) { v -> learning.updateSettings { it.copy(collapseHeadwords = v) } },
            ui.toggle("Synonyms", s.collapseSynonyms) { v -> learning.updateSettings { it.copy(collapseSynonyms = v) } },
            ui.toggle("Antonyms", s.collapseAntonyms) { v -> learning.updateSettings { it.copy(collapseAntonyms = v) } },
        ), gap)
        header("History")
        body.line(ui.group(ui.toggle("Remember words", s.historyEnabled) { v ->
            learning.updateSettings { it.copy(historyEnabled = v) }
        }), gap)
        val limits = listOf(100, 1000, 2000, 3000, 4000, 5000, 6000, 10000, 20000, 30000, 40000, 50000, 60000, 100000)
        limit("Words", s.historyLimit, limits) { v -> learning.updateSettings { it.copy(historyLimit = v) } }
    }

    private fun limit(title: String, value: Int, options: List<Int>, save: (Int) -> Unit) {
        val index = options.indices.minBy { kotlin.math.abs(options[it] - value) }
        fun caption(i: Int) = "$title  ${"%,d".format(options[i])}"
        val label = ui.text(caption(index), Role.TITLE_MEDIUM)
        body.line(label, gap)
        body.line(NativeSlider(activity, ui.colors.pageControls).apply {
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
            addView(ui.button("Reset scores") { pending?.cancel(); confirm("Reset scores?") {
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
            body.line(ui.button("Play again", true) { turns = 0; right = 0; pool = emptyList(); draw() })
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
                body.line(ui.button("Next", true) { draw() })
                scroll.post { scroll.fullScroll(View.FOCUS_DOWN) }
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
                    body.line(ui.button("Reveal") {
                        if (body.findViewWithTag<View>("clue") == null) {
                            body.line(ui.text(word.clue, singleLine = false).apply { tag = "clue" })
                            body.line(row().apply {
                                flex(ui.button("Again") { answer(false) })
                                flex(ui.button("Got it") { answer(true) })
                            })
                            body.line(ui.button("Read") { open { library.savedWord(word) } })
                        }
                    })
                }
                2 -> {
                    header(scramble(word.title))
                    val guess = ui.field("Answer")
                    body.line(guess, gap)
                    body.line(ui.button("Check") { answer(scrambleAnswerMatches(guess.text.toString(), word.title)) })
                }
            }
        }
    }
}
