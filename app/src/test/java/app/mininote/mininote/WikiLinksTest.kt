package app.mininote.mininote

import app.mininote.mininote.util.LinkIndexer
import app.mininote.mininote.util.LinkableNote
import app.mininote.mininote.util.buildTitleIndex
import app.mininote.mininote.util.findWikiLinks
import app.mininote.mininote.util.findWikiTrigger
import app.mininote.mininote.util.suggestTitles
import app.mininote.mininote.util.normalizeTitle
import app.mininote.mininote.util.parseWikiLinks
import app.mininote.mininote.util.unescapeWikiBrackets
import app.mininote.mininote.util.wikiSnippet
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class WikiLinksParseTest {
    @Test fun plain() {
        val l = parseWikiLinks("См. [[B]] тут").single()
        assertEquals("B", l.target); assertNull(l.alias); assertEquals("B", l.display)
        assertEquals(IntRange(4, 8), l.range)
    }

    @Test fun alias() {
        val l = parseWikiLinks("[[B|подробнее]]").single()
        assertEquals("B", l.target); assertEquals("подробнее", l.alias); assertEquals("подробнее", l.display)
    }

    @Test fun emptyAliasFallsBackToTarget() = assertEquals("B", parseWikiLinks("[[B|]]").single().display)

    @Test fun several() = assertEquals(listOf("A", "B c", "D"), parseWikiLinks("[[A]] и [[B c|x]]\n[[ D ]]").map { it.target })

    @Test fun inlineCodeIgnored() = assertTrue(parseWikiLinks("текст `[[B]]` текст").isEmpty())

    @Test fun doubleBacktickCodeIgnored() = assertTrue(parseWikiLinks("a ``x [[B]] ` y`` b").isEmpty())

    @Test fun linkAfterCodeStillFound() = assertEquals(listOf("C"), parseWikiLinks("`[[B]]` и [[C]]").map { it.target })

    @Test fun unclosedBacktickIsText() = assertEquals(listOf("B"), parseWikiLinks("`oops [[B]]").map { it.target })

    @Test fun fencedBlockIgnored() =
        assertEquals(listOf("C"), parseWikiLinks("```\n[[B]]\n```\n[[C]]").map { it.target })

    @Test fun tildeFenceIgnored() = assertTrue(parseWikiLinks("~~~kotlin\n[[B]]\n~~~").isEmpty())

    @Test fun unclosedFenceCoversRest() = assertTrue(parseWikiLinks("```\n[[B]]\n[[C]]").isEmpty())

    @Test fun malformed() {
        assertTrue(parseWikiLinks("[[]] [[ ]] [[a] [b]] [[a\nb]] [[[x]]]").none { it.target.isBlank() })
        assertEquals(listOf("x"), parseWikiLinks("[[[x]]]").map { it.target })
    }

    @Test fun noLinks() = assertTrue(parseWikiLinks("просто [ссылка](http://x) и [b]").isEmpty())

    @Test fun findInPlainTextDoesNotMask() = assertEquals(1, findWikiLinks("`[[B]]`").size)

    @Test fun caseInsensitiveNormalize() {
        assertEquals(normalizeTitle("  Заметка "), normalizeTitle("заМЕТКА"))
    }
}

class WikiIndexTest {
    private fun n(id: Long, title: String, text: String = "") = LinkableNote(id, title, text)

    @Test fun caseInsensitiveLookup() = assertEquals(2L, buildTitleIndex(listOf(n(1, "A"), n(2, "B")))["b"])

    @Test fun duplicateTitleFirstWins() =
        assertEquals(1L, buildTitleIndex(listOf(n(1, "Same"), n(2, "same")))["same"])

    @Test fun blankTitlesSkipped() = assertTrue(buildTitleIndex(listOf(n(1, ""), n(2, "  "))).isEmpty())
}

class BacklinksTest {
    private fun n(id: Long, title: String, text: String = "") = LinkableNote(id, title, text)
    private val indexer: LinkIndexer get() = LinkIndexer()

    @Test fun noNotes() = assertTrue(indexer.backlinksTo(1, emptyList()).isEmpty())

    @Test fun excludesSelf() {
        val notes = listOf(n(1, "A", "[[A]]"), n(2, "B", "[[a]]"))
        assertEquals(listOf(2L), indexer.backlinksTo(1, notes).map { it.localId })
    }

    @Test fun noDuplicatesForRepeatedLinks() {
        val notes = listOf(n(1, "B"), n(2, "A", "[[B]] [[b]] [[B|x]]"))
        assertEquals(listOf(2L), indexer.backlinksTo(1, notes).map { it.localId })
    }

