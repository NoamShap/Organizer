@file:OptIn(ExperimentalMaterial3Api::class)

package com.organizer.ui

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.unit.dp
import com.organizer.core.ImportanceCategory
import com.organizer.core.ProjectDef
import com.organizer.core.Level
import com.organizer.core.SourceType
import com.organizer.core.fmt
import com.organizer.data.AppModel
import com.organizer.data.AppState
import com.organizer.data.LanguageMode
import com.organizer.data.LocalNote
import com.organizer.data.UiState
import kotlinx.datetime.Clock

/** Parses "7", "07:30" or "730" to minutes from midnight. */
fun parseHm(s: String): Int? {
    val t = s.trim()
    val (h, m) = when {
        t.contains(':') -> t.substringBefore(':').toIntOrNull() to t.substringAfter(':').toIntOrNull()
        t.length in 3..4 -> t.dropLast(2).toIntOrNull() to t.takeLast(2).toIntOrNull()
        else -> t.toIntOrNull() to 0
    }
    if (h == null || m == null || h !in 0..23 || m !in 0..59) return null
    return h * 60 + m
}

fun csv(s: String) = s.split(',').map { it.trim() }.filter { it.isNotEmpty() }

@Composable
fun SourcesScreen(model: AppModel, ui: UiState, t: (String) -> String) {
    val app = ui.app
    fun on(s: SourceType) = s in app.enabledSources
    LazyColumn(Modifier.fillMaxSize().padding(horizontal = 16.dp)) {
        item {
            SectionTitle(t("account"))
            if (app.accountEmail == null) {
                Button(onClick = { model.connect() }, enabled = !ui.syncing, modifier = Modifier.fillMaxWidth()) { Text(t("connect")) }
            } else {
                Text(app.accountEmail, style = MaterialTheme.typography.bodyLarge)
                Text(if (app.isWorkspace) t("workspace") else t("personal"), style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
                OutlinedButton(onClick = { model.disconnect() }, modifier = Modifier.padding(top = 8.dp)) { Text(t("disconnect")) }
            }
            Text(t("read_only"), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = 8.dp))
            ui.lastError?.let { Banner("⚠ $it") }

            SectionTitle(t("email"))
            ToggleRow("Gmail", on(SourceType.GMAIL)) { model.setSource(SourceType.GMAIL, it) }
            LaterRow("Outlook (personal)", t)
            HorizontalDivider()

            SectionTitle(t("calendar"))
            ToggleRow("Google Calendar", on(SourceType.CALENDAR)) { model.setSource(SourceType.CALENDAR, it) }
            if (on(SourceType.CALENDAR) && app.accountEmail != null) {
                Text(t("pick_calendars"), style = MaterialTheme.typography.labelLarge, modifier = Modifier.padding(top = 8.dp))
                if (ui.calendars.isEmpty()) {
                    TextButton(onClick = { model.loadCalendars() }) { Text(t("load_calendars")) }
                } else {
                    ui.calendars.forEach { c ->
                        val selected = app.selectedCalendarIds?.contains(c.id) ?: (c.selectedInGoogle || c.primary)
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Checkbox(checked = selected, onCheckedChange = { model.setCalendarSelected(c.id, it) })
                            Text(c.name)
                        }
                    }
                }
            }
            HorizontalDivider()

            SectionTitle(t("tasks"))
            ToggleRow("Google Tasks", on(SourceType.TASKS)) { model.setSource(SourceType.TASKS, it) }
            LaterRow("Todoist", t)
            LaterRow("Microsoft To Do", t)
            HorizontalDivider()

            SectionTitle(t("notes"))
            ToggleRow(t("keep"), on(SourceType.KEEP) && app.isWorkspace, enabled = app.isWorkspace, note = t("workspace_only")) {
                model.setSource(SourceType.KEEP, it)
            }
            ToggleRow(t("local_notes"), on(SourceType.LOCAL_NOTES)) { model.setSource(SourceType.LOCAL_NOTES, it) }
            Spacer(Modifier.height(32.dp))
        }
    }
}

