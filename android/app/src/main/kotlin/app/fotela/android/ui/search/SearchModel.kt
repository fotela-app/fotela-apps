package app.fotela.android.ui.search

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.fotela.android.data.Library
import app.fotela.android.ui.photos.Dates
import app.fotela.server.ServerException
import java.io.IOException
import java.time.YearMonth
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import uniffi.fotela_app_core.Candidate
import uniffi.fotela_app_core.Filter
import uniffi.fotela_app_core.Found
import uniffi.fotela_app_core.Kind
import uniffi.fotela_app_core.NamedPerson
import uniffi.fotela_app_core.SearchFailure
import uniffi.fotela_app_core.SearchFilters
import uniffi.fotela_app_core.SearchProgress
import uniffi.fotela_app_core.SearchState
import uniffi.fotela_app_core.TimelineItem
import uniffi.fotela_app_core.search
import uniffi.fotela_app_core.searchDatesBackwards
import uniffi.fotela_app_core.searchFailure

/**
 * Everything Search knows: the words, the filters, the photos found and the names that match. It
 * outlives the screen, so the words are still there after another tab or a photo was looked at.
 * The words go into the request and nowhere else: not into a log, a message or a saved state.
 *
 * Only the main thread calls it. [rest] is how long the words rest before photos are searched for,
 * [recheck] how long to wait before reading again whether search can be used.
 */
class SearchModel(private val dates: Dates = Dates(), private val rest: Long = REST_MILLIS, private val recheck: Long = RECHECK_MILLIS) : ViewModel() {
    /** What the field holds. */
    var query by mutableStateOf("")
        private set

    var filters by mutableStateOf(NO_FILTERS)
        private set

    /** Whether the server finds photos by what is in them; until it has answered, only names are searched. */
    var canSearch by mutableStateOf(false)
        private set

    /** The library's named people, for the Person filter; none when it has no faces or they cannot be read. */
    var people by mutableStateOf<List<NamedPerson>>(emptyList())
        private set

    /** Null until search was asked whether it can be used. */
    var standing by mutableStateOf<SearchState?>(null)
        private set

    /** Goes up when the state is to be read again. */
    var rewatch by mutableIntStateOf(0)
        private set

    /** The photos searched for, ranked, as far as they were read. */
    var items by mutableStateOf<List<TimelineItem>>(emptyList())
        private set
    private var next by mutableStateOf<String?>(null)

    /** The photos the filters allow that search has not looked at yet, or could not read. */
    var waiting by mutableStateOf(0L)
        private set

    /** How many of the photos, the first, are likely matches; null: all. */
    private var likely by mutableStateOf<Int?>(null)

    /** The less likely matches were asked for. */
    var everything by mutableStateOf(false)
        private set

    /** The first page of this search is in. */
    var shown by mutableStateOf(false)
        private set
    var loadingMore by mutableStateOf(false)
        private set

    /** Why the search failed. */
    var failed by mutableStateOf<IOException?>(null)
        private set

    var found by mutableStateOf(NOTHING_FOUND)
        private set

    /** The album covers by album id. */
    var covers by mutableStateOf<Map<String, TimelineItem>>(emptyMap())
        private set

    /** Why the names could not be read. */
    var namesProblem by mutableStateOf<IOException?>(null)
        private set

    /** The first photos of the best tag; null while they are read. */
    var tagItems by mutableStateOf<List<TimelineItem>?>(null)
        private set
    var tagProblem by mutableStateOf<IOException?>(null)
        private set

    var backwards by mutableStateOf(false)
        private set

    private class Asked(val library: Library, val words: String, val filters: SearchFilters)

    private var library: Library? = null
    private var rested by mutableStateOf("")
    private var candidates = emptyList<Candidate>()
    private var generation = 0
    private var asked: Asked? = null
    private var previewing: String? = null
    private var restJob: Job? = null
    private var searchJob: Job? = null
    private var moreJob: Job? = null
    private var namesJob: Job? = null
    private var matchJob: Job? = null
    private var previewJob: Job? = null
    private val reads = ArrayList<Job>()