    @Test fun codeLinksDontCount() {
        val notes = listOf(n(1, "B"), n(2, "A", "`[[B]]`"))
        assertTrue(indexer.backlinksTo(1, notes).isEmpty())
    }

    @Test fun duplicateTitlesOnlyFirstGetsBacklink() {
        val notes = listOf(n(1, "B"), n(2, "B"), n(3, "A", "[[B]]"))
        assertEquals(listOf(3L), indexer.backlinksTo(1, notes).map { it.localId })
        assertTrue(indexer.backlinksTo(2, notes).isEmpty())
    }

    @Test fun updatesWhenLinkRemoved() {
        val ix = LinkIndexer()
        assertEquals(1, ix.backlinksTo(1, listOf(n(1, "B"), n(2, "A", "[[B]]"))).size)
        assertTrue(ix.backlinksTo(1, listOf(n(1, "B"), n(2, "A", "нет"))).isEmpty())
    }

    @Test fun deletedNoteDisappears() {
        val ix = LinkIndexer()
        assertEquals(1, ix.backlinksTo(1, listOf(n(1, "B"), n(2, "A", "[[B]]"))).size)
        assertTrue(ix.backlinksTo(1, listOf(n(1, "B"))).isEmpty())
    }

    @Test fun thousandsOfNotes() {
        val notes = (1L..5000L).map { n(it, "Note $it", "text [[Note ${it % 50 + 1}]] more") }
        val ix = LinkIndexer()
        ix.backlinksTo(1, notes)
        val start = System.nanoTime()
        ix.backlinksTo(2, notes) // второй вызов использует кэш разбора
        assertTrue("слишком медленно", (System.nanoTime() - start) / 1_000_000 < 500)
    }
}

class WikiUnescapeTest {
    @Test fun unescapesPairs() = assertEquals("[[B]]", unescapeWikiBrackets("\\[\\[B\\]\\]"))
    @Test fun leavesPlainText() = assertEquals("a [[B]]", unescapeWikiBrackets("a [[B]]"))
    @Test fun keepsSingleEscapedBracket() = assertEquals("a \\[b\\]", unescapeWikiBrackets("a \\[b\\]"))
    @Test fun keepsCode() = assertEquals("`\\[\\[B\\]\\]`", unescapeWikiBrackets("`\\[\\[B\\]\\]`"))
}

class WikiSnippetTest {
    @Test fun showsAliasAndTarget() = assertEquals("См. подробнее и C.", wikiSnippet("См. [[B|подробнее]] и [[C]]."))
    @Test fun truncates() = assertTrue(wikiSnippet("x".repeat(300), 50).length <= 51)
}

class WikiTriggerTest {
    @Test fun opensAfterBrackets() {
        val t = findWikiTrigger("a [[", 4)!!
        assertEquals(4, t.start); assertEquals("", t.query); assertEquals(4, t.end)
    }

    @Test fun filtersByTypedText() = assertEquals("Ну", findWikiTrigger("a [[Ну", 6)!!.query)

    @Test fun singleBracketDoesNotOpen() = assertNull(findWikiTrigger("a [b", 4))

    @Test fun closedByBrackets() = assertNull(findWikiTrigger("[[B]]", 5))

    @Test fun closedAfterTypingBrackets() = assertNull(findWikiTrigger("[[B]]x", 6))

    @Test fun closedWhenCaretLeavesLink() = assertNull(findWikiTrigger("[[B]] text", 10))

    @Test fun closedOnAlias() = assertNull(findWikiTrigger("[[B|al", 6))

    @Test fun closedOnNewLine() = assertNull(findWikiTrigger("[[B\nx", 5))

    @Test fun insideExistingLinkReplacesTail() {
        val text = "[[Hello]] x"
        val t = findWikiTrigger(text, 5)!!
        assertEquals("Hel", t.query); assertEquals(9, t.end)
    }

    @Test fun noPairedBracketsKeepsCaretEnd() = assertEquals(6, findWikiTrigger("[[abc def", 6)!!.end)

    @Test fun tooLongQueryCloses() = assertNull(findWikiTrigger("[[" + "a".repeat(200), 202))
}

class SuggestTest {
    @Test fun prefixBeforeInner() = assertEquals(listOf("Ab", "Zab"), suggestTitles(listOf("Zab", "Ab"), "ab"))
    @Test fun caseInsensitiveAndDistinct() = assertEquals(listOf("Note"), suggestTitles(listOf("Note", "note", " NOTE "), "NO"))
    @Test fun emptyQueryReturnsFirst() = assertEquals(listOf("A", "B"), suggestTitles(listOf("A", "B"), ""))
    @Test fun limit() = assertEquals(3, suggestTitles((1..20).map { "n$it" }, "", 3).size)
}
