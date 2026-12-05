package com.organizer.data

import com.organizer.core.Rules
import com.organizer.core.SourceItem
import com.organizer.core.SourceType
import io.ktor.client.HttpClient
import io.ktor.client.request.bearerAuth
import io.ktor.client.request.get
import io.ktor.client.request.patch
import io.ktor.client.request.setBody
import io.ktor.http.contentType
import io.ktor.client.request.parameter
import io.ktor.client.statement.HttpResponse
import io.ktor.client.statement.bodyAsText
import io.ktor.http.isSuccess
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.datetime.Instant
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import kotlinx.datetime.atStartOfDayIn
import kotlinx.datetime.plus
import kotlinx.datetime.DatePeriod
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull

/** Read-only Google scopes. The app never requests a write scope. */
object Scopes {
    const val EMAIL = "https://www.googleapis.com/auth/userinfo.email"
    const val GMAIL = "https://www.googleapis.com/auth/gmail.readonly"
    const val CALENDAR = "https://www.googleapis.com/auth/calendar.readonly"
    const val TASKS = "https://www.googleapis.com/auth/tasks.readonly"
    const val KEEP = "https://www.googleapis.com/auth/keep.readonly"
    /** Only used when the user ticks a Google Tasks item: lets the app mark it completed. */
    const val TASKS_WRITE = "https://www.googleapis.com/auth/tasks"

    fun forSources(sources: Set<SourceType>): List<String> = buildList {
        add(EMAIL)
        if (SourceType.GMAIL in sources) add(GMAIL)
        if (SourceType.CALENDAR in sources) add(CALENDAR)
        if (SourceType.TASKS in sources) add(TASKS)
        if (SourceType.KEEP in sources) add(KEEP)
    }
}

class GoogleApiException(val code: Int, message: String) : Exception(message)

// ---- small JSON helpers ----
internal fun JsonElement?.obj(): JsonObject? = this as? JsonObject
internal fun JsonElement?.arr(): JsonArray = (this as? JsonArray) ?: JsonArray(emptyList())
internal fun JsonObject?.str(key: String): String? = (this?.get(key) as? JsonPrimitive)?.contentOrNull
internal fun JsonObject?.bool(key: String): Boolean? = (this?.get(key) as? JsonPrimitive)?.booleanOrNull

data class Account(val email: String, val hostedDomain: String?) {
    /** Google Workspace (business) accounts carry a hosted domain; personal Gmail accounts do not. */
    val isWorkspace: Boolean get() = !hostedDomain.isNullOrBlank()
}

data class EmailView(
    val subject: String, val from: String, val to: String, val date: String, val body: String,
    val cc: String = "", val replyTo: String = "",
    /** The email's own HTML (with inline pictures embedded), shown as Gmail shows it. Null for plain-text mail. */
    val html: String? = null,
    /** True if the HTML loads pictures from the internet (blocked until the user taps Show images). */
    val hasRemoteImages: Boolean = false,
    /** Gmail web link to the conversation, for "Open in…". */
    val link: String? = null,
)

data class CalendarInfo(val id: String, val name: String, val selectedInGoogle: Boolean, val primary: Boolean)

/** Thin read-only client for the Google REST APIs the app uses. */
class GoogleClient(private val http: HttpClient) {
    private val json = Json { ignoreUnknownKeys = true }

    private suspend fun getJson(url: String, token: String, params: List<Pair<String, String>> = emptyList()): JsonObject {
        val resp: HttpResponse = http.get(url) {
            bearerAuth(token)
            params.forEach { (k, v) -> parameter(k, v) }
        }
        val body = resp.bodyAsText()
        if (!resp.status.isSuccess()) {
            val msg = runCatching { json.parseToJsonElement(body).obj()?.get("error").obj().str("message") }.getOrNull()
            throw GoogleApiException(resp.status.value, msg ?: "HTTP ${resp.status.value}")
        }
        return json.parseToJsonElement(body).obj() ?: JsonObject(emptyMap())
    }

    suspend fun account(token: String): Account {
        val o = getJson("https://www.googleapis.com/oauth2/v3/userinfo", token)
        return Account(o.str("email") ?: "", o.str("hd"))
    }

