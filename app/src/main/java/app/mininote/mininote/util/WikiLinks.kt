package app.mininote.mininote.util

import java.util.Locale

/** Ссылка `[[Название]]` / `[[Название|алиас]]`; [range] — позиция всей записи вместе со скобками. */
data class WikiLink(val range: IntRange, val target: String, val alias: String?) {
    val display: String get() = alias?.takeIf { it.isNotBlank() } ?: target
}

// Название и алиас не содержат скобок и переводов строки; `|` отделяет алиас.
private val wikiRegex = Regex("""\[\[([^\[\]|\n]+?)(?:\|([^\[\]\n]*))?]]""")

/**
 * Ссылки в обычном тексте без разметки кода: используется и рендерером (там блоки кода уже
 * отсеяны деревом commonmark), и [parseWikiLinks], который сам маскирует код.
 */
fun findWikiLinks(text: String): List<WikiLink> {
    if (!text.contains("[[")) return emptyList()
    return wikiRegex.findAll(text).mapNotNull { m ->
        val target = m.groupValues[1].trim()
        if (target.isEmpty()) null else WikiLink(m.range, target, m.groups[2]?.value?.trim())
    }.toList()
}

/** Ссылки в сыром markdown; `[[...]]` внутри блоков кода и инлайн-кода остаётся обычным текстом. */
fun parseWikiLinks(markdown: String): List<WikiLink> {
    if (!markdown.contains("[[")) return emptyList()
    return findWikiLinks(maskCode(markdown))
}

private val fenceOpen = Regex("""^ {0,3}(`{3,}|~{3,})""")

/** Заменяет содержимое fenced-блоков и инлайн-кода пробелами, сохраняя длину и переводы строк. */
internal fun maskCode(markdown: String): String {
    val out = StringBuilder(markdown.length)
    var fence: String? = null
    for ((i, line) in markdown.split("\n").withIndex()) {
        if (i > 0) out.append('\n')
        val current = fence
        if (current != null) {
            val closes = line.trim().let { it.startsWith(current) && it.all { c -> c == current[0] } }
            if (closes) fence = null
            out.append(blank(line))
            continue
        }
        val open = fenceOpen.find(line)
        if (open != null && !(open.groupValues[1][0] == '`' && line.substring(open.range.last + 1).contains('`'))) {
            fence = open.groupValues[1]
            out.append(blank(line))
            continue
        }
        out.append(maskInlineCode(line))
    }
    return out.toString()
}

private fun blank(s: String) = " ".repeat(s.length)

private fun maskInlineCode(line: String): String {
    if (!line.contains('`')) return line
    val chars = line.toCharArray()
    var i = 0
    while (i < chars.size) {
        if (chars[i] != '`') { i++; continue }
        var n = 0
        while (i + n < chars.size && chars[i + n] == '`') n++
        // Закрывающая серия должна быть ровно той же длины.
        var j = i + n
        var close = -1
        while (j < chars.size) {
            if (chars[j] != '`') { j++; continue }
            var m = 0
            while (j + m < chars.size && chars[j + m] == '`') m++
            if (m == n) { close = j; break }
            j += m
        }
        if (close < 0) { i += n; continue }
        for (k in i until close + n) chars[k] = ' '
        i = close + n
    }
    return String(chars)
}

fun normalizeTitle(title: String): String = title.trim().lowercase(Locale.ROOT)

/**
 * Редактор может экранировать скобки (`\[\[`) — перед сохранением снимаем экранирование
 * у `[[`/`]]`, иначе ссылки перестанут работать. Код не трогаем.
 */
fun unescapeWikiBrackets(markdown: String): String {
    if (!markdown.contains("\\[") && !markdown.contains("\\]")) return markdown
    val masked = maskCode(markdown)
    val sb = StringBuilder(markdown.length)
    var i = 0
    while (i < markdown.length) {
        val c = markdown[i]
        if (c == '\\' && i + 1 < markdown.length && masked[i] == '\\' &&
            (markdown[i + 1] == '[' || markdown[i + 1] == ']')
        ) {
            // Только если это часть пары: `\[\[` / `\]\]` либо `\[[` / `[\[` и т.п.
            val next = markdown[i + 1]
            val pairAfter = markdown.getOrNull(i + 2) == next ||
                (markdown.getOrNull(i + 2) == '\\' && markdown.getOrNull(i + 3) == next)
            val pairBefore = i > 0 && markdown[i - 1] == next
            if (pairAfter || pairBefore) { i++; continue }
        }
        sb.append(c)
        i++
    }
    return sb.toString()
}

