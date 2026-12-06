@file:OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class)

package com.organizer.ui

import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.zIndex
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.organizer.core.DailyBrief
import com.organizer.core.Kind
import com.organizer.core.Level
import com.organizer.core.PlannedItem
import com.organizer.core.Status
import com.organizer.core.fmt
import com.organizer.data.AppModel
import kotlinx.datetime.Instant
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toLocalDateTime

val Level.color: Color
    get() = when (this) {
        Level.CRITICAL -> Color(0xFFD32F2F)
        Level.HIGH -> Color(0xFFF57C00)
        Level.NORMAL -> Color(0xFF1976D2)
        Level.LOW -> Color(0xFF757575)
    }

fun Level.label(t: (String) -> String) = t(name.lowercase())

fun sourceIcon(s: com.organizer.core.SourceType): String = when (s) {
    com.organizer.core.SourceType.GMAIL -> "✉"
    com.organizer.core.SourceType.CALENDAR -> "📅"
    com.organizer.core.SourceType.TASKS -> "☑"
    com.organizer.core.SourceType.KEEP -> "📝"
    com.organizer.core.SourceType.LOCAL_NOTES -> "✎"
}

fun sourceName(s: com.organizer.core.SourceType, t: (String) -> String): String = when (s) {
    com.organizer.core.SourceType.GMAIL -> "Gmail"
    com.organizer.core.SourceType.CALENDAR -> "Google Calendar"
    com.organizer.core.SourceType.TASKS -> "Google Tasks"
    com.organizer.core.SourceType.KEEP -> "Google Keep"
    com.organizer.core.SourceType.LOCAL_NOTES -> t("notes")
}

/** A small tappable link that opens the item's source. */
@Composable
fun SourceLink(model: AppModel, a: com.organizer.core.ActionItem, t: (String) -> String) {
    Text(
        "${sourceIcon(a.source)} ${sourceName(a.source, t)} ↗",
        style = MaterialTheme.typography.labelMedium,
        color = MaterialTheme.colorScheme.primary,
        textDecoration = TextDecoration.Underline,
        modifier = Modifier.padding(top = 2.dp).clickable { model.openSource(a) },
    )
}

fun clock(ms: Long, zone: TimeZone): String =
    Instant.fromEpochMilliseconds(ms).toLocalDateTime(zone).let { fmt(it.hour * 60 + it.minute) }