    // ---------------- Gmail ----------------

    /**
     * Inbox messages from the last [days] days: metadata and snippet only, except meeting summaries and
     * status reports, whose text is read so their action items can be found. Summaries you sent yourself
     * are included too. Message text stays in memory and is dropped after the rules run.
     */
    suspend fun gmail(token: String, email: String, days: Int = 2): List<SourceItem> = coroutineScope {
        val d = days.coerceIn(1, 30)
        val max = (20 + d * 15).coerceAtMost(200)
        suspend fun ids(q: String, limit: Int) = getJson(
            "https://gmail.googleapis.com/gmail/v1/users/me/messages", token,
            listOf("q" to q, "maxResults" to limit.toString()),
        )["messages"].arr().mapNotNull { it.obj().str("id") }
        val inbox = ids("in:inbox newer_than:${d}d -category:promotions -category:social -from:me", max)
        val mine = ids(
            "from:me newer_than:${d}d {subject:summary subject:notes subject:minutes subject:recap subject:status " +
                "subject:סיכום subject:סטטוס subject:פרוטוקול}", 20,
        )
        (inbox + mine).distinct().chunked(5).flatMap { chunk ->
            chunk.map { id -> async { message(token, email, id) } }.awaitAll()
        }
    }

    private suspend fun message(token: String, email: String, id: String): SourceItem {
        val m = getJson(
            "https://gmail.googleapis.com/gmail/v1/users/me/messages/$id", token,
            listOf(
                "format" to "metadata",
                "metadataHeaders" to "Subject",
                "metadataHeaders" to "From",
                "metadataHeaders" to "List-Unsubscribe",
            ),
        )
        val headers = m["payload"].obj()?.get("headers").arr().mapNotNull { h ->
            val o = h.obj()
            val n = o.str("name"); val v = o.str("value")
            if (n != null && v != null) n.lowercase() to v else null
        }.toMap()
        val labels = m["labelIds"].arr().mapNotNull { (it as? JsonPrimitive)?.contentOrNull }
        val subject = headers["subject"] ?: "(no subject)"
        val snippet = m.str("snippet") ?: ""
        val newsletter = headers.containsKey("list-unsubscribe")
        val threadId = m.str("threadId") ?: id
        var text = snippet
        if (!newsletter && (Rules.isMeetingSummary(subject, snippet) || Rules.isStatusUpdate(subject))) {
            text = runCatching { body(token, id) }.getOrNull()?.takeIf { it.isNotBlank() }?.take(8000) ?: snippet
        }
        return SourceItem(
            id = "gmail:$id",
            source = SourceType.GMAIL,
            title = subject,
            text = text,
            from = headers["from"] ?: "",
            link = gmailLink(email, threadId),
            threadKey = Rules.subjectKey(subject),
            isNewsletter = newsletter,
            isUnread = "UNREAD" in labels,
            receivedAt = m.str("internalDate")?.toLongOrNull(),
        )
    }

    /** One email for reading inside the app (headers + plain text). Nothing is stored. */
    suspend fun readEmail(token: String, id: String): EmailView {
        val m = getJson(
            "https://gmail.googleapis.com/gmail/v1/users/me/messages/$id", token,
            listOf("format" to "metadata", "metadataHeaders" to "Subject", "metadataHeaders" to "From",
                "metadataHeaders" to "To", "metadataHeaders" to "Date", "metadataHeaders" to "Cc",
                "metadataHeaders" to "Reply-To"),
        )
        val h = m["payload"].obj()?.get("headers").arr().mapNotNull { x ->
            val o = x.obj(); val n = o.str("name"); val v = o.str("value")
            if (n != null && v != null) n.lowercase() to v else null
        }.toMap()
        return EmailView(
            subject = h["subject"] ?: "(no subject)", from = h["from"] ?: "", to = h["to"] ?: "",
            date = h["date"] ?: "", cc = h["cc"] ?: "", replyTo = h["reply-to"] ?: "", body = runCatching { body(token, id) }.getOrNull()?.trim().orEmpty()
                .ifBlank { m.str("snippet") ?: "" }.take(20_000),
        ).let { v ->
            val html = runCatching { richHtml(token, id) }.getOrNull()
            if (html == null) v else v.copy(
                html = html,
                hasRemoteImages = Regex("""<img[^>]+src\s*=\s*["']?https?:""", RegexOption.IGNORE_CASE).containsMatchIn(html) ||
                    Regex("""url\(\s*["']?https?:""", RegexOption.IGNORE_CASE).containsMatchIn(html),
            )
        }
    }

