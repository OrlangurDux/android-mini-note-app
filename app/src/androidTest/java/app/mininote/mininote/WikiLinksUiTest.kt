package app.mininote.mininote

import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import app.mininote.mininote.ui.components.markdown.MarkdownViewer
import app.mininote.mininote.ui.components.markdown.WikiSuggestions
import app.mininote.mininote.ui.notes.BacklinksSection
import app.mininote.mininote.util.Backlink
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test

class WikiLinksUiTest {
    @get:Rule val rule = createComposeRule()

    private val index = mapOf("b" to 2L)

    @Test fun tapOnLinkOpensNote() {
        var opened: Long? = null
        rule.setContent {
            MaterialTheme { MarkdownViewer("См. [[B]]", wikiTitleIndex = index, onOpenWikiLink = { opened = it }) }
        }
        rule.onNodeWithText("См. B", substring = true).performClick()
        // Клик по тексту-ссылке попадает в центр: проверяем и по самому тексту ссылки.
        if (opened == null) rule.onNodeWithText("B", substring = true).performClick()
        assertEquals(2L, opened)
    }

    @Test fun aliasIsShown() {
        rule.setContent { MaterialTheme { MarkdownViewer("[[b|подробнее]]", wikiTitleIndex = index) } }
        rule.onNodeWithText("подробнее").assertIsDisplayed()
    }

    @Test fun missingLinkIsMutedAndNotClickable() {
        var opened: Long? = null
        rule.setContent {
            MaterialTheme { MarkdownViewer("[[Нет такой]]", wikiTitleIndex = index, onOpenWikiLink = { opened = it }) }
        }
        rule.onNodeWithText("Нет такой").performClick()
        assertEquals(null, opened)
    }

    @Test fun codeStaysPlain() {
        rule.setContent { MaterialTheme { MarkdownViewer("`[[B]]`", wikiTitleIndex = index) } }
        rule.onNodeWithText("[[B]]").assertIsDisplayed()
    }

    @Test fun suggestionPickReturnsTitle() {
        var picked: String? = null
        rule.setContent { MaterialTheme { WikiSuggestions(listOf("Alpha", "Beta"), onPick = { picked = it }) } }
        rule.onAllNodesWithTag("wiki_suggestion").assertCountEquals(2)
        rule.onNodeWithText("Beta").performClick()
        assertEquals("Beta", picked)
    }

    @Test fun backlinksBlockShowsCountAndOpens() {
        var opened: Long? = null
        rule.setContent {
            MaterialTheme { BacklinksSection(listOf(Backlink(1, "A", "фрагмент")), onOpen = { opened = it }) }
        }
        rule.onNodeWithText("(1)", substring = true).assertIsDisplayed()
        rule.onNodeWithText("фрагмент").performClick()
        assertEquals(1L, opened)
    }

    @Test fun emptyBacklinksHidden() {
        rule.setContent { MaterialTheme { BacklinksSection(emptyList(), onOpen = {}) } }
        rule.onAllNodesWithTag("backlinks").assertCountEquals(0)
    }
}