/** Root UI shared by all platforms. [locked]/[onUnlock] come from the platform's app lock. */
@Composable
fun OrganizerApp(
    model: AppModel, locked: Boolean, onUnlock: () -> Unit,
    version: String = "", logo: (@Composable (Modifier) -> Unit)? = null,
    /** Renders an email's HTML (pictures, formatting). Null on platforms without a web view: text is shown. */
    htmlView: (@Composable (html: String, showRemoteImages: Boolean, modifier: Modifier) -> Unit)? = null,
) {
    val ui by model.state.collectAsState()
    val hebrew = model.hebrew
    val t: (String) -> String = { Strings.get(it, hebrew) }
    val colors = if (isSystemInDarkTheme()) darkColorScheme() else lightColorScheme()
    var tab by remember { mutableStateOf(0) }
    val snackbar = remember { SnackbarHostState() }
    LaunchedEffect(ui.message) {
        ui.message?.let { snackbar.showSnackbar(it); model.message(null) }
    }

    MaterialTheme(colorScheme = colors) {
        CompositionLocalProvider(LocalLayoutDirection provides if (hebrew) LayoutDirection.Rtl else LayoutDirection.Ltr) {
            when {
                !ui.loaded -> Surface(Modifier.fillMaxSize()) {}
                locked && ui.app.appLock -> LockScreen(t, onUnlock)
                !ui.app.onboarded -> Welcome(t, onStart = { model.finishOnboarding(); tab = 1 }, onSkip = { model.finishOnboarding() })
                else -> Scaffold(
                    snackbarHost = { SnackbarHost(snackbar) },
                    bottomBar = {
                        NavigationBar {
                            listOf("today" to "☀", "sources" to "⇄", "notes" to "✎", "settings" to "⚙").forEachIndexed { i, (k, icon) ->
                                NavigationBarItem(
                                    selected = tab == i, onClick = { tab = i },
                                    icon = { Text(icon, fontSize = 18.sp) }, label = { Text(t(k)) },
                                )
                            }
                        }
                    },
                ) { padding ->
                    ui.email?.let { EmailDialog(it, t, htmlView, onRespond = { mode ->
                        if (mode == "open") model.openEmailElsewhere(it) else model.respond(it, mode) }, onClose = { model.closeEmail() }) }
                    if (ui.loadingEmail) Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
                    Box(Modifier.padding(padding).fillMaxSize()) {
                        when (tab) {
                            0 -> TodayScreen(model, ui.brief, ui.syncing, ui.app.lastSync, ui.app.sourceErrors.keys.map { it.name.lowercase() }, t, hebrew, ui.app.groupByProject, ui.app.collapsedProjects, brand = { AppBrand(logo, version) })
                            1 -> SourcesScreen(model, ui, t)
                            2 -> NotesScreen(model, ui.app.localNotes, t)
                            else -> SettingsScreen(model, ui.app, t, about = { AboutCard(logo, version, t) })
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun LockScreen(t: (String) -> String, onUnlock: () -> Unit) {
    Surface(Modifier.fillMaxSize()) {
        Column(Modifier.fillMaxSize().padding(32.dp), verticalArrangement = Arrangement.Center, horizontalAlignment = Alignment.CenterHorizontally) {
            Text("🔒", fontSize = 48.sp)
            Spacer(Modifier.height(16.dp))
            Text(t("locked"), style = MaterialTheme.typography.headlineSmall)
            Spacer(Modifier.height(24.dp))
            Button(onClick = onUnlock) { Text(t("unlock")) }
        }
    }
}

@Composable
fun Welcome(t: (String) -> String, onStart: () -> Unit, onSkip: () -> Unit) {
    Surface(Modifier.fillMaxSize()) {
        Column(Modifier.fillMaxSize().padding(32.dp), verticalArrangement = Arrangement.Center) {
            Text(t("welcome"), style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold)
            Spacer(Modifier.height(16.dp))
            Text(t("welcome_text"), style = MaterialTheme.typography.bodyLarge)
            Spacer(Modifier.height(32.dp))
            Button(onClick = onStart, modifier = Modifier.fillMaxWidth()) { Text(t("start")) }
            TextButton(onClick = onSkip, modifier = Modifier.fillMaxWidth()) { Text(t("skip")) }
        }
    }
}

@Composable
fun LevelBadge(level: Level, size: Int = 32) {
    Box(Modifier.size(size.dp).background(level.color, CircleShape), contentAlignment = Alignment.Center) {
        Text(level.symbol, color = Color.White, fontWeight = FontWeight.Bold, fontSize = (size / 2.2).sp)
    }
}

@Composable
fun SectionTitle(text: String) {
    Text(text, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold,
        modifier = Modifier.padding(top = 20.dp, bottom = 8.dp))
}

@Composable
fun TodayScreen(
    model: AppModel, brief: DailyBrief?, syncing: Boolean, lastSync: Long?, failed: List<String>,
    t: (String) -> String, hebrew: Boolean, byProject: Boolean = true, collapsed: Set<String> = emptySet(),
    brand: @Composable () -> Unit = {},
) {
    var reading by remember { mutableStateOf(false) }
    val drag = remember { DragState() }
    var showDone by remember { mutableStateOf(false) }
    val zone = model.zone
    LazyColumn(Modifier.fillMaxSize().padding(horizontal = 16.dp)) {
        item {
            Column(Modifier.padding(top = 12.dp)) {
                brand()
                Text(brief?.date ?: "", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
                if (brief != null) {
                    val done = (brief.timed + brief.flexible).count { it.status != Status.OPEN }
                    Text(
                        t("summary").replace("%1", brief.timed.size.toString()).replace("%2", brief.flexible.size.toString())
                            .replace("%3", done.toString()),
                        style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Text(
                    if (lastSync != null) "${t("synced")} ${clock(lastSync, zone)}" else t("never_synced"),
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(Modifier.height(8.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Button(onClick = {
                        if (reading) model.stopReading() else model.readAloud()
                        reading = !reading
                    }) { Text(if (reading) "■ " + t("stop") else "🔊 " + t("read_aloud")) }
                    OutlinedButton(onClick = { model.sync(interactive = false) }, enabled = !syncing) { Text("⟳ " + t("refresh")) }
                    if (syncing) CircularProgressIndicator(Modifier.size(24.dp))
                }
                Spacer(Modifier.height(8.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Level.entries.forEach { lv ->
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            LevelBadge(lv, 16); Spacer(Modifier.width(4.dp))
                            Text(lv.label(t), style = MaterialTheme.typography.labelSmall)
                        }
                    }
                }
                if (failed.isNotEmpty()) Banner("⚠ " + failed.joinToString() + ": sync failed")
                brief?.conflicts?.forEach { Banner("⚠ $it") }
                Text(t("hint"), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = 8.dp))
            }
        }
        if (brief != null) item {
            Row(Modifier.padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilterChip(selected = byProject, onClick = { model.setGroupByProject(true) }, label = { Text(t("by_project")) })
                FilterChip(selected = !byProject, onClick = { model.setGroupByProject(false) }, label = { Text(t("by_time")) })
            }
        }
        if (brief == null || (brief.timed.isEmpty() && brief.flexible.isEmpty())) {
            item { Text(t("empty"), modifier = Modifier.padding(vertical = 24.dp)) }
        } else if ((brief.timed + brief.flexible).none { it.status == Status.OPEN }) {
            item { Text(t("all_done"), modifier = Modifier.padding(vertical = 24.dp)) }
        } else if (byProject) {
            // A collapsible frame per project with today's items linked to it, then a frame for everything else.
            // Drag an item by its ⠿ handle onto another frame, or use "Move to project" in the item.
            val all = (brief.timed + brief.flexible).filter { it.status == Status.OPEN }
            val known = brief.projects.filter { it.id.isNotBlank() }.map { it.id }.toSet()
            val groups = brief.projects.filter { it.id.isNotBlank() }
                .map { p -> p to all.filter { it.item.project == p.id }.sortedWith(compareBy({ todayOrder(it, zone) }, { it.level.ordinal })) }
                .filter { it.second.isNotEmpty() }
                .sortedWith(compareBy({ it.first.level.ordinal }, { -it.second.size }))
            groups.forEach { (p, list) ->
                item(key = "p" + p.id) {
                    ProjectFrame(model, drag, p.id, p.id in collapsed, header = { ProjectHeader(model, p, list.size, p.id in collapsed, t) }) {
                        list.forEach { ItemRow(model, it, t, zone, drag) }
                    }
                }
            }
            val rest = all.filter { it.item.project == null || it.item.project !in known }
                .sortedWith(compareBy({ todayOrder(it, zone) }, { it.level.ordinal }))
            if (rest.isNotEmpty() || drag.item != null) item(key = "p-other") {
                ProjectFrame(model, drag, "", "" in collapsed, header = {
                    Row(Modifier.padding(horizontal = 12.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text((if ("" in collapsed) "▸ " else "▾ ") + (if (groups.isEmpty()) t("brief") else t("other_items")) + " · ${rest.size}",
                            style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                    }
                }) {
                    rest.forEach { ItemRow(model, it, t, zone, drag) }
                    if (rest.isEmpty()) Text(t("drop_here"), style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(8.dp))
                }
            }
            // Ongoing projects with nothing scheduled today: one line each.
            val shown = groups.map { it.first.id }.toSet()
            val quiet = brief.projects.filter { it.id.isBlank() || it.id !in shown }
            if (quiet.isNotEmpty()) item {
                SectionTitle(t("projects"))
                quiet.forEach { p ->
                    Row(Modifier.padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                        LevelBadge(p.level, 18); Spacer(Modifier.width(8.dp))
                        Text("${p.name} · ${p.status}", style = MaterialTheme.typography.bodyMedium)
                    }
                }
            }
        } else {
            item { SectionTitle("${t("brief")} · ${t("timed")}") }
            items(brief.timed.filter { it.status == Status.OPEN }, key = { "t" + it.item.id }) { ItemRow(model, it, t, zone) }
            item { SectionTitle(t("anytime")) }
            items(brief.flexible.filter { it.status == Status.OPEN }, key = { "f" + it.item.id }) { ItemRow(model, it, t, zone) }
        }
        if (!byProject && brief != null && brief.projects.isNotEmpty()) item {
            SectionTitle(t("projects"))
            val all = (brief.timed + brief.flexible).associateBy { it.item.id }
            brief.projects.forEach { p ->
                Card(Modifier.fillMaxWidth().padding(vertical = 4.dp), shape = RoundedCornerShape(12.dp)) {
                    Column(Modifier.padding(12.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            LevelBadge(p.level, 22); Spacer(Modifier.width(8.dp))
                            Column {
                                Text(p.name, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                                Text(p.status, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                p.recap.forEachIndexed { i, line -> RecapLine(model, line, p.recapItems.getOrNull(i)) }
                            }
                        }
                        if (p.openItems.isNotEmpty()) Text(t("open_actions"), style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(start = 30.dp, top = 6.dp))
                        p.openItems.mapNotNull { all[it] }.forEach { pi ->
                            val when_ = when {
                                pi.item.start != null && !pi.item.allDay -> clock(pi.item.start, zone)
                                pi.slotStart != null -> "~" + fmt(pi.slotStart)
                                else -> ""
                            }
                            Text("• ${sourceIcon(pi.item.source)} " + pi.item.ask.ifBlank { pi.item.reason.substringBefore(",") } +
                                (if (when_.isNotEmpty()) "  ($when_)" else "") + " ↗",
                                style = MaterialTheme.typography.bodyMedium,
                                modifier = Modifier.padding(start = 30.dp, top = 4.dp).clickable { model.openSource(pi.item) })
                        }
                    }
                }
            }
        }
        // Done items (marked by you, or meetings that ended) move to a hidden list; tap to show and reopen.
        val doneItems = brief?.let { (it.timed + it.flexible).filter { p -> p.status != Status.OPEN } }.orEmpty()
        if (doneItems.isNotEmpty()) {
            item(key = "done-header") {
                Text(
                    (if (showDone) "▾ " else "▸ ") + t("done_list") + " · ${doneItems.size}",
                    style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.fillMaxWidth().padding(top = 16.dp, bottom = 4.dp).clickable { showDone = !showDone },
                )
            }
            if (showDone) items(doneItems, key = { "d" + it.item.id }) { ItemRow(model, it, t, zone) }
        }
        if (brief != null && brief.notToday.isNotEmpty()) item {
            SectionTitle(t("not_today"))
            brief.notToday.forEach { n ->
                Row(Modifier.padding(vertical = 4.dp).clickable { model.openSource(n.item) }, verticalAlignment = Alignment.CenterVertically) {
                    LevelBadge(n.level, 22); Spacer(Modifier.width(8.dp))
                    Column {
                        Text(n.item.title + " ↗", style = MaterialTheme.typography.bodyMedium)
                        Text(n.reason, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
        }
        item { Spacer(Modifier.height(32.dp)) }
    }
}

@Composable
fun Banner(text: String) {
    Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.errorContainer),
        modifier = Modifier.fillMaxWidth().padding(top = 8.dp)) {
        Text(text, Modifier.padding(12.dp), color = MaterialTheme.colorScheme.onErrorContainer)
    }
}

@Composable
fun ItemRow(model: AppModel, p: PlannedItem, t: (String) -> String, zone: TimeZone, drag: DragState? = null) {
    var expanded by remember { mutableStateOf(false) }
    var askHide by remember { mutableStateOf(false) }
    var askMove by remember { mutableStateOf(false) }
    var rowOrigin by remember { mutableStateOf(androidx.compose.ui.geometry.Offset.Zero) }
    val dragging = drag != null && drag.item?.id == p.item.id
    val a = p.item
    val done = p.status != Status.OPEN
    val time = when {
        a.kind == Kind.TIMED && a.allDay -> t("all_day")
        a.kind == Kind.TIMED && a.start != null && a.end != null -> "${clock(a.start, zone)}–${clock(a.end, zone)}"
        else -> buildList {
            a.restriction.notBefore?.let { add("${t("t_after")} ${fmt(it)}") }
            a.restriction.notAfter?.let { add("${t("t_by")} ${fmt(it)}") }
            if (p.slotStart != null) add("${t("suggested")} ${fmt(p.slotStart)}")
            else if (!done) add(t("no_slot"))
        }.joinToString(" · ")
    }
    Card(
        modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp)
            .onGloballyPositioned { rowOrigin = it.positionInRoot() }
            .zIndex(if (dragging) 10f else 0f)
            .graphicsLayer {
                if (dragging && drag != null) { translationX = drag.offset.x; translationY = drag.offset.y; shadowElevation = 16f; alpha = 0.9f }
            }
            .border(2.dp, if (done) Color.Transparent else p.level.color.copy(alpha = 0.6f), RoundedCornerShape(12.dp))
            .combinedClickable(onClick = { expanded = !expanded }, onLongClick = { model.cycleLevel(a.id, p.level) }),
        shape = RoundedCornerShape(12.dp),
    ) {
        Row(Modifier.padding(12.dp).alpha(if (done) 0.5f else 1f), verticalAlignment = Alignment.CenterVertically) {
            LevelBadge(p.level)
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                // The title is the link to the source (emails open in the in-app reader).
                val linkable = (a.source == com.organizer.core.SourceType.GMAIL && a.id.startsWith("gmail:")) || a.link != null
                Text(
                    "${sourceIcon(a.source)} ${a.title}",
                    style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Medium,
                    color = if (linkable) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
                    textDecoration = when {
                        done -> TextDecoration.LineThrough
                        linkable -> TextDecoration.Underline
                        else -> null
                    },
                    modifier = if (linkable) Modifier.clickable { model.openSource(a) } else Modifier,
                )
                Text(
                    listOf(time, if (a.minutes > 0 && a.kind == Kind.FLEXIBLE) "${a.minutes} min" else "", if (p.late) t("late") else "")
                        .filter { it.isNotBlank() }.joinToString(" · "),
                    style = MaterialTheme.typography.bodySmall,
                    color = if (p.late) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
                )
                // Emails and to-dos made from emails: answer the email, or do what it asks.
                when (a.action) {
                    com.organizer.core.EmailAction.REPLY -> t("act_reply")
                    com.organizer.core.EmailAction.DO -> t("act_do")
                    com.organizer.core.EmailAction.DO_AND_REPLY -> t("act_both")
                    com.organizer.core.EmailAction.NONE -> null
                }?.let { Text(it, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.tertiary) }
                if (p.status == Status.AUTO_DONE) Text(t("done_auto"), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
                if (expanded) {
                    Spacer(Modifier.height(6.dp))
                    Text(a.reason, style = MaterialTheme.typography.bodySmall)
                    val projectName = model.state.value.app.projects.firstOrNull { it.id == a.project }?.name
                    Text(p.level.label(t) + (projectName?.let { " · ${t("project")}: $it" } ?: ""), style = MaterialTheme.typography.bodySmall)
                    // Wraps onto extra lines when the buttons don't fit in one.
                    @OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
                    androidx.compose.foundation.layout.FlowRow {
                        if (p.status == Status.AUTO_DONE) TextButton(onClick = { model.setDone(a.id, false, autoDone = true) }) { Text(t("reopen")) }
                        TextButton(onClick = { askMove = true }) { Text("⇄ " + t("move_project")) }
                        TextButton(onClick = { askHide = true }) { Text("⊘ " + t("not_relevant")) }
                    }
                }
            }
            Checkbox(checked = done, onCheckedChange = { model.setDone(a.id, it, autoDone = p.status == Status.AUTO_DONE) })
            if (drag != null) Text(
                "⠿", fontSize = 22.sp, color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(start = 4.dp).pointerInput(a.id) {
                    detectDragGesturesAfterLongPress(
                        onDragStart = { pos ->
                            drag.item = a; drag.offset = androidx.compose.ui.geometry.Offset.Zero
                            drag.pointer = rowOrigin + pos
                        },
                        onDrag = { change, amount -> change.consume(); drag.offset += amount; drag.pointer += amount },
                        onDragEnd = {
                            val target = drag.target()
                            val item = drag.item
                            drag.item = null; drag.offset = androidx.compose.ui.geometry.Offset.Zero
                            if (item != null && target != null && target != item.project.orEmpty())
                                model.moveToProject(item, target.ifEmpty { null })
                        },
                        onDragCancel = { drag.item = null; drag.offset = androidx.compose.ui.geometry.Offset.Zero },
                    )
                },
            )
        }
    }
    if (askMove) MoveDialog(model, a, t, onClose = { askMove = false })
    if (askHide) NotRelevantDialog(a, t, onPick = { model.markNotRelevant(a, it); askHide = false }, onClose = { askHide = false })
}

@Composable
fun NotRelevantDialog(a: com.organizer.core.ActionItem, t: (String) -> String, onPick: (String) -> Unit, onClose: () -> Unit) {
    val sender = com.organizer.core.Rules.displayName(a.from)
    androidx.compose.material3.AlertDialog(
        onDismissRequest = onClose,
        title = { Text(t("not_relevant")) },
        text = {
            Column {
                Text(a.title, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
                Spacer(Modifier.height(8.dp))
                Text(t("nr_hint"), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Spacer(Modifier.height(8.dp))
                OutlinedButton(onClick = { onPick("SIMILAR") }, modifier = Modifier.fillMaxWidth()) { Text(t("nr_similar")) }
                if (a.source == com.organizer.core.SourceType.GMAIL && a.from.isNotBlank())
                    OutlinedButton(onClick = { onPick("SENDER") }, modifier = Modifier.fillMaxWidth()) { Text(t("nr_sender").replace("%1", sender)) }
                OutlinedButton(onClick = { onPick("ITEM") }, modifier = Modifier.fillMaxWidth()) { Text(t("nr_item")) }
            }
        },
        confirmButton = {},
        dismissButton = { TextButton(onClick = onClose) { Text(t("cancel")) } },
    )
}

@Composable
fun ToggleRow(label: String, checked: Boolean, enabled: Boolean = true, note: String? = null, onChange: (Boolean) -> Unit) {
    Row(
        Modifier.fillMaxWidth().clickable(enabled = enabled) { onChange(!checked) }.padding(vertical = 6.dp).alpha(if (enabled) 1f else 0.45f),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(label, style = MaterialTheme.typography.bodyLarge)
            if (note != null) Text(note, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        androidx.compose.material3.Switch(checked = checked, enabled = enabled, onCheckedChange = onChange)
    }
}

@Composable
fun LevelPicker(selected: Level?, t: (String) -> String, allowNone: Boolean = false, onPick: (Level?) -> Unit) {
    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        if (allowNone) FilterChip(selected = selected == null, onClick = { onPick(null) }, label = { Text("—") })
        Level.entries.forEach { lv ->
            FilterChip(selected = selected == lv, onClick = { onPick(lv) }, label = { Text(lv.symbol + " " + lv.label(t)) })
        }
    }
}

/** Sort key within a project: all-day first, then by start or suggested time, then anytime items. */
private fun todayOrder(pi: PlannedItem, zone: kotlinx.datetime.TimeZone): Int {
    val start = pi.item.start
    if (start != null) {
        if (pi.item.allDay) return -1
        val t = kotlinx.datetime.Instant.fromEpochMilliseconds(start).toLocalDateTime(zone)
        return t.hour * 60 + t.minute
    }
    return pi.slotStart ?: (24 * 60)
}

@Composable
private fun ProjectHeader(model: AppModel, p: com.organizer.core.ProjectSummary, count: Int, isCollapsed: Boolean, t: (String) -> String) {
    Row(Modifier.padding(horizontal = 12.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(if (isCollapsed) "▸" else "▾", style = MaterialTheme.typography.titleMedium); Spacer(Modifier.width(6.dp))
        LevelBadge(p.level, 22); Spacer(Modifier.width(8.dp))
        Column(Modifier.weight(1f)) {
            Text("${p.name} · $count", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
            Text(p.status, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSecondaryContainer)
            if (!isCollapsed) p.recap.forEachIndexed { i, line -> RecapLine(model, line, p.recapItems.getOrNull(i)) }
            val openItems = p.openItems.mapNotNull { model.itemById(it) }
            if (openItems.isNotEmpty()) {
                Text(t("open_actions"), style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSecondaryContainer, modifier = Modifier.padding(top = 4.dp))
                openItems.forEach { a -> RecapLine(model, "${sourceIcon(a.source)} " + a.ask.ifBlank { a.reason.substringBefore(",") }, a.id) }
            }
        }
    }
}

/** Shared state while an item is being dragged between project frames. */
class DragState {
    var item by mutableStateOf<com.organizer.core.ActionItem?>(null)
    var pointer by mutableStateOf(androidx.compose.ui.geometry.Offset.Zero)
    var offset by mutableStateOf(androidx.compose.ui.geometry.Offset.Zero)
    val frames = androidx.compose.runtime.mutableStateMapOf<String, androidx.compose.ui.geometry.Rect>()
    fun target(): String? = frames.entries.firstOrNull { it.value.contains(pointer) }?.key
}

/** A bordered, collapsible frame for one project ("" = items without a project). Also a drop target. */
@Composable
private fun ProjectFrame(
    model: AppModel, drag: DragState, id: String, isCollapsed: Boolean,
    header: @Composable () -> Unit, content: @Composable () -> Unit,
) {
    val hovered = drag.item != null && drag.target() == id && drag.item?.project.orEmpty() != id
    Column(
        Modifier.fillMaxWidth().padding(top = 12.dp)
            .onGloballyPositioned { drag.frames[id] = it.boundsInRoot() }
            .border(if (hovered) 3.dp else 1.dp,
                if (hovered) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant,
                RoundedCornerShape(14.dp))
            .padding(bottom = 6.dp),
    ) {
        Surface(
            Modifier.fillMaxWidth().clickable { model.toggleProjectCollapsed(id) },
            shape = RoundedCornerShape(topStart = 14.dp, topEnd = 14.dp),
            color = if (id.isEmpty()) MaterialTheme.colorScheme.surfaceVariant else MaterialTheme.colorScheme.secondaryContainer,
        ) { header() }
        if (!isCollapsed) Column(Modifier.padding(horizontal = 8.dp)) { content() }
    }
}

/** One recap bullet; tappable (opens the source) when it is about a specific item. */
@Composable
private fun RecapLine(model: AppModel, line: String, itemId: String?) {
    val item = itemId?.takeIf { it.isNotBlank() }?.let { model.itemById(it) }
    Text(
        "• $line" + if (item != null) " ↗" else "",
        style = MaterialTheme.typography.bodySmall,
        color = if (item != null) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSecondaryContainer,
        modifier = Modifier.padding(top = 2.dp).then(if (item != null) Modifier.clickable { model.openSource(item) } else Modifier),
    )
}

@Composable
fun EmailDialog(
    e: com.organizer.data.EmailView, t: (String) -> String,
    htmlView: (@Composable (String, Boolean, Modifier) -> Unit)?,
    onRespond: (String) -> Unit, onClose: () -> Unit,
) {
    var showImages by remember(e) { mutableStateOf(false) }
    androidx.compose.ui.window.Dialog(
        onDismissRequest = onClose,
        properties = androidx.compose.ui.window.DialogProperties(usePlatformDefaultWidth = false),
    ) {
        Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.surface) {
            Column(Modifier.fillMaxSize()) {
                Column(Modifier.padding(16.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(e.subject, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold,
                            modifier = Modifier.weight(1f))
                        TextButton(onClick = onClose) { Text("✕") }
                    }
                    Text("${t("email_from")}: ${e.from}", style = MaterialTheme.typography.bodySmall)
                    if (e.to.isNotBlank()) Text("${t("email_to")}: ${e.to}", style = MaterialTheme.typography.bodySmall)
                    if (e.cc.isNotBlank()) Text("Cc: ${e.cc}", style = MaterialTheme.typography.bodySmall)
                    Text(e.date, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    @OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
                    androidx.compose.foundation.layout.FlowRow(Modifier.padding(top = 4.dp)) {
                        TextButton(onClick = { onRespond("reply") }) { Text("↩ " + t("reply")) }
                        TextButton(onClick = { onRespond("all") }) { Text("↩↩ " + t("reply_all")) }
                        TextButton(onClick = { onRespond("forward") }) { Text("↪ " + t("forward")) }
                        if (e.link != null) TextButton(onClick = { onRespond("open") }) { Text("↗ " + t("open_in")) }
                        if (e.html != null && e.hasRemoteImages && !showImages && htmlView != null)
                            TextButton(onClick = { showImages = true }) { Text("🖼 " + t("show_images")) }
                    }
                }
                HorizontalDivider()
                if (e.html != null && htmlView != null) {
                    htmlView(e.html, showImages, Modifier.fillMaxWidth().weight(1f))
                } else {
                    Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(16.dp)) {
                        androidx.compose.foundation.text.selection.SelectionContainer {
                            Text(e.body.replace(Regex("\\n{3,}"), "\n\n"), style = MaterialTheme.typography.bodyMedium)
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun MoveDialog(model: AppModel, a: com.organizer.core.ActionItem, t: (String) -> String, onClose: () -> Unit) {
    var newName by remember { mutableStateOf("") }
    val projects = model.state.value.app.projects.filter { !it.hidden }.sortedBy { it.name.lowercase() }
    androidx.compose.material3.AlertDialog(
        onDismissRequest = onClose,
        title = { Text(t("move_project")) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                Text(a.title, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
                Text(t("move_hint"), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(vertical = 6.dp))
                projects.forEach { p ->
                    FilterChip(selected = a.project == p.id, onClick = { model.moveToProject(a, p.id); onClose() },
                        label = { Text(p.name) }, modifier = Modifier.fillMaxWidth())
                }
                FilterChip(selected = a.project == null, onClick = { model.moveToProject(a, null); onClose() },
                    label = { Text(t("no_project")) }, modifier = Modifier.fillMaxWidth())
                androidx.compose.material3.OutlinedTextField(newName, { newName = it }, label = { Text(t("new_project")) },
                    singleLine = true, modifier = Modifier.fillMaxWidth().padding(top = 8.dp))
            }
        },
        confirmButton = {
            TextButton(enabled = newName.isNotBlank(), onClick = { model.newProjectFor(a, newName); onClose() }) { Text(t("create_move")) }
        },
        dismissButton = { TextButton(onClick = onClose) { Text(t("cancel")) } },
    )
}

/** Small brand row at the top of Today: company logo, app name and version. */
@Composable
fun AppBrand(logo: (@Composable (Modifier) -> Unit)?, version: String) {
    Row(Modifier.fillMaxWidth().padding(bottom = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        logo?.invoke(Modifier.height(30.dp))
        Spacer(Modifier.width(10.dp))
        Text("Organizer", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
        if (version.isNotBlank()) Text("  v$version", style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

/** About section for Settings: full logo, app name, version. */
@Composable
fun AboutCard(logo: (@Composable (Modifier) -> Unit)?, version: String, t: (String) -> String) {
    Column(Modifier.fillMaxWidth().padding(vertical = 12.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        logo?.invoke(Modifier.height(72.dp))
        Text("Organizer", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold, modifier = Modifier.padding(top = 8.dp))
        Text("${t("version")} ${version.ifBlank { "dev" }}", style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text("Smart Solutions", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}