    /**
     * The HTML part of a message with its inline pictures (cid: references) embedded as data: URIs,
     * so it renders like in Gmail without any further network access. Null if the message has no HTML.
     */
    private suspend fun richHtml(token: String, id: String): String? {
        val m = getJson("https://gmail.googleapis.com/gmail/v1/users/me/messages/$id", token, listOf("format" to "full"))
        var html: String? = null
        val inline = mutableMapOf<String, Pair<String, String>>() // content-id -> (mime, attachmentId or data)
        fun walk(part: JsonObject?) {
            if (part == null) return
            val mime = part.str("mimeType") ?: ""
            val body = part["body"].obj()
            if (mime == "text/html" && html == null) body.str("data")?.let { html = decodeBase64Url(it) }
            if (mime.startsWith("image/")) {
                val cid = part["headers"].arr().firstOrNull { it.obj().str("name").equals("Content-ID", true) }
                    .obj().str("value")?.trim()?.removePrefix("<")?.removeSuffix(">")
                val ref = body.str("attachmentId")?.let { "att:$it" } ?: body.str("data")?.let { "dat:$it" }
                if (cid != null && ref != null && (body.str("size")?.toIntOrNull() ?: 0) < 3_000_000) inline[cid] = mime to ref
            }
            part["parts"].arr().forEach { walk(it.obj()) }
        }
        walk(m["payload"].obj())
        var out = html ?: return null
        for ((cid, v) in inline.entries.take(20)) {
            if (!out.contains("cid:$cid")) continue
            val (mime, ref) = v
            val data = if (ref.startsWith("dat:")) ref.removePrefix("dat:") else runCatching {
                getJson("https://gmail.googleapis.com/gmail/v1/users/me/messages/$id/attachments/${ref.removePrefix("att:")}", token).str("data")
            }.getOrNull() ?: continue
            // Gmail returns base64url; data: URIs need standard base64.
            val std = data.replace('-', '+').replace('_', '/').let { it + "=".repeat((4 - it.length % 4) % 4) }
            out = out.replace("cid:$cid", "data:$mime;base64,$std")
        }
        return out
    }

    /** Plain text of a message: its text/plain part, or its HTML part with the tags removed. */
    private suspend fun body(token: String, id: String): String {
        val m = getJson(
            "https://gmail.googleapis.com/gmail/v1/users/me/messages/$id", token, listOf("format" to "full"),
        )
        var plain: String? = null
        var html: String? = null
        fun walk(part: JsonObject?) {
            if (part == null) return
            val mime = part.str("mimeType") ?: ""
            val data = part["body"].obj().str("data")
            if (data != null) {
                if (mime == "text/plain" && plain == null) plain = decodeBase64Url(data)
                if (mime == "text/html" && html == null) html = decodeBase64Url(data)
            }
            part["parts"].arr().forEach { walk(it.obj()) }
        }
        walk(m["payload"].obj())
        return plain ?: html?.let(::htmlToText) ?: ""
    }

    // ---------------- Calendar ----------------

    suspend fun calendars(token: String): List<CalendarInfo> =
        getJson("https://www.googleapis.com/calendar/v3/users/me/calendarList", token)["items"].arr().mapNotNull {
            val o = it.obj() ?: return@mapNotNull null
            CalendarInfo(
                id = o.str("id") ?: return@mapNotNull null,
                name = o.str("summaryOverride") ?: o.str("summary") ?: "Calendar",
                selectedInGoogle = o.bool("selected") ?: false,
                primary = o.bool("primary") ?: false,
            )
        }

