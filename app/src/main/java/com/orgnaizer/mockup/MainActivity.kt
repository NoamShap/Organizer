package com.orgnaizer.mockup

import android.os.Bundle
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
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
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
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

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        setContent {
            OrgnaizerApp(onSecureChanged = { secure ->
                if (secure) window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
                else window.clearFlags(WindowManager.LayoutParams.FLAG_SECURE)
            })
        }
    }
}

@Composable
fun OrgnaizerApp(onSecureChanged: (Boolean) -> Unit) {
    val dark = isSystemInDarkTheme()
    val colors = if (dark) darkColorScheme() else lightColorScheme()
    var hebrew by remember { mutableStateOf(false) }
    var locked by remember { mutableStateOf(true) }
    var secure by remember { mutableStateOf(true) }
    var appLock by remember { mutableStateOf(true) }
    var tab by remember { mutableStateOf(0) }
    val items = remember { mutableStateListOf<Item>().apply { addAll(SampleData.items()) } }

    // Apply screenshot blocking whenever the setting changes.
    LaunchedEffect(secure) { onSecureChanged(secure) }

    MaterialTheme(colorScheme = colors) {
        CompositionLocalProvider(
            LocalLayoutDirection provides if (hebrew) LayoutDirection.Rtl else LayoutDirection.Ltr
        ) {
            val t: (String) -> String = { Strings.get(it, hebrew) }
            if (locked && appLock) {
                LockScreen(t) { locked = false }
            } else {
                Scaffold(
                    bottomBar = {
                        NavigationBar {
                            NavigationBarItem(selected = tab == 0, onClick = { tab = 0 },
                                icon = { Text("☀") }, label = { Text(t("today")) })
                            NavigationBarItem(selected = tab == 1, onClick = { tab = 1 },
                                icon = { Text("⇄") }, label = { Text(t("sources")) })
                            NavigationBarItem(selected = tab == 2, onClick = { tab = 2 },
                                icon = { Text("⚙") }, label = { Text(t("settings")) })
                        }
                    }
                ) { padding ->
                    Box(Modifier.padding(padding).fillMaxSize()) {
                        when (tab) {
                            0 -> TodayScreen(items, t, hebrew)
                            1 -> SourcesScreen(t)
                            else -> SettingsScreen(
                                t = t,
                                hebrew = hebrew, onHebrew = { hebrew = it },
                                secure = secure, onSecure = { secure = it },
                                appLock = appLock, onAppLock = { appLock = it },
                            )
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
        Column(
            Modifier.fillMaxSize().padding(32.dp),
            verticalArrangement = Arrangement.Center,
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Text("🔒", fontSize = 48.sp)
            Spacer(Modifier.height(16.dp))
            Text(t("locked"), style = MaterialTheme.typography.headlineSmall)
            Spacer(Modifier.height(24.dp))
            Button(onClick = onUnlock) { Text(t("unlock")) }
            Spacer(Modifier.height(12.dp))
            Text(t("unlock_hint"), style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
fun LevelBadge(level: Level, size: Int = 32) {
    Box(
        Modifier.size(size.dp).background(level.color, CircleShape),
        contentAlignment = Alignment.Center,
    ) {
        Text(level.symbol, color = Color.White, fontWeight = FontWeight.Bold, fontSize = (size / 2.2).sp)
    }
}

@Composable
fun SectionTitle(text: String) {
    Text(
        text,
        style = MaterialTheme.typography.titleMedium,
        fontWeight = FontWeight.SemiBold,
        modifier = Modifier.padding(top = 20.dp, bottom = 8.dp),
    )
}

@Composable
fun TodayScreen(items: MutableList<Item>, t: (String) -> String, hebrew: Boolean) {
    var accepted by remember { mutableStateOf(false) }
    val timed = items.filter { it.kind == Kind.TIMED }.sortedBy { it.start }
    val flexible = items.filter { it.kind == Kind.FLEXIBLE }
        .sortedWith(compareBy<Item> { it.status != Status.OPEN }.thenBy { it.level.ordinal }.thenBy { it.start })
    val doneCount = items.count { it.status != Status.OPEN }

    fun update(item: Item) {
        val i = items.indexOfFirst { it.id == item.id }
        if (i >= 0) items[i] = item
    }

    LazyColumn(Modifier.fillMaxSize().padding(horizontal = 16.dp)) {
        item {
            Column(Modifier.padding(top = 16.dp)) {
                Text(t("date"), style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
                Text(
                    "${t("demo_time")} ${fmt(DEMO_NOW)} · " +
                        Strings.get("summary_fmt", hebrew).format(timed.size, flexible.size, doneCount),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(Modifier.height(8.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Level.entries.forEach { lv ->
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            LevelBadge(lv, 18)
                            Spacer(Modifier.width(4.dp))
                            Text(if (hebrew) lv.labelHe else lv.label, style = MaterialTheme.typography.labelSmall)
                        }
                    }
                }
                Spacer(Modifier.height(12.dp))
                Card(
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.errorContainer),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(
                        "⚠ " + t("conflict"),
                        modifier = Modifier.padding(12.dp),
                        color = MaterialTheme.colorScheme.onErrorContainer,
                    )
                }
                Text(
                    t("hint"),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = 8.dp),
                )
            }
        }

        item { SectionTitle("${t("brief")} · ${t("timed")}") }
        items(timed, key = { it.id }) { ItemRow(it, t) { changed -> update(changed) } }

        item { SectionTitle(t("anytime")) }
        items(flexible, key = { it.id }) { ItemRow(it, t) { changed -> update(changed) } }

        item {
            SectionTitle(t("projects"))
            SampleData.projects.forEach { p ->
                Row(Modifier.padding(vertical = 4.dp), verticalAlignment = Alignment.Top) {
                    LevelBadge(p.level, 18)
                    Spacer(Modifier.width(8.dp))
                    Text(buildString { append(p.name); append(": "); append(p.status) },
                        style = MaterialTheme.typography.bodyMedium)
                }
            }
        }

        item {
            SectionTitle(t("not_today"))
            SampleData.notToday.forEach { ItemRow(it, t) {} }
        }

        item {
            Row(
                Modifier.fillMaxWidth().padding(vertical = 20.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                OutlinedButton(onClick = { accepted = false }, modifier = Modifier.weight(1f)) { Text(t("replan")) }
                Button(onClick = { accepted = true }, modifier = Modifier.weight(1f)) {
                    Text(if (accepted) "✓ " + t("accepted") else t("accept"))
                }
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun ItemRow(item: Item, t: (String) -> String, onChange: (Item) -> Unit) {
    var expanded by remember { mutableStateOf(false) }
    val done = item.status != Status.OPEN
    val timeText = when {
        item.kind == Kind.TIMED && item.start != null && item.end != null -> "${fmt(item.start)}–${fmt(item.end)}"
        item.start != null -> "${item.restriction} · ~${fmt(item.start)}"
        else -> item.restriction ?: ""
    }
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 4.dp)
            .border(
                width = 2.dp,
                color = if (done) Color.Transparent else item.level.color.copy(alpha = 0.6f),
                shape = RoundedCornerShape(12.dp),
            )
            .combinedClickable(
                onClick = { expanded = !expanded },
                onLongClick = { onChange(item.copy(level = item.level.next())) },
            ),
        shape = RoundedCornerShape(12.dp),
    ) {
        Row(Modifier.padding(12.dp).alpha(if (done) 0.5f else 1f), verticalAlignment = Alignment.CenterVertically) {
            LevelBadge(item.level)
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    item.title,
                    style = MaterialTheme.typography.bodyLarge,
                    fontWeight = FontWeight.Medium,
                    textDecoration = if (done) TextDecoration.LineThrough else null,
                )
                Text(
                    "$timeText · ${item.minutes} min · ${item.source.label}",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                if (item.status == Status.AUTO_DONE) {
                    Text(t("auto_done"), style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.primary)
                }
                if (expanded) {
                    Spacer(Modifier.height(6.dp))
                    Text(item.reason, style = MaterialTheme.typography.bodySmall)
                    Text("${item.category} · ${item.level.label}" + (item.project?.let { " · $it" } ?: ""),
                        style = MaterialTheme.typography.bodySmall)
                    Text(t("open_source"), style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.primary)
                }
            }
            Checkbox(
                checked = done,
                onCheckedChange = { checked ->
                    onChange(item.copy(status = if (checked) Status.DONE else Status.OPEN))
                },
            )
        }
    }
}

@Composable
fun SourcesScreen(t: (String) -> String) {
    var workspace by remember { mutableStateOf(true) }
    val enabled = remember {
        mutableStateListOf(Source.GMAIL, Source.CALENDAR, Source.TASKS, Source.KEEP)
    }

    @Composable
    fun SourceRow(source: Source, available: Boolean = true, note: String? = null) {
        Row(
            Modifier.fillMaxWidth().padding(vertical = 6.dp).alpha(if (available) 1f else 0.45f),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f)) {
                Text(source.label, style = MaterialTheme.typography.bodyLarge)
                if (note != null) Text(note, style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Switch(
                checked = available && source in enabled,
                enabled = available,
                onCheckedChange = { on -> if (on) enabled.add(source) else enabled.remove(source) },
            )
        }
    }

    @Composable
    fun LaterRow(name: String) {
        Row(Modifier.fillMaxWidth().padding(vertical = 6.dp).alpha(0.45f)) {
            Text(name, Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge)
            Text(t("later"), style = MaterialTheme.typography.labelMedium)
        }
    }

    LazyColumn(Modifier.fillMaxSize().padding(horizontal = 16.dp)) {
        item {
            SectionTitle(t("account"))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilterChip(selected = !workspace, onClick = { workspace = false }, label = { Text(t("personal")) })
                FilterChip(selected = workspace, onClick = { workspace = true }, label = { Text(t("workspace")) })
            }
            Text(t("read_only"), style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 8.dp))

            SectionTitle(t("email"))
            SourceRow(Source.GMAIL)
            LaterRow("Outlook (personal)")
            HorizontalDivider()

            SectionTitle(t("calendar"))
            SourceRow(Source.CALENDAR, note = "Personal, Family, Work (you pick which calendars)")
            HorizontalDivider()

            SectionTitle(t("tasks"))
            SourceRow(Source.TASKS)
            LaterRow("Todoist")
            LaterRow("Microsoft To Do")
            HorizontalDivider()

            SectionTitle(t("notes"))
            SourceRow(Source.KEEP, available = workspace, note = t("workspace_only"))
            SourceRow(Source.NOTES)
            Spacer(Modifier.height(24.dp))
        }
    }
}

@Composable
fun SettingsScreen(
    t: (String) -> String,
    hebrew: Boolean, onHebrew: (Boolean) -> Unit,
    secure: Boolean, onSecure: (Boolean) -> Unit,
    appLock: Boolean, onAppLock: (Boolean) -> Unit,
) {
    LazyColumn(Modifier.fillMaxSize().padding(horizontal = 16.dp)) {
        item {
            SectionTitle(t("importance"))
            SampleData.categories.forEach { c ->
                Row(Modifier.padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                    LevelBadge(c.level, 28)
                    Spacer(Modifier.width(12.dp))
                    Column {
                        Text("${c.name} · ${if (hebrew) c.level.labelHe else c.level.label}",
                            style = MaterialTheme.typography.bodyLarge)
                        Text(c.rules, style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
            HorizontalDivider(Modifier.padding(top = 8.dp))

            SectionTitle(t("quiet"))
            Text("22:00 – 07:00", style = MaterialTheme.typography.bodyLarge)
            HorizontalDivider(Modifier.padding(top = 12.dp))

            SectionTitle(t("privacy"))
            ToggleRow(t("app_lock"), appLock, onAppLock)
            ToggleRow(t("block_shots"), secure, onSecure)
            OutlinedButton(onClick = {}, modifier = Modifier.padding(top = 8.dp)) { Text(t("delete")) }
            HorizontalDivider(Modifier.padding(top = 12.dp))

            SectionTitle(t("language"))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilterChip(selected = !hebrew, onClick = { onHebrew(false) }, label = { Text("English") })
                FilterChip(selected = hebrew, onClick = { onHebrew(true) }, label = { Text("עברית") })
            }
            Spacer(Modifier.height(32.dp))
        }
    }
}

@Composable
fun ToggleRow(label: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(
        Modifier.fillMaxWidth().clickable { onChange(!checked) }.padding(vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(label, Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge)
        Switch(checked = checked, onCheckedChange = onChange)
    }
}