    val trimmed: String get() = rested.trim()

    /** How many photos are likely matches; every one when the server does not say. */
    val likelyCount: Int get() = likely ?: Int.MAX_VALUE

    /** The photos shown: the likely ones, and the rest once asked for. */
    val shownItems: List<TimelineItem> get() = if (everything) items else items.take(likelyCount)

    /** More likely matches are still to come. */
    val moreLikely: Boolean get() = !everything && items.size < likelyCount && next != null

    /** Less likely matches are there, or still to come. */
    val lessLikely: Boolean get() = !everything && !moreLikely && (items.size > likelyCount || next != null)

    /** More of the photos can be read, which "Show more" does. */
    val more: Boolean get() = next != null

    val filtersOn: Int get() = listOf(filters.from != null, filters.to != null, filters.person != null, filters.favorite).count { it }

    /**
     * The library whose photos are searched. After something changed in it all is read again, and
     * what was found stays until then. Another library starts afresh; the words stay.
     */
    fun bind(now: Library) {
        val before = library
        library = now
        val same = before != null && before.slug == now.slug && before.client === now.client
        if (!same) {
            reads.forEach(Job::cancel)
            reads.clear()
            canSearch = false
            standing = null
            people = emptyList()
            filters = NO_FILTERS
            backwards = false
            forgetNames()
            restart()
        }
        if (!same || before.round != now.round) {
            reads.forEach(Job::cancel)
            reads.clear()
            reads += viewModelScope.launch { readFeatures(now) }
            reads += viewModelScope.launch { readPeople(now) }
            if (shown) readAgain(now) else if (failed != null) restart()
            namesJob?.cancel()
            namesJob = viewModelScope.launch { readNames(now) }
        }
    }

    /** Somebody logged out: what they typed and found is not there for the next person. */
    fun forget() {
        reads.forEach(Job::cancel)
        reads.clear()
        listOf(restJob, namesJob, matchJob).forEach { it?.cancel() }
        library = null
        query = ""
        rested = ""
        filters = NO_FILTERS
        backwards = false
        canSearch = false
        standing = null
        people = emptyList()
        asked = null
        forgetNames()
        restart()
    }

    private fun forgetNames() {
        matchJob?.cancel()
        candidates = emptyList()
        covers = emptyMap()
        namesProblem = null
        found = NOTHING_FOUND
        preview(null)
    }

    /**
     * Reads whether search can be used, and while it is being checked reads it again, as long as
     * the caller lets it run: the answer changes without anyone asking.
     */
    suspend fun watch() {
        val now = library ?: return
        if (!canSearch) return
        while (true) {
            try {
                val read = now.client.searchState(now.slug)
                if (library !== now) return
                noteStanding(read)
                if (read.ready || !read.checking) return
            } catch (_: IOException) {
                // Not knowing is not "cannot be used": a search is still tried, and says what failed.
                if (standing == null) noteStanding(UNKNOWN)
                return
            }
            delay(recheck)
        }
    }

    /** The field changed. Photos are searched for once the words rest; emptied words clear at once. */
    fun type(text: String) {
        query = text
        match()
        restJob?.cancel()
        if (text.isBlank()) {
            setWords("")
        } else if (text.trim() != trimmed) {
            restJob = viewModelScope.launch {
                delay(rest)
                setWords(text)
            }
        }
    }

    /** The keyboard's search key: search for what is typed now. */
    fun submit() {
        restJob?.cancel()
        setWords(query)
    }

    fun setFrom(day: String?) = filter(filters.copy(from = day))

    fun setTo(day: String?) = filter(filters.copy(to = day))

    fun setPerson(id: String?) = filter(filters.copy(person = id))

    fun setFavourite(on: Boolean) = filter(filters.copy(favorite = on))

    /** Searches again from the start: after a failure. */
    fun again() = restart()