    suspend fun events(token: String, calendars: List<CalendarInfo>, day: LocalDate, zone: TimeZone): List<SourceItem> {
        val from = day.atStartOfDayIn(zone)
        val to = day.plus(DatePeriod(days = 1)).atStartOfDayIn(zone)
        val out = mutableListOf<SourceItem>()
        for (cal in calendars) {
            val o = getJson(
                "https://www.googleapis.com/calendar/v3/calendars/${encodePath(cal.id)}/events", token,
                listOf(
                    "timeMin" to from.toString(), "timeMax" to to.toString(),
                    "singleEvents" to "true", "orderBy" to "startTime", "maxResults" to "100",
                ),
            )
            for (e in o["items"].arr()) {
                val ev = e.obj() ?: continue
                if (ev.str("status") == "cancelled") continue
                val declined = ev["attendees"].arr().any { a ->
                    a.obj().bool("self") == true && a.obj().str("responseStatus") == "declined"
                }
                if (declined) continue
                val startObj = ev["start"].obj()
                val endObj = ev["end"].obj()
                val allDay = startObj.str("dateTime") == null
                val start = startObj.str("dateTime")?.let { Instant.parse(it).toEpochMilliseconds() }
                    ?: startObj.str("date")?.let { LocalDate.parse(it).atStartOfDayIn(zone).toEpochMilliseconds() }
                val end = endObj.str("dateTime")?.let { Instant.parse(it).toEpochMilliseconds() }
                    ?: endObj.str("date")?.let { LocalDate.parse(it).atStartOfDayIn(zone).toEpochMilliseconds() }
                out += SourceItem(
                    id = "cal:${cal.id}:${ev.str("id")}",
                    source = SourceType.CALENDAR,
                    title = ev.str("summary") ?: "(busy)",
                    text = ev.str("description")?.take(300) ?: "",
                    start = start, end = end, allDay = allDay,
                    link = ev.str("htmlLink"),
                    calendarName = cal.name,
                    from = ev["organizer"].obj().let { o ->
                        if (o.bool("self") == true) "" else (o.str("displayName") ?: o.str("email") ?: "")
                    },
                    response = ev["attendees"].arr().firstOrNull { it.obj().bool("self") == true }
                        .obj().str("responseStatus") ?: "",
                )
            }
        }
        return out
    }

    // ---------------- Tasks ----------------

    suspend fun tasks(token: String): List<SourceItem> {
        val lists = getJson("https://tasks.googleapis.com/tasks/v1/users/@me/lists", token)["items"].arr()
        val out = mutableListOf<SourceItem>()
        for (l in lists) {
            val lo = l.obj() ?: continue
            val listId = lo.str("id") ?: continue
            val listName = lo.str("title") ?: ""
            val t = getJson(
                "https://tasks.googleapis.com/tasks/v1/lists/${encodePath(listId)}/tasks", token,
                listOf("showCompleted" to "false", "showHidden" to "false", "maxResults" to "100"),
            )
            for (x in t["items"].arr()) {
                val o = x.obj() ?: continue
                if (o.str("status") == "completed") continue
                val title = o.str("title")?.trim().orEmpty()
                if (title.isBlank()) continue
                out += SourceItem(
                    id = "task:${o.str("id")}",
                    externalRef = "$listId/${o.str("id")}",
                    source = SourceType.TASKS,
                    title = title,
                    text = (o.str("notes")?.take(300) ?: "") + if (o["links"].arr().any { it.obj().str("type") == "email" })
                        "\n(created from an email in Gmail)" else "",
                    dueDate = o.str("due"),
                    link = o["links"].arr().firstOrNull { it.obj().str("type") == "email" }.obj().str("link") ?: o.str("webViewLink"),
                    listName = listName,
                )
            }
        }
        return out
    }

    /** Marks a Google Task completed (or open again). The only write the app makes. */
    suspend fun setTaskDone(token: String, ref: String, done: Boolean) {
        val (listId, taskId) = ref.split("/", limit = 2).let { it[0] to it.getOrElse(1) { "" } }
        val body = if (done) """{"status":"completed"}""" else """{"status":"needsAction","completed":null}"""
        val resp = http.patch("https://tasks.googleapis.com/tasks/v1/lists/${encodePath(listId)}/tasks/${encodePath(taskId)}") {
            bearerAuth(token)
            contentType(io.ktor.http.ContentType.Application.Json)
            setBody(body)
        }
        if (!resp.status.isSuccess()) {
            val msg = runCatching { json.parseToJsonElement(resp.bodyAsText()).obj()?.get("error").obj().str("message") }.getOrNull()
            throw GoogleApiException(resp.status.value, msg ?: "HTTP ${resp.status.value}")
        }
    }

