package macroforge

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.file.Files

class SavedListsTest {
    private val dir = Files.createTempDirectory("lists").toFile()

    private fun store(): MacroStore {
        MacroStore.useDir(dir)
        return MacroStore.of("list-things")
    }

    @After fun done() {
        MacroStore.useDir(null)
        dir.deleteRecursively()
    }

    @Test fun savesAndReplacesByTitle() {
        SavedLists.put(store(), "Food", listOf(SavedLists.Item("Apple", 3), SavedLists.Item("Pear", null, unsure = true)), now = 10)
        SavedLists.put(store(), "Tools", listOf(SavedLists.Item("Rope", 1)), now = 11)
        SavedLists.put(store(), "Food", listOf(SavedLists.Item("Apple", 4)), now = 12)
        val all = SavedLists.all(store())
        assertEquals(listOf("Food", "Tools"), all.map { it.title })
        assertEquals(12L, all[0].updated)
        assertEquals(listOf(SavedLists.Item("Apple", 4)), all[0].items)
    }

    @Test fun unknownIsNullNeverZero() {
        SavedLists.put(store(), "Food", listOf(SavedLists.Item("Red Apple", 0), SavedLists.Item("Pear", null)))
        assertEquals(0L, SavedLists.amount(store(), "red apple"))
        assertNull(SavedLists.amount(store(), "Pear"))
        assertNull(SavedLists.amount(store(), "Plum"))
        assertEquals("Pear: ?", SavedLists.line(SavedLists.all(store())[0].items[1]))
    }

    @Test fun keepsThatACappedAmountIsAtLeastThat() {
        SavedLists.put(store(), "Food", listOf(SavedLists.Item("Apple", 999, orMore = true)))
        val item = SavedLists.all(store())[0].items[0]
        assertTrue(item.orMore)
        assertEquals("Apple: 999+", SavedLists.line(item))
    }

    @Test fun searchMatchesEveryWordInNameOrTitle() {
        SavedLists.put(store(), "Food", listOf(SavedLists.Item("Red Apple", 2), SavedLists.Item("Green Pear", 1)))
        SavedLists.put(store(), "Tools", listOf(SavedLists.Item("Red Rope", 1)))
        val all = SavedLists.all(store())
        assertEquals(listOf("Red Apple", "Red Rope"), SavedLists.search(all, "RED").flatMap { l -> l.items.map { it.name } })
        assertEquals(listOf("Red Apple"), SavedLists.search(all, "food red").flatMap { l -> l.items.map { it.name } })
        assertTrue(SavedLists.search(all, "plum").isEmpty())
        assertEquals(all, SavedLists.search(all, " "))
    }
}