/** Заметка для разрешения ссылок и подсказок. */
data class LinkableNote(val localId: Long, val title: String, val note: String)

/** Упоминание: заметка [localId] ссылается на текущую. */
data class Backlink(val localId: Long, val title: String, val snippet: String)

/** Заголовок (в нижнем регистре) → первая заметка списка с таким заголовком. */
fun buildTitleIndex(notes: List<LinkableNote>): Map<String, Long> {
    val index = HashMap<String, Long>(notes.size * 2)
    for (n in notes) {
        val key = normalizeTitle(n.title)
        if (key.isNotEmpty()) index.putIfAbsent(key, n.localId)
    }
    return index
}

/**
 * Считает ссылки и упоминания. Разбор текста заметки кэшируется по самому тексту, поэтому при
 * изменении одной заметки остальные не разбираются заново. Экземпляр не потокобезопасен —
 * использовать из одного потока/потока flow.
 */
class LinkIndexer {
    private class Cached(val text: String, val targets: List<WikiLink>)

    private val cache = HashMap<Long, Cached>()

    private fun linksOf(n: LinkableNote): List<WikiLink> {
        val hit = cache[n.localId]
        if (hit != null && hit.text == n.note) return hit.targets
        val links = parseWikiLinks(n.note)
        cache[n.localId] = Cached(n.note, links)
        return links
    }

    /** Заметки, ссылающиеся на [targetId]: без самой заметки и без повторов, в порядке списка. */
    fun backlinksTo(targetId: Long, notes: List<LinkableNote>, index: Map<String, Long> = buildTitleIndex(notes)): List<LinkableNote> {
        val live = notes.mapTo(HashSet()) { it.localId }
        cache.keys.retainAll(live)
        return notes.filter { n ->
            n.localId != targetId && linksOf(n).any { index[normalizeTitle(it.target)] == targetId }
        }
    }
}

/** Короткий фрагмент заметки для блока упоминаний: ссылки показываются как их видимый текст. */
fun wikiSnippet(markdown: String, maxLength: Int = 100): String {
    val flat = maskCode(markdown).let { masked ->
        // Подменяем ссылки в исходном тексте по позициям из маскированного.
        val links = findWikiLinks(masked)
        val sb = StringBuilder()
        var pos = 0
        for (l in links) {
            sb.append(markdown, pos, l.range.first).append(l.display)
            pos = l.range.last + 1
        }
        sb.append(markdown, pos, markdown.length).toString()
    }
    return deriveExcerpt(flat, maxLength)
}

/**
 * Незавершённая ссылка под куркором: [start] — позиция сразу после `[[`, [query] — набранный
 * текст, [end] — конец диапазона, который заменит выбор подсказки (включая уже стоящие `]]`).
 */
data class WikiTrigger(val start: Int, val query: String, val end: Int)

private const val MAX_QUERY = 100

/** null — курсор не внутри `[[...`: подсказку надо скрыть (в т.ч. после `]]`, `|`, перевода строки). */
fun findWikiTrigger(text: String, caret: Int): WikiTrigger? {
    if (caret < 2 || caret > text.length) return null
    var i = caret
    while (i > 0) {
        if (caret - i > MAX_QUERY) return null
        when (text[i - 1]) {
            ']', '|', '\n' -> return null
            '[' -> {
                if (i < 2 || text[i - 2] != '[') return null
                var end = caret
                while (end < text.length && text[end] != '[' && text[end] != ']' && text[end] != '\n' && text[end] != '|') end++
                val closes = text.startsWith("]]", end)
                return WikiTrigger(i, text.substring(i, caret), if (closes) end + 2 else caret)
            }
        }
        i--
    }
    return null
}

/** Подсказки: сначала названия, начинающиеся с запроса, затем содержащие его; без повторов. */
fun suggestTitles(titles: List<String>, query: String, limit: Int = 6): List<String> {
    val q = query.trim().lowercase(Locale.ROOT)
    val seen = HashSet<String>()
    val prefix = ArrayList<String>()
    val inner = ArrayList<String>()
    for (t in titles) {
        val key = t.trim().lowercase(Locale.ROOT)
        if (key.isEmpty() || !seen.add(key)) continue
        when {
            q.isEmpty() || key.startsWith(q) -> prefix.add(t.trim())
            key.contains(q) -> inner.add(t.trim())
        }
        if (prefix.size >= limit) break
    }
    return (prefix + inner).take(limit)
}