    // ---------------- Keep (Workspace accounts only) ----------------

    suspend fun keep(token: String): List<SourceItem> {
        val o = getJson("https://keep.googleapis.com/v1/notes", token, listOf("filter" to "trashed=false", "pageSize" to "50"))
        val out = mutableListOf<SourceItem>()
        for (n in o["notes"].arr()) {
            val note = n.obj() ?: continue
            val name = note.str("name") ?: continue
            val title = note.str("title").orEmpty()
            val link = "https://keep.google.com/#NOTE/${name.removePrefix("notes/")}"
            val body = note["body"].obj()
            val listItems = body?.get("list").obj()?.get("listItems").arr()
            if (listItems.isNotEmpty()) {
                listItems.forEachIndexed { i, li ->
                    val lo = li.obj()
                    if (lo.bool("checked") == true) return@forEachIndexed
                    val text = lo?.get("text").obj().str("text")?.trim().orEmpty()
                    if (text.isNotBlank()) out += SourceItem(
                        id = "keep:$name:$i", source = SourceType.KEEP, title = text,
                        listName = title, link = link,
                    )
                }
            } else {
                val text = body?.get("text").obj().str("text").orEmpty()
                if (Rules.containsAny("$title\n$text", listOf("#todo", "todo", "to do", "לעשות", "משימה"))) {
                    out += SourceItem(
                        id = "keep:$name", source = SourceType.KEEP, title = title.ifBlank { text.take(60) },
                        text = text.take(300), link = link,
                    )
                }
            }
        }
        return out
    }

    private fun encodePath(s: String): String = buildString {
        for (c in s) {
            if (c.isLetterOrDigit() || c in "-._~") append(c)
            else c.toString().encodeToByteArray().forEach { b ->
                append('%'); append(((b.toInt() and 0xFF) or 0x100).toString(16).substring(1).uppercase())
            }
        }
    }
}

@OptIn(kotlin.io.encoding.ExperimentalEncodingApi::class)
internal fun decodeBase64Url(data: String): String =
    kotlin.io.encoding.Base64.UrlSafe
        .withPadding(kotlin.io.encoding.Base64.PaddingOption.PRESENT_OPTIONAL)
        .decode(data.trim())
        .decodeToString()

internal fun htmlToText(html: String): String = html
    .replace(Regex("(?is)<(script|style)[^>]*>.*?</\\1>"), "")
    .replace(Regex("(?i)<br\\s*/?>|</(p|div|li|tr|h[1-6])>"), "\n")
    .replace(Regex("(?i)<li[^>]*>"), "- ")
    .replace(Regex("<[^>]+>"), "")
    .replace("&nbsp;", " ").replace("&amp;", "&").replace("&lt;", "<").replace("&gt;", ">")
    .replace("&quot;", "\"").replace("&#39;", "'")
    .lines().joinToString("\n") { it.trim() }

/** Web link to a Gmail conversation, for the right account (authuser) even when several are signed in. */
internal fun gmailLink(email: String, threadId: String): String {
    val user = if (email.contains('@')) "?authuser=" + email.replace("@", "%40").replace("+", "%2B") else ""
    return "https://mail.google.com/mail/u/0/$user#all/$threadId"
}

/** Splits an address header ("A <a@x>, \"B, C\" <b@x>") into lower-case addresses. */
fun addresses(header: String): List<String> {
    val out = mutableListOf<String>()
    var quoted = false
    val cur = StringBuilder()
    for (ch in header) {
        when {
            ch == '"' -> { quoted = !quoted; cur.append(ch) }
            ch == ',' && !quoted -> { out += cur.toString(); cur.clear() }
            else -> cur.append(ch)
        }
    }
    out += cur.toString()
    return out.map { com.organizer.core.Rules.address(it) }.filter { it.contains('@') }.distinct()
}
