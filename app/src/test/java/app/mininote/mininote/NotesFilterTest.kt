package app.mininote.mininote

import app.mininote.mininote.data.local.db.entity.CategoryEntity
import app.mininote.mininote.data.local.db.entity.NoteEntity
import app.mininote.mininote.ui.notes.NotesFilter
import app.mininote.mininote.ui.notes.decodeNotesFilter
import app.mininote.mininote.ui.notes.encode
import app.mininote.mininote.ui.notes.matchesNotesFilter
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class NotesFilterEncodeTest {

    @Test fun emptyIsAll() = assertEquals("all", NotesFilter().encode())

    @Test fun fixedOrderRegardlessOfConstruction() =
        assertEquals(
            "status:draft+category:5+starred",
            NotesFilter(status = "draft", categoryLocalId = 5, starred = true).encode(),
        )

    @Test fun missingDimensionsOmitted() =
        assertEquals("category:5+starred", NotesFilter(categoryLocalId = 5, starred = true).encode())

    @Test fun singleDimension() {
        assertEquals("status:public", NotesFilter(status = "public").encode())
        assertEquals("category:7", NotesFilter(categoryLocalId = 7).encode())
        assertEquals("starred", NotesFilter(starred = true).encode())
    }

    @Test fun roundTrip() {
        val filter = NotesFilter(status = "archive", categoryLocalId = 42, starred = true)
        assertEquals(filter, decodeNotesFilter(filter.encode()))
    }

    @Test fun decodeNullAndAll() {
        assertEquals(NotesFilter(), decodeNotesFilter(null))
        assertEquals(NotesFilter(), decodeNotesFilter("all"))
        assertEquals(NotesFilter(), decodeNotesFilter(""))
    }

    // Значения единого фильтра до спеки v2.1, уже лежащие в DataStore у пользователей,
    // обязаны декодироваться в то же измерение новой модели.
    @Test fun legacySingleFilterValues() {
        assertEquals(NotesFilter(starred = true), decodeNotesFilter("starred"))
        assertEquals(NotesFilter(categoryLocalId = 5), decodeNotesFilter("category:5"))
        assertEquals(NotesFilter(status = "draft"), decodeNotesFilter("status:draft"))
    }

    @Test fun unknownPartsIgnored() =
        assertEquals(NotesFilter(starred = true), decodeNotesFilter("unknown+starred+x:1"))
}

class NotesFilterMatchTest {

    private fun note(
        status: String = "public",
        categoryLocalId: Long? = null,
        isStarred: Boolean = false,
    ) = NoteEntity(
        localId = 1, title = "t", note = "n", status = status,
        categoryLocalId = categoryLocalId, isStarred = isStarred,
        createdAt = "2026-01-01T00:00:00Z", updatedAt = "2026-01-01T00:00:00Z",
    )

    // parent(1) → child(2) → grandchild(3); sibling(4)
    private val categories = listOf(
        CategoryEntity(localId = 1, name = "parent"),
        CategoryEntity(localId = 2, name = "child", parentLocalId = 1),
        CategoryEntity(localId = 3, name = "grandchild", parentLocalId = 2),
        CategoryEntity(localId = 4, name = "sibling"),
    )

    @Test fun emptyFilterMatchesEverything() {
        assertTrue(matchesNotesFilter(note(), NotesFilter(), categories))
        assertTrue(matchesNotesFilter(note(status = "draft", isStarred = true), NotesFilter(), categories))
    }

    @Test fun andCombination() {
        val filter = NotesFilter(status = "public", starred = true)
        assertTrue(matchesNotesFilter(note(status = "public", isStarred = true), filter, categories))
        // Подходит по статусу, но не по избранному — AND не проходит.
        assertFalse(matchesNotesFilter(note(status = "public", isStarred = false), filter, categories))
        // Подходит по избранному, но не по статусу.
        assertFalse(matchesNotesFilter(note(status = "draft", isStarred = true), filter, categories))
    }

    @Test fun categoryIncludesDescendants() {
        val filter = NotesFilter(categoryLocalId = 1)
        assertTrue(matchesNotesFilter(note(categoryLocalId = 1), filter, categories))
        assertTrue(matchesNotesFilter(note(categoryLocalId = 2), filter, categories))
        assertTrue(matchesNotesFilter(note(categoryLocalId = 3), filter, categories))
        assertFalse(matchesNotesFilter(note(categoryLocalId = 4), filter, categories))
        assertFalse(matchesNotesFilter(note(categoryLocalId = null), filter, categories))
    }

    @Test fun categoryAndStatusSimultaneously() {
        val filter = NotesFilter(status = "archive", categoryLocalId = 1)
        assertTrue(matchesNotesFilter(note(status = "archive", categoryLocalId = 2), filter, categories))
        assertFalse(matchesNotesFilter(note(status = "archive", categoryLocalId = 4), filter, categories))
        assertFalse(matchesNotesFilter(note(status = "public", categoryLocalId = 2), filter, categories))
    }
}