    /** The next page of results is added to the photos. */
    fun showMore() {
        val ask = asked ?: return
        val after = next ?: return
        if (loadingMore) return
        val gen = generation
        loadingMore = true
        moreJob = viewModelScope.launch {
            try {
                val page = ask.library.client.search(ask.library.slug, ask.words, ask.filters, after)
                if (gen != generation) return@launch
                val have = items.mapTo(HashSet()) { it.id }
                items = items + page.items.filter { it.id !in have }
                next = if (page.more) page.next else null
            } catch (e: IOException) {
                if (gen == generation) fail(e, gen, ask, 0)
            } finally {
                if (gen == generation) loadingMore = false
            }
        }
    }

    /** The rest of the photos, after the likely ones. */
    fun showLessLikely() {
        everything = true
        if (items.size <= likelyCount && next != null) showMore()
    }

    private fun filter(new: SearchFilters) {
        filters = new
        backwards = searchDatesBackwards(new)
        restart()
    }

    private fun setWords(text: String) {
        val changed = text.trim() != trimmed
        rested = text
        if (changed) restart()
    }

    private fun noteStanding(read: SearchState) {
        val was = standing?.ready
        standing = read
        if (read.ready && was != true) {
            restart()
        } else if (!read.ready) {
            generation++
            searchJob?.cancel()
            moreJob?.cancel()
            loadingMore = false
        }
    }

    /** Forgets the photos and, where search can be used and there are words, asks for the first page. */
    private fun restart() {
        searchJob?.cancel()
        moreJob?.cancel()
        val gen = ++generation
        items = emptyList()
        next = null
        waiting = 0
        likely = null
        everything = false
        shown = false
        failed = null
        loadingMore = false
        val now = library ?: return
        if (!canSearch || standing?.ready != true || trimmed.isEmpty() || backwards) return
        val ask = Asked(now, trimmed, filters)
        asked = ask
        searchJob = viewModelScope.launch { first(gen, ask, 0) }
    }

    /** Reads the photos found again, as many as are there, in place of them once all are in. */
    private fun readAgain(now: Library) {
        searchJob?.cancel()
        moreJob?.cancel()
        loadingMore = false
        val gen = ++generation
        val ask = Asked(now, trimmed, filters)
        asked = ask
        val wanted = items.size
        searchJob = viewModelScope.launch {
            try {
                val all = LinkedHashMap<String, TimelineItem>()
                var after: String? = null
                do {
                    val page = now.client.search(now.slug, ask.words, ask.filters, after)
                    page.items.forEach { all.putIfAbsent(it.id, it) }
                    after = if (page.more) page.next else null
                    if (gen != generation) return@launch
                    if (all.size >= wanted || after == null) {
                        items = all.values.toList()
                        next = after
                        waiting = page.waiting.toLong()
                        likely = page.likely?.coerceAtMost(Int.MAX_VALUE.toULong())?.toInt()
                        return@launch
                    }
                } while (true)
            } catch (_: IOException) {
                // What was found stays; asking for more of it says what is the matter.
            }
        }
    }

    private suspend fun first(gen: Int, ask: Asked, startOvers: Int) {
        try {
            val page = ask.library.client.search(ask.library.slug, ask.words, ask.filters, null)
            if (gen != generation) return
            items = page.items
            next = if (page.more) page.next else null
            waiting = page.waiting.toLong()
            likely = page.likely?.coerceAtMost(Int.MAX_VALUE.toULong())?.toInt()
            everything = false
            shown = true
        } catch (e: IOException) {
            if (gen == generation) fail(e, gen, ask, startOvers)
        }
    }

