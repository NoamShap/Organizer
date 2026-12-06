package com.organizer.data

import com.organizer.core.ActionItem
import com.organizer.core.DEFAULT_CATEGORIES
import com.organizer.core.DailyBrief
import com.organizer.core.ImportanceCategory
import com.organizer.core.Level
import com.organizer.core.Planner
import com.organizer.core.PlannerSettings
import com.organizer.core.ProjectDef
import com.organizer.core.Projects
import com.organizer.core.NotRelevant
import com.organizer.core.Rules
import com.organizer.core.SourceItem
import com.organizer.core.SourceType
import com.organizer.core.Status
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.datetime.Clock
import kotlinx.datetime.Instant
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toInstant
import kotlinx.datetime.toLocalDateTime
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/** Platform services. Each platform (Android, desktop, iOS) provides its own implementation. */
interface Platform {
    /** OAuth access token for [scopes]; null if the user must sign in. [interactive] may show UI. */
    suspend fun accessToken(scopes: List<String>, interactive: Boolean): String?
    /** Revokes Google access and forgets the account on this device. */
    suspend fun signOut(token: String?)
    /** Drops a cached access token that Google rejected, so the next request gets a fresh one. */
    suspend fun forgetToken(token: String) {}
    /** Encrypted storage of the app state (encryption key held by the OS key store). */
    suspend fun loadState(): ByteArray?
    suspend fun saveState(bytes: ByteArray)
    suspend fun clearState()
    fun speak(text: String, hebrew: Boolean)
    fun stopSpeaking()
    fun openLink(url: String)
    /** Opens a new email in the user's mail app (Gmail if installed), pre-filled. Nothing is sent by this app. */
    fun composeEmail(to: List<String>, cc: List<String>, subject: String, body: String) {}
    /** Opens a link letting the user pick the app (Gmail, a browser, another mail app). */
    fun openLinkWithChooser(url: String, title: String) = openLink(url)
    fun systemLanguageIsHebrew(): Boolean
    fun setScreenSecure(secure: Boolean)
    fun scheduleMorningSync(minuteOfDay: Int)
    val supportsGoogle: Boolean
    val platformName: String
}

@Serializable
enum class LanguageMode { SYSTEM, ENGLISH, HEBREW }

@Serializable
data class LocalNote(
    val id: String,
    val text: String,
    val level: Level? = null,
    /** Fixed time (makes it a timed item), minutes from midnight. */
    val fixedStart: Int? = null,
    val fixedEnd: Int? = null,
    val notBefore: Int? = null,
    val notAfter: Int? = null,
    /** ISO date the fixed time applies to; null = every day until done. */
    val date: String? = null,
)

@Serializable
data class AppState(
    val accountEmail: String? = null,
    val isWorkspace: Boolean = false,
    val enabledSources: Set<SourceType> = setOf(SourceType.GMAIL, SourceType.CALENDAR, SourceType.TASKS, SourceType.LOCAL_NOTES),
    /** null = use the calendars selected in Google Calendar. */
    val selectedCalendarIds: Set<String>? = null,
    val settings: PlannerSettings = PlannerSettings(),
    val categories: List<ImportanceCategory> = DEFAULT_CATEGORIES,
    val language: LanguageMode = LanguageMode.SYSTEM,
    val appLock: Boolean = true,
    val blockScreenshots: Boolean = true,
    val morningMinute: Int = 7 * 60,
    val localNotes: List<LocalNote> = emptyList(),
    /** Long-term projects (detected and user-defined); persist across days. */
    val projects: List<ProjectDef> = emptyList(),
    val statuses: Map<String, Status> = emptyMap(),
    val statusDays: Map<String, String> = emptyMap(),
    val levelOverrides: Map<String, Level> = emptyMap(),
    /** Planned items from Google sources only (titles, links, times; no email text). */
    val cachedItems: List<ActionItem> = emptyList(),
    val cachedDate: String? = null,
    val lastSync: Long? = null,
    val sourceErrors: Map<SourceType, String> = emptyMap(),
    val onboarded: Boolean = false,
    /** Today screen: group items under their projects (true) or list them by time (false). */
    val groupByProject: Boolean = true,
    /** Project frames the user collapsed on the Today screen. */
    val collapsedProjects: Set<String> = emptySet(),
    /** Items the user moved: item id -> project id ("" = no project). */
    val itemProjects: Map<String, String> = emptyMap(),
    /** Learned from moves: similar items (same normalized title) -> project id ("" = no project). */
    val titleProjects: Map<String, String> = emptyMap(),
    /**
     * Google Tasks changes not yet confirmed by Google: "listId/taskId" -> done. Kept until Google accepts them,
     * so a tick made offline, before permission was given, or on an older build still completes the task.
     */
    val pendingTaskWrites: Map<String, Boolean> = emptyMap(),
)