@Composable
fun LaterRow(name: String, t: (String) -> String) {
    Row(Modifier.fillMaxWidth().padding(vertical = 6.dp).alpha(0.45f)) {
        Text(name, Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge)
        Text(t("later"), style = MaterialTheme.typography.labelMedium)
    }
}

@Composable
fun NotesScreen(model: AppModel, notes: List<LocalNote>, t: (String) -> String) {
    var adding by remember { mutableStateOf(false) }
    LazyColumn(Modifier.fillMaxSize().padding(horizontal = 16.dp)) {
        item {
            SectionTitle(t("local_notes"))
            Button(onClick = { adding = true }, modifier = Modifier.fillMaxWidth()) { Text("+ " + t("add_note")) }
        }
        notes.forEach { n ->
            item(key = n.id) {
                Row(Modifier.fillMaxWidth().padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                    n.level?.let { LevelBadge(it, 24); Spacer(Modifier.width(8.dp)) }
                    Column(Modifier.weight(1f)) {
                        Text(n.text, style = MaterialTheme.typography.bodyLarge)
                        val time = when {
                            n.fixedStart != null -> "${t("t_fixed")} ${fmt(n.fixedStart)}"
                            n.notAfter != null -> "${t("t_by")} ${fmt(n.notAfter)}"
                            n.notBefore != null -> "${t("t_after")} ${fmt(n.notBefore)}"
                            else -> t("t_any")
                        } + if (n.date != null) " · ${t("today_only")}" else ""
                        Text(time, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    TextButton(onClick = { model.deleteNote(n.id) }) { Text(t("delete")) }
                }
                HorizontalDivider()
            }
        }
    }
    if (adding) NoteDialog(model, t) { adding = false }
}

@Composable
fun NoteDialog(model: AppModel, t: (String) -> String, onClose: () -> Unit) {
    var text by remember { mutableStateOf("") }
    var mode by remember { mutableStateOf("any") }
    var time by remember { mutableStateOf("") }
    var level by remember { mutableStateOf<Level?>(null) }
    var todayOnly by remember { mutableStateOf(false) }
    AlertDialog(
        onDismissRequest = onClose,
        title = { Text(t("add_note")) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                OutlinedTextField(text, { text = it }, label = { Text(t("note_text")) }, modifier = Modifier.fillMaxWidth())
                Spacer(Modifier.height(8.dp))
                Text(t("time_type"), style = MaterialTheme.typography.labelLarge)
                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    listOf("any" to "t_any", "fixed" to "t_fixed", "after" to "t_after", "by" to "t_by").forEach { (k, label) ->
                        FilterChip(selected = mode == k, onClick = { mode = k }, label = { Text(t(label)) })
                    }
                }
                if (mode != "any") OutlinedTextField(time, { time = it }, label = { Text("HH:MM") }, singleLine = true)
                Spacer(Modifier.height(8.dp))
                Text(t("level"), style = MaterialTheme.typography.labelLarge)
                LevelPicker(level, t, allowNone = true) { level = it }
                ToggleRow(t("today_only"), todayOnly) { todayOnly = it }
            }
        },
        confirmButton = {
            TextButton(enabled = text.isNotBlank() && (mode == "any" || parseHm(time) != null), onClick = {
                val m = parseHm(time)
                val today = Clock.System.now().toEpochMilliseconds()
                model.addNote(
                    LocalNote(
                        id = today.toString(),
                        text = text.trim(),
                        level = level,
                        fixedStart = if (mode == "fixed") m else null,
                        notBefore = if (mode == "after") m else null,
                        notAfter = if (mode == "by") m else null,
                        date = if (todayOnly || mode == "fixed") model.state.value.brief?.date else null,
                    )
                )
                onClose()
            }) { Text(t("save")) }
        },
        dismissButton = { TextButton(onClick = onClose) { Text(t("cancel")) } },
    )
}