    /**
     * What a failed search does by its status and code: search moved to another model, so it is
     * asked again from the start, twice at most; search cannot be used now, so its state says why;
     * else the failure is shown.
     */
    private suspend fun fail(e: IOException, gen: Int, ask: Asked, startOvers: Int) {
        val server = e as? ServerException
        when (searchFailure((server?.status ?: 0).toUShort(), server?.code)) {
            SearchFailure.START_OVER -> if (startOvers < MAX_START_OVERS) {
                items = emptyList()
                next = null
                shown = false
                loadingMore = false
                first(gen, ask, startOvers + 1)
            } else {
                giveUp(e)
            }
            SearchFailure.OFF -> {
                val read = try {
                    ask.library.client.searchState(ask.library.slug)
                } catch (_: IOException) {
                    null
                }
                if (gen != generation) return
                // Still ready, or unreadable: it changed in between, and asking again at once would do the same.
                if (read != null && !read.ready) {
                    noteStanding(read)
                    if (read.checking) rewatch++
                } else {
                    giveUp(e)
                }
            }
            else -> giveUp(e)
        }
    }

    private fun giveUp(e: IOException) {
        failed = e
        shown = false
        items = emptyList()
        next = null
        loadingMore = false
    }

    private suspend fun readFeatures(now: Library) {
        try {
            val can = now.client.canSearch()
            if (library?.client !== now.client) return
            if (can != canSearch) {
                canSearch = can
                restart()
            }
        } catch (_: IOException) {
            // As it was: the names are searched in any case, and this is read again with the next change.
        }
    }

    private suspend fun readPeople(now: Library) {
        val named = try {
            if (now.client.facesState(now.slug).enabled) now.client.namedPeople(now.slug) else emptyList()
        } catch (_: ServerException) {
            emptyList()
        } catch (_: IOException) {
            return
        }
        if (library?.client !== now.client) return
        people = named
        // Somebody merged or removed since: a filter nobody can see would hide photos.
        if (filters.person != null && named.none { it.personId == filters.person }) setPerson(null)
    }

    /** Reads the library's tags, albums and months, which the names are matched against. */
    private suspend fun readNames(now: Library) {
        try {
            val read = coroutineScope {
                val tags = async { now.client.tags(now.slug) }
                val albums = async { now.client.albums(now.slug) }
                val months = async { now.client.months(now.slug) }
                Triple(tags.await(), albums.await(), months.await())
            }
            val (tags, albums, months) = read
            candidates = withContext(Dispatchers.Default) {
                tags.map { Candidate(Kind.TAG, it.name, it.name, it.count) } +
                    albums.map { Candidate(Kind.ALBUM, it.albumId, it.title, it.count) } +
                    months.map { Candidate(Kind.MONTH, it.month, dates.month(YearMonth.parse(it.month)), it.count) }
            }
            covers = albums.mapNotNull { a -> a.cover?.let { a.albumId to it } }.toMap()
            namesProblem = null
            previewing = null
            match()
        } catch (e: IOException) {
            namesProblem = e
        }
    }

    /** Matches the names with the field, with every letter typed. A newer match replaces an older. */
    private fun match() {
        matchJob?.cancel()
        val typed = query
        val among = candidates
        matchJob = viewModelScope.launch {
            val now = if (typed.isBlank()) NOTHING_FOUND else withContext(Dispatchers.Default) { search(typed, among) }
            found = now
            preview(now.bestTag)
        }
    }

    private fun preview(tag: String?) {
        if (tag == previewing) return
        previewJob?.cancel()
        previewing = tag
        tagItems = null
        tagProblem = null
        val now = library
        if (tag == null || now == null) return
        previewJob = viewModelScope.launch {
            try {
                tagItems = now.client.first(now.slug, Filter.Tag(tag), PREVIEW)
            } catch (e: IOException) {
                tagProblem = e
            }
        }
    }

    private companion object {
        const val REST_MILLIS = 500L
        const val RECHECK_MILLIS = 5_000L
        const val MAX_START_OVERS = 2
        const val PREVIEW = 12
        val NO_FILTERS = SearchFilters(null, null, null, false)
        val NOTHING_FOUND = Found(emptyList(), emptyList(), emptyList(), null)
        val UNKNOWN = SearchState(true, null, false, "", "", SearchProgress(0uL, 0uL, 0uL, false, null), null)
    }
}