data class UiState(
    val app: AppState = AppState(),
    val brief: DailyBrief? = null,
    val syncing: Boolean = false,
    val calendars: List<CalendarInfo> = emptyList(),
    val message: String? = null,
    val loaded: Boolean = false,
    /** Last sign-in or sync problem, shown on the Sources screen until the next success. */
    val lastError: String? = null,
    /** Email open in the in-app reader (null = closed); loadingEmail while it is fetched. */
    val email: EmailView? = null,
    val loadingEmail: Boolean = false,
)

/** Shared app logic: state, sync, planning, persistence. UI observes [state]. */
class AppModel(
    private val platform: Platform,
    private val google: GoogleClient,
    private val scope: CoroutineScope,
    private val clock: () -> Long = { Clock.System.now().toEpochMilliseconds() },
) {
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }
    private val mutex = Mutex()
    private val _state = MutableStateFlow(UiState())
    val state: StateFlow<UiState> = _state.asStateFlow()
    val zone: TimeZone get() = TimeZone.currentSystemDefault()

    val hebrew: Boolean
        get() = when (_state.value.app.language) {
            LanguageMode.HEBREW -> true
            LanguageMode.ENGLISH -> false
            LanguageMode.SYSTEM -> platform.systemLanguageIsHebrew()
        }

    fun load() = scope.launch { loadNow() }

    /** Loads the encrypted state once; later calls do nothing. */
    suspend fun loadNow() = mutex.withLock {
        if (_state.value.loaded) return@withLock
        val app = runCatching { platform.loadState()?.let { json.decodeFromString(AppState.serializer(), it.decodeToString()) } }
            .getOrNull() ?: AppState()
        _state.value = UiState(app = prune(app), loaded = true)
        platform.setScreenSecure(app.blockScreenshots)
        replan()
    }

    private fun today(): LocalDate = Instant.fromEpochMilliseconds(clock()).toLocalDateTime(zone).date

    /** Drops statuses older than 14 days so local state stays small. */
    private fun prune(app: AppState): AppState {
        val cutoff = today().toEpochDays() - 14
        val keep = app.statusDays.filterValues { runCatching { LocalDate.parse(it).toEpochDays() >= cutoff }.getOrDefault(false) }
        return app.copy(statuses = app.statuses.filterKeys { it in keep }, statusDays = keep)
    }

    private suspend fun persist() {
        platform.saveState(json.encodeToString(AppState.serializer(), _state.value.app).encodeToByteArray())
    }

    private fun update(block: (AppState) -> AppState) {
        _state.value = _state.value.copy(app = block(_state.value.app))
        replan()
        scope.launch { mutex.withLock { persist() } }
    }

    /** Recomputes the brief from cached Google items plus local notes. Works offline. */
    fun replan() {
        val app = _state.value.app
        val today = today()
        val google = if (app.cachedDate == today.toString()) app.cachedItems else emptyList()
        val local = Planner.extract(localNoteItems(app, today), app.categories, app.settings, today, app.projects)
        // Keep each item's project if it still exists; otherwise re-link by title (after the user edits projects).
        val visible = app.projects.filter { !it.hidden }
        val shown = (google + local).filterNot { a ->
            Rules.isNotRelevant(app.settings.notRelevant, a.id, a.source, a.from, a.matchKey.ifBlank { Rules.matchKey(a.title) })
        }
        val visibleIds = visible.map { it.id }.toSet()
        val linked = shown.map { a ->
            val keep = visible.any { it.id == a.project }
            val auto = if (keep) a else a.copy(project = Projects.match(visible, "${a.title}\n${a.reason}")?.id)
            // The user's own moves win: this exact item first, then similar items learned from earlier moves.
            val key = a.matchKey.ifBlank { Rules.matchKey(a.title) }
            val chosen = app.itemProjects[a.id] ?: app.titleProjects[key]
            when {
                chosen == null -> auto
                chosen.isEmpty() -> auto.copy(project = null)
                chosen in visibleIds -> auto.copy(project = chosen)
                else -> auto
            }
        }
        val brief = Planner.plan(linked, app.statuses, app.levelOverrides, app.settings, clock(), zone, app.projects)
        _state.value = _state.value.copy(brief = brief)
    }

    private fun localNoteItems(app: AppState, today: LocalDate): List<SourceItem> {
        if (SourceType.LOCAL_NOTES !in app.enabledSources) return emptyList()
        return app.localNotes.filter { it.date == null || it.date == today.toString() }.map { n ->
            fun at(min: Int) = LocalDateTime(today.year, today.month, today.dayOfMonth, min / 60, min % 60).toInstant(zone).toEpochMilliseconds()
            SourceItem(
                id = "note:${n.id}", source = SourceType.LOCAL_NOTES, title = n.text,
                start = n.fixedStart?.let(::at), end = (n.fixedEnd ?: n.fixedStart?.plus(30))?.let(::at),
                notBefore = n.notBefore, notAfter = n.notAfter, userLevel = n.level,
            )
        }
    }

    // ---------------- Google sync ----------------

    private fun googleSources(app: AppState) = app.enabledSources.filter { it != SourceType.LOCAL_NOTES }.toSet()

    /** Signs in (if needed) with the read-only scopes of the enabled sources. */
    fun connect() = scope.launch { sync(interactive = true) }

    fun sync(interactive: Boolean = false) = scope.launch { syncNow(interactive) }

    suspend fun syncNow(interactive: Boolean): Boolean {
        if (!platform.supportsGoogle) {
            message("Google sign-in is not available on ${platform.platformName} yet."); return false
        }
        val app = _state.value.app
        val sources = googleSources(app).let { s -> if (!app.isWorkspace) s - SourceType.KEEP else s }
        if (sources.isEmpty()) { replan(); return true }
        _state.value = _state.value.copy(syncing = true, message = null)
        try {
            val scopes = Scopes.forSources(sources + SourceType.LOCAL_NOTES)
            var tk = platform.accessToken(scopes, interactive)
            // Google Play services can hand back a cached token that Google no longer accepts
            // (for example after the OAuth client changed). Check it once, and on 401 fetch a fresh one.
            var account: Account? = null
            if (tk != null) {
                val first = runCatching { google.account(tk) }
                account = first.getOrNull()
                if ((first.exceptionOrNull() as? GoogleApiException)?.code == 401) {
                    platform.forgetToken(tk)
                    tk = platform.accessToken(scopes, interactive)
                    if (tk != null) {
                        val second = runCatching { google.account(tk) }
                        account = second.getOrNull()
                        val err = second.exceptionOrNull() as? GoogleApiException
                        if (err?.code == 401) {
                            platform.forgetToken(tk)
                            throw IllegalStateException(
                                "Google rejected the sign-in (401: ${err.message}). Tap Disconnect, then Connect Google " +
                                    "account again. If it repeats, check that the Android client in Google Cloud uses " +
                                    "package com.organizer.app."
                            )
                        }
                    }
                }
            }
            val token = tk
            if (token == null) {
                val m = if (interactive) "Sign-in did not return access." else "Open Sources to connect your Google account."
                _state.value = _state.value.copy(lastError = m)
                message(m)
                return false
            }
            val workspace = account?.isWorkspace ?: app.isWorkspace
            val today = today()
            val items = mutableListOf<SourceItem>()
            val errors = mutableMapOf<SourceType, String>()
            var calendars = _state.value.calendars

            suspend fun fetch(type: SourceType, block: suspend () -> List<SourceItem>) {
                if (type !in sources) return
                runCatching { items += block() }.onFailure { errors[type] = it.message ?: "failed" }
            }
            fetch(SourceType.CALENDAR) {
                calendars = google.calendars(token)
                val selected = app.selectedCalendarIds
                val use = if (selected == null) calendars.filter { it.selectedInGoogle || it.primary } else calendars.filter { it.id in selected }
                google.events(token, use, today, zone)
            }
            fetch(SourceType.GMAIL) { google.gmail(token, account?.email ?: app.accountEmail ?: "0", app.settings.emailDays) }
            fetch(SourceType.TASKS) { google.tasks(token) }
            if (workspace) fetch(SourceType.KEEP) { google.keep(token) }

            // Rules run here; the email and note text in `items` is dropped after this point.
            val allForProjects = items + localNoteItems(app, today)
            val projects = Projects.detect(allForProjects, app.projects, today.toString(), today.toEpochDays())
            val email = account?.email ?: app.accountEmail
            val names = app.settings.myNames + (email?.substringBefore('@')?.split('.', '_', '-')?.filter { it.length >= 3 } ?: emptyList())
            val actions = Planner.extract(items, app.categories, app.settings.copy(myNames = names), today, projects)
            // Tasks ticked here that are still open in Google (an older build, offline, or a failed call):
            // queue them so they are completed in Google Tasks too.
            val stale = if (app.settings.tasksWriteBack && SourceType.TASKS !in errors) items.filter { s ->
                s.source == SourceType.TASKS && s.externalRef.isNotBlank() &&
                    _state.value.app.statuses[s.id] == Status.DONE && s.externalRef !in _state.value.app.pendingTaskWrites
            }.associate { it.externalRef to true } else emptyMap()
            val keepOld = _state.value.app.cachedItems.filter { a ->
                a.source in errors.keys && _state.value.app.cachedDate == today.toString()
            }
            _state.value = _state.value.copy(calendars = calendars)
            update {
                it.copy(
                    accountEmail = account?.email ?: it.accountEmail,
                    isWorkspace = workspace,
                    cachedItems = actions + keepOld,
                    projects = projects,
                    cachedDate = today.toString(),
                    lastSync = clock(),
                    sourceErrors = errors,
                    onboarded = true,
                    pendingTaskWrites = it.pendingTaskWrites + stale,
                )
            }
            if (_state.value.app.pendingTaskWrites.isNotEmpty()) flushTaskWrites(interactive = false)
            val detail = errors.entries.joinToString("; ") { "${it.key.name.lowercase()}: ${it.value}" }
            _state.value = _state.value.copy(lastError = detail.ifBlank { null })
            if (errors.isNotEmpty()) message("Some sources failed. See Sources for details.")
            return errors.isEmpty()
        } catch (e: Exception) {
            val m = e.message ?: e.toString()
            _state.value = _state.value.copy(lastError = m)
            message(m)
            return false
        } finally {
            _state.value = _state.value.copy(syncing = false)
        }
    }

    fun loadCalendars() = scope.launch {
        val token = platform.accessToken(Scopes.forSources(setOf(SourceType.CALENDAR)), interactive = true) ?: return@launch
        runCatching { google.calendars(token) }.onSuccess { _state.value = _state.value.copy(calendars = it) }
            .onFailure { message("Could not load calendars: ${it.message}") }
    }

    fun disconnect() = scope.launch {
        val token = runCatching { platform.accessToken(listOf(Scopes.EMAIL), interactive = false) }.getOrNull()
        runCatching { platform.signOut(token) }
        update {
            it.copy(accountEmail = null, isWorkspace = false, cachedItems = emptyList(), cachedDate = null,
                lastSync = null, sourceErrors = emptyMap(), selectedCalendarIds = null)
        }
        _state.value = _state.value.copy(calendars = emptyList())
        message("Disconnected. Google data deleted from this device.")
    }

    fun deleteAllData() = scope.launch {
        val token = runCatching { platform.accessToken(listOf(Scopes.EMAIL), interactive = false) }.getOrNull()
        runCatching { platform.signOut(token) }
        platform.clearState()
        _state.value = UiState(app = AppState(), loaded = true)
        replan()
        message("All local data deleted.")
    }

    // ---------------- User actions ----------------

    fun setDone(id: String, done: Boolean, autoDone: Boolean = false) {
        update {
            val st = if (done) Status.DONE else Status.OPEN
            // Reopening an auto-done meeting stores OPEN; unchecking a normal item just clears it.
            val statuses = if (!done && !autoDone) it.statuses - id else it.statuses + (id to st)
            it.copy(statuses = statuses, statusDays = it.statusDays + (id to today().toString()))
        }
        if (!_state.value.app.settings.tasksWriteBack || !platform.supportsGoogle) return
        val item = itemById(id) ?: _state.value.app.cachedItems.firstOrNull { it.id == id } ?: return
        // The Google Task itself, or the to-dos made from this email (same Gmail conversation).
        val tasks = when (item.source) {
            SourceType.TASKS -> listOf(item)
            SourceType.GMAIL -> linkedTasks(item)
            else -> emptyList()
        }.filter { it.externalRef.isNotBlank() }
        if (tasks.isEmpty()) return
        update {
            val linkedStatus = if (item.source == SourceType.GMAIL) tasks.associate { t ->
                t.id to (if (done) Status.DONE else Status.OPEN)
            } else emptyMap()
            it.copy(
                pendingTaskWrites = it.pendingTaskWrites + tasks.associate { t -> t.externalRef to done },
                statuses = if (done) it.statuses + linkedStatus else it.statuses - linkedStatus.keys,
                statusDays = it.statusDays + linkedStatus.keys.associateWith { today().toString() },
            )
        }
        flushTaskWrites(interactive = true)
    }

    /** Google Tasks made from the same Gmail conversation as [email] (Gmail's "Add to Tasks"). */
    private fun linkedTasks(email: ActionItem): List<ActionItem> {
        val thread = gmailThreadId(email.link) ?: return emptyList()
        return _state.value.app.cachedItems.filter { it.source == SourceType.TASKS && gmailThreadId(it.link) == thread }
    }

    private fun gmailThreadId(link: String?): String? =
        link?.takeIf { it.contains("mail.google.com") }?.substringAfterLast('/')?.substringBefore('?')
            ?.takeIf { it.length >= 8 && it.all { c -> c.isLetterOrDigit() } }

    private var flushing = false

    /**
     * Sends queued Google Tasks changes. Each stays queued until Google accepts it (a task that no longer
     * exists is dropped), and is retried at the next tick or refresh.
     */
    fun flushTaskWrites(interactive: Boolean) {
        if (flushing || !platform.supportsGoogle) return
        flushing = true
        scope.launch {
            var pending = emptyMap<String, Boolean>()
            var ok = false
            try {
                pending = _state.value.app.pendingTaskWrites
                if (pending.isEmpty()) return@launch
                val token = runCatching {
                    platform.accessToken(listOf(Scopes.EMAIL, Scopes.TASKS_WRITE), interactive)
                }.getOrElse { e ->
                    if (interactive) message("Done here, but Google Tasks wasn't updated: ${e.message}")
                    return@launch
                }
                if (token == null) {
                    if (interactive) message("Not updated in Google Tasks yet: allow the app to update your tasks. It will retry at the next refresh.")
                    return@launch
                }
                val sent = mutableListOf<String>()
                var failure: String? = null
                for ((ref, done) in pending) {
                    try {
                        google.setTaskDone(token, ref, done)
                        sent += ref
                    } catch (e: GoogleApiException) {
                        // 404/410: the task was deleted in Google meanwhile; nothing left to update.
                        if (e.code == 404 || e.code == 410) sent += ref else failure = e.message
                    } catch (e: Exception) {
                        failure = e.message ?: e.toString()
                    }
                }
                ok = failure == null
                if (sent.isNotEmpty()) update { st ->
                    // Keep a newer change made while this one was being sent.
                    st.copy(pendingTaskWrites = st.pendingTaskWrites.filterKeys { k -> k !in sent || st.pendingTaskWrites[k] != pending[k] })
                }
                when {
                    failure != null -> message("Google Tasks wasn't updated: $failure. It will retry at the next refresh.")
                    interactive && sent.isNotEmpty() -> message(
                        if (pending.values.all { it }) "Completed in Google Tasks." else "Updated in Google Tasks."
                    )
                }
            } finally {
                flushing = false
                // A tick made while this batch was being sent: send it now.
                if (ok && _state.value.app.pendingTaskWrites.any { (k, v) -> pending[k] != v }) flushTaskWrites(interactive)
            }
        }
    }

    fun cycleLevel(id: String, current: Level) = update { it.copy(levelOverrides = it.levelOverrides + (id to current.next())) }

    fun setSource(type: SourceType, on: Boolean) {
        update { it.copy(enabledSources = if (on) it.enabledSources + type else it.enabledSources - type) }
        if (on && type != SourceType.LOCAL_NOTES && _state.value.app.accountEmail != null) sync(interactive = true)
    }

    fun setCalendarSelected(id: String, on: Boolean) = update {
        val base = it.selectedCalendarIds ?: _state.value.calendars.filter { c -> c.selectedInGoogle || c.primary }.map { c -> c.id }.toSet()
        it.copy(selectedCalendarIds = if (on) base + id else base - id)
    }

    fun addNote(note: LocalNote) = update { it.copy(localNotes = it.localNotes + note) }
    fun deleteNote(id: String) = update { it.copy(localNotes = it.localNotes.filterNot { n -> n.id == id }) }

    fun saveCategory(old: ImportanceCategory?, new: ImportanceCategory) = update {
        val list = if (old == null) it.categories + new else it.categories.map { c -> if (c == old) new else c }
        it.copy(categories = list)
    }
    fun deleteCategory(c: ImportanceCategory) = update { it.copy(categories = it.categories - c) }

    fun saveProject(old: ProjectDef?, new: ProjectDef) = update {
        val edited = new.copy(auto = false) // user edits are never auto-removed
        it.copy(projects = if (old == null) it.projects + edited else it.projects.map { p -> if (p.id == old.id) edited else p })
    }
    fun deleteProject(p: ProjectDef) = update { it.copy(projects = it.projects.filterNot { x -> x.id == p.id }) }

    fun setSettings(s: PlannerSettings) = update { it.copy(settings = s) }
    fun setLanguage(l: LanguageMode) = update { it.copy(language = l) }
    fun setAppLock(on: Boolean) = update { it.copy(appLock = on) }
    /** Hides an item (and, by [scope], similar ones) and keeps it on the hidden list in Settings. */
    fun markNotRelevant(a: ActionItem, scope: String) {
        val rule = NotRelevant(
            itemId = a.id, title = a.title, source = a.source, scope = scope,
            matchKey = a.matchKey.ifBlank { Rules.matchKey(a.title) },
            sender = if (scope == "SENDER") Rules.address(a.from) else "",
            date = today().toString(),
        )
        update { it.copy(settings = it.settings.copy(notRelevant = it.settings.notRelevant.filterNot { r -> r.itemId == a.id } + rule)) }
        message("Hidden. Restore it from Settings > Not relevant.")
    }

    /** Takes an entry off the hidden list; its items come back at the next refresh. */
    fun restoreNotRelevant(r: NotRelevant) {
        update { it.copy(settings = it.settings.copy(notRelevant = it.settings.notRelevant - r)) }
        sync()
    }

    fun toggleProjectCollapsed(id: String) = update {
        it.copy(collapsedProjects = if (id in it.collapsedProjects) it.collapsedProjects - id else it.collapsedProjects + id)
    }

    /**
     * Moves an item to project [projectId] (null = no project). Similar items (same normalized title) follow
     * it from now on, and the project's recap is rebuilt from its new set of items.
     */
    fun moveToProject(a: ActionItem, projectId: String?) {
        val key = a.matchKey.ifBlank { Rules.matchKey(a.title) }
        val target = projectId ?: ""
        update {
            it.copy(
                itemProjects = it.itemProjects + (a.id to target),
                titleProjects = if (key.length >= 4) it.titleProjects + (key to target) else it.titleProjects,
                projects = it.projects.map { p ->
                    if (p.id == projectId) p.copy(lastSeen = today().toString(), mentions = p.mentions + 1, sources = p.sources + a.source)
                    else p
                },
            )
        }
        val name = _state.value.app.projects.firstOrNull { it.id == projectId }?.name
        message(if (name != null) "Moved to $name. Similar items will go there too." else "Removed from its project.")
    }

    /** Creates a project from an item's title and moves the item into it. */
    fun newProjectFor(a: ActionItem, name: String) {
        val id = "u" + clock().toString(36)
        val def = ProjectDef(
            id = id, name = name.trim(),
            // Short names like "OCS" have no long words; keep the whole name as a keyword then.
            keywords = Projects.tokens(name).toList().take(4).ifEmpty { listOf(name.trim().lowercase()) }, auto = false,
            firstSeen = today().toString(), lastSeen = today().toString(), mentions = 1, sources = setOf(a.source),
        )
        update { it.copy(projects = it.projects + def) }
        moveToProject(a, id)
    }

    fun setGroupByProject(on: Boolean) = update { it.copy(groupByProject = on) }

    fun setBlockScreenshots(on: Boolean) {
        platform.setScreenSecure(on); update { it.copy(blockScreenshots = on) }
    }
    fun setMorningMinute(m: Int) {
        platform.scheduleMorningSync(m); update { it.copy(morningMinute = m) }
    }
    fun finishOnboarding() = update { it.copy(onboarded = true) }

    fun readAloud() {
        val b = _state.value.brief ?: return
        platform.speak(Planner.spokenSummary(b, hebrew, zone), hebrew)
    }
    fun stopReading() = platform.stopSpeaking()
    fun open(url: String) = platform.openLink(url)

    /** Shows an email inside the app. The Gmail app cannot be opened at one message from another app. */
    fun openEmail(itemId: String) = scope.launch {
        val id = itemId.removePrefix("gmail:")
        _state.value = _state.value.copy(loadingEmail = true)
        try {
            val token = platform.accessToken(listOf(Scopes.EMAIL, Scopes.GMAIL), interactive = true)
            if (token == null) { message("Connect your Google account in Sources first."); return@launch }
            val link = itemById(itemId)?.link
            _state.value = _state.value.copy(email = google.readEmail(token, id).copy(link = link))
        } catch (e: Exception) {
            message("Could not open the email: ${e.message}")
        } finally {
            _state.value = _state.value.copy(loadingEmail = false)
        }
    }

    /** Opens an item's source: emails in the in-app reader, others at their Google link. */
    fun openSource(a: ActionItem) {
        when {
            a.source == SourceType.GMAIL && a.id.startsWith("gmail:") -> openEmail(a.id)
            a.link != null -> open(a.link)
            a.source == SourceType.LOCAL_NOTES -> message("This is one of your notes. Edit it in the Notes tab.")
            else -> message("No link for this item.")
        }
    }

    /** Finds a planned item by id in today's brief. */
    fun itemById(id: String): ActionItem? = _state.value.brief?.let { b ->
        (b.timed + b.flexible).firstOrNull { it.item.id == id }?.item ?: b.notToday.firstOrNull { it.item.id == id }?.item
    }

    /** Reply, reply all or forward: opens a pre-filled draft in Gmail. The user sends it there. */
    fun respond(e: EmailView, mode: String) {
        val me = _state.value.app.accountEmail?.lowercase()
        val sender = addresses(e.replyTo.ifBlank { e.from })
        fun quote() = "\n\nOn ${e.date}, ${e.from} wrote:\n" + e.body.lines().take(80).joinToString("\n") { "> $it" }
        when (mode) {
            "reply" -> platform.composeEmail(sender, emptyList(), prefixed("Re:", e.subject), quote())
            "all" -> {
                val to = (sender + addresses(e.to)).distinct().filter { it != me }
                val cc = addresses(e.cc).filter { it != me && it !in to }
                platform.composeEmail(to, cc, prefixed("Re:", e.subject), quote())
            }
            else -> platform.composeEmail(
                emptyList(), emptyList(), prefixed("Fwd:", e.subject),
                "\n\n---------- Forwarded message ---------\nFrom: ${e.from}\nDate: ${e.date}\nSubject: ${e.subject}\n" +
                    "To: ${e.to}\n" + (if (e.cc.isNotBlank()) "Cc: ${e.cc}\n" else "") + "\n" + e.body,
            )
        }
    }

    fun openEmailElsewhere(e: EmailView) {
        e.link?.let { platform.openLinkWithChooser(it, if (hebrew) "לפתוח את המייל ב…" else "Open this email in…") }
    }

    private fun prefixed(p: String, subject: String) =
        if (subject.trim().startsWith(p, ignoreCase = true)) subject else "$p $subject"

    fun closeEmail() { _state.value = _state.value.copy(email = null) }

    fun message(m: String?) { _state.value = _state.value.copy(message = m) }
}