@Composable
fun SettingsScreen(model: AppModel, app: AppState, t: (String) -> String, about: @Composable () -> Unit = {}) {
    var editing by remember { mutableStateOf<ImportanceCategory?>(null) }
    var creating by remember { mutableStateOf(false) }
    var editingProject by remember { mutableStateOf<ProjectDef?>(null) }
    var creatingProject by remember { mutableStateOf(false) }
    var quietFrom by remember { mutableStateOf(fmt(app.settings.quietStart)) }
    var quietTo by remember { mutableStateOf(fmt(app.settings.quietEnd)) }
    var vip by remember { mutableStateOf(app.settings.vipPeople.joinToString(", ")) }
    var morning by remember { mutableStateOf(fmt(app.morningMinute)) }
    var names by remember { mutableStateOf(app.settings.myNames.joinToString(", ")) }
    var topics by remember { mutableStateOf(app.settings.taskTopics.joinToString(", ")) }

    LazyColumn(Modifier.fillMaxSize().padding(horizontal = 16.dp)) {
        item {
            SectionTitle(t("importance"))
            app.categories.forEach { c ->
                Row(Modifier.fillMaxWidth().padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                    LevelBadge(c.level, 28); Spacer(Modifier.width(12.dp))
                    Column(Modifier.weight(1f)) {
                        Text("${c.name} · ${c.level.label(t)}", style = MaterialTheme.typography.bodyLarge)
                        val rules = (c.calendars + c.people + c.taskLists + c.keywords).take(6).joinToString(", ")
                        if (rules.isNotBlank()) Text(rules, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    TextButton(onClick = { editing = c }) { Text("✎") }
                }
            }
            OutlinedButton(onClick = { creating = true }) { Text("+ " + t("add_category")) }
            HorizontalDivider(Modifier.padding(top = 12.dp))

            SectionTitle(t("projects_edit"))
            Text(t("projects_hint"), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            app.projects.sortedWith(compareBy({ it.hidden }, { -it.mentions })).forEach { p ->
                Row(Modifier.fillMaxWidth().padding(vertical = 6.dp).alpha(if (p.hidden) 0.5f else 1f), verticalAlignment = Alignment.CenterVertically) {
                    LevelBadge(p.level ?: Level.NORMAL, 24); Spacer(Modifier.width(12.dp))
                    Column(Modifier.weight(1f)) {
                        Text(p.name + if (p.hidden) " · ${t("hidden")}" else "", style = MaterialTheme.typography.bodyLarge)
                        Text(
                            listOfNotNull(
                                p.keywords.take(4).joinToString(", "),
                                if (p.auto) t("auto") else null,
                                "${p.mentions} · ${t("since")} ${p.firstSeen}",
                            ).joinToString(" · "),
                            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    TextButton(onClick = { editingProject = p }) { Text("✎") }
                }
            }
            OutlinedButton(onClick = { creatingProject = true }) { Text("+ " + t("add_project")) }
            HorizontalDivider(Modifier.padding(top = 12.dp))

            SectionTitle(t("email_period"))
            Text(t("email_period_hint"), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf(1, 2, 3, 7, 14, 30).forEach { d ->
                    FilterChip(
                        selected = app.settings.emailDays == d,
                        onClick = { model.setSettings(app.settings.copy(emailDays = d)); model.sync() },
                        label = { Text(if (d == 1) t("day1") else "$d ${t("days")}") },
                    )
                }
            }
            OutlinedTextField(names, { names = it }, label = { Text(t("my_names")) }, modifier = Modifier.fillMaxWidth().padding(top = 8.dp))
            Text(t("my_names_hint"), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            HorizontalDivider(Modifier.padding(top = 12.dp))

            SectionTitle(t("quiet"))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(quietFrom, { quietFrom = it }, label = { Text(t("from")) }, singleLine = true, modifier = Modifier.weight(1f))
                OutlinedTextField(quietTo, { quietTo = it }, label = { Text(t("to")) }, singleLine = true, modifier = Modifier.weight(1f))
            }
            OutlinedTextField(vip, { vip = it }, label = { Text(t("vip")) }, modifier = Modifier.fillMaxWidth().padding(top = 8.dp))
            OutlinedTextField(topics, { topics = it }, label = { Text(t("task_topics")) }, modifier = Modifier.fillMaxWidth().padding(top = 8.dp))
            Text(t("task_topics_hint"), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            OutlinedTextField(morning, { morning = it }, label = { Text(t("morning")) }, singleLine = true, modifier = Modifier.padding(top = 8.dp))
            Button(onClick = {
                val qs = parseHm(quietFrom); val qe = parseHm(quietTo)
                model.setSettings(app.settings.copy(
                    quietStart = qs ?: app.settings.quietStart, quietEnd = qe ?: app.settings.quietEnd, vipPeople = csv(vip), myNames = csv(names), taskTopics = csv(topics)))
                parseHm(morning)?.let { model.setMorningMinute(it) }
            }, modifier = Modifier.padding(top = 8.dp)) { Text(t("save")) }
            HorizontalDivider(Modifier.padding(top = 12.dp))

            SectionTitle(t("write_back"))
            ToggleRow(t("tasks_write_back"), app.settings.tasksWriteBack, note = t("tasks_write_back_note")) {
                model.setSettings(app.settings.copy(tasksWriteBack = it))
            }
            if (app.pendingTaskWrites.isNotEmpty()) Text(
                "${t("tasks_pending")}: ${app.pendingTaskWrites.size}",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error,
            )
            HorizontalDivider(Modifier.padding(top = 12.dp))

            SectionTitle(t("nr_list"))
            if (app.settings.notRelevant.isEmpty()) Text(t("nr_empty"), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            app.settings.notRelevant.reversed().forEach { r ->
                Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(r.title, style = MaterialTheme.typography.bodyMedium)
                        Text(
                            when (r.scope) {
                                "SENDER" -> t("nr_sender_short").replace("%1", r.sender)
                                "ITEM" -> t("nr_item_short")
                                else -> t("nr_similar_short")
                            } + if (r.date.isNotBlank()) " · ${r.date}" else "",
                            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    TextButton(onClick = { model.restoreNotRelevant(r) }) { Text(t("restore")) }
                }
            }
            HorizontalDivider(Modifier.padding(top = 12.dp))

            SectionTitle(t("privacy"))
            ToggleRow(t("app_lock"), app.appLock) { model.setAppLock(it) }
            ToggleRow(t("block_shots"), app.blockScreenshots) { model.setBlockScreenshots(it) }
            OutlinedButton(onClick = { model.deleteAllData() }, modifier = Modifier.padding(top = 8.dp)) { Text(t("delete_all")) }
            HorizontalDivider(Modifier.padding(top = 12.dp))

            SectionTitle(t("language"))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilterChip(selected = app.language == LanguageMode.SYSTEM, onClick = { model.setLanguage(LanguageMode.SYSTEM) }, label = { Text(t("system")) })
                FilterChip(selected = app.language == LanguageMode.ENGLISH, onClick = { model.setLanguage(LanguageMode.ENGLISH) }, label = { Text("English") })
                FilterChip(selected = app.language == LanguageMode.HEBREW, onClick = { model.setLanguage(LanguageMode.HEBREW) }, label = { Text("עברית") })
            }
            HorizontalDivider(Modifier.padding(top = 12.dp))
            about()
            Spacer(Modifier.height(32.dp))
        }
    }
    val currentProject = editingProject
    if (currentProject != null || creatingProject) ProjectDialog(currentProject, t,
        today = model.state.value.brief?.date ?: "",
        onSave = { model.saveProject(currentProject, it); editingProject = null; creatingProject = false },
        onDelete = { currentProject?.let { model.deleteProject(it) }; editingProject = null },
        onClose = { editingProject = null; creatingProject = false })
    val current = editing
    if (current != null || creating) CategoryDialog(current, t,
        onSave = { model.saveCategory(current, it); editing = null; creating = false },
        onDelete = { current?.let { model.deleteCategory(it) }; editing = null },
        onClose = { editing = null; creating = false })
}

@Composable
fun CategoryDialog(
    c: ImportanceCategory?, t: (String) -> String,
    onSave: (ImportanceCategory) -> Unit, onDelete: () -> Unit, onClose: () -> Unit,
) {
    var name by remember { mutableStateOf(c?.name ?: "") }
    var level by remember { mutableStateOf(c?.level ?: Level.HIGH) }
    var keywords by remember { mutableStateOf(c?.keywords?.joinToString(", ") ?: "") }
    var calendars by remember { mutableStateOf(c?.calendars?.joinToString(", ") ?: "") }
    var people by remember { mutableStateOf(c?.people?.joinToString(", ") ?: "") }
    var lists by remember { mutableStateOf(c?.taskLists?.joinToString(", ") ?: "") }
    AlertDialog(
        onDismissRequest = onClose,
        title = { Text(c?.name ?: t("add_category")) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                OutlinedTextField(name, { name = it }, label = { Text(t("name")) }, singleLine = true)
                Text(t("level"), style = MaterialTheme.typography.labelLarge, modifier = Modifier.padding(top = 8.dp))
                LevelPicker(level, t) { if (it != null) level = it }
                OutlinedTextField(calendars, { calendars = it }, label = { Text(t("cal_names")) })
                OutlinedTextField(people, { people = it }, label = { Text(t("people")) })
                OutlinedTextField(lists, { lists = it }, label = { Text(t("task_lists")) })
                OutlinedTextField(keywords, { keywords = it }, label = { Text(t("keywords")) })
            }
        },
        confirmButton = {
            TextButton(enabled = name.isNotBlank(), onClick = {
                onSave(ImportanceCategory(name.trim(), level, csv(keywords), csv(calendars), csv(people), csv(lists)))
            }) { Text(t("save")) }
        },
        dismissButton = {
            Row {
                if (c != null) TextButton(onClick = onDelete) { Text(t("delete")) }
                TextButton(onClick = onClose) { Text(t("cancel")) }
            }
        },
    )
}

@Composable
fun ProjectDialog(
    p: ProjectDef?, t: (String) -> String, today: String,
    onSave: (ProjectDef) -> Unit, onDelete: () -> Unit, onClose: () -> Unit,
) {
    var name by remember { mutableStateOf(p?.name ?: "") }
    var level by remember { mutableStateOf(p?.level) }
    var keywords by remember { mutableStateOf(p?.keywords?.joinToString(", ") ?: "") }
    var people by remember { mutableStateOf(p?.people?.joinToString(", ") ?: "") }
    var hidden by remember { mutableStateOf(p?.hidden ?: false) }
    AlertDialog(
        onDismissRequest = onClose,
        title = { Text(p?.name ?: t("add_project")) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                OutlinedTextField(name, { name = it }, label = { Text(t("name")) }, singleLine = true)
                Text(t("level"), style = MaterialTheme.typography.labelLarge, modifier = Modifier.padding(top = 8.dp))
                LevelPicker(level, t, allowNone = true) { level = it }
                OutlinedTextField(keywords, { keywords = it }, label = { Text(t("keywords")) })
                OutlinedTextField(people, { people = it }, label = { Text(t("people")) })
                ToggleRow(t("hidden"), hidden) { hidden = it }
            }
        },
        confirmButton = {
            TextButton(enabled = name.isNotBlank(), onClick = {
                val kw = csv(keywords).ifEmpty { listOf(name.trim().lowercase()) }
                onSave(
                    (p ?: ProjectDef(id = "u-" + name.trim().lowercase().hashCode().toUInt().toString(16), name = "",
                        keywords = emptyList(), firstSeen = today, lastSeen = today))
                        .copy(name = name.trim(), level = level, keywords = kw, people = csv(people), hidden = hidden)
                )
            }) { Text(t("save")) }
        },
        dismissButton = {
            Row {
                if (p != null) TextButton(onClick = onDelete) { Text(t("delete")) }
                TextButton(onClick = onClose) { Text(t("cancel")) }
            }
        },
    )
}
