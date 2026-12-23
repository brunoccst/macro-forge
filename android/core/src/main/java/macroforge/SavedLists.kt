package macroforge

import com.fasterxml.jackson.databind.ObjectMapper

/**
 * Named lists a macro reads off the game and keeps on the phone (an inventory, a collection):
 * each list has a title, when it was read and its entries. They live in the macro's [MacroStore]
 * (so deleting a custom macro deletes them), one value per list. The app shows them, searchable,
 * on the macro's page; the connector's `read_list` tool reads them.
 */
object SavedLists {
    private const val PREFIX = "list:"
    private val mapper = ObjectMapper()

    /**
     * One entry. [amount] null: the entry is there but its number is not known. [unsure]: two reads
     * disagreed. [orMore]: the screen stops counting there ("999+"), so [amount] is the least it is.
     */
    data class Item(val name: String, val amount: Long?, val unsure: Boolean = false, val orMore: Boolean = false)

    data class SavedList(val title: String, val updated: Long, val items: List<Item>)

    /** Save [items] as the list [title] of [store], replacing the one of that title. */
    fun put(store: MacroStore, title: String, items: List<Item>, now: Long = System.currentTimeMillis()) {
        val rows = items.map { listOf(it.name, it.amount, it.unsure, it.orMore) }
        store.put(PREFIX + title, mapper.writeValueAsString(mapOf("updated" to now, "items" to rows)))
    }

    /** Every list saved in [store], in the order they were first saved. A broken one is left out. */
    fun all(store: MacroStore): List<SavedList> = store.keys().filter { it.startsWith(PREFIX) }.mapNotNull { key ->
        runCatching {
            val node = mapper.readTree(store.get(key))
            val items = node.get("items").map { row ->
                Item(row.get(0).asText(), row.get(1)?.takeIf { it.isNumber }?.asLong(), row.get(2)?.asBoolean() ?: false, row.get(3)?.asBoolean() ?: false)
            }
            SavedList(key.removePrefix(PREFIX), node.get("updated").asLong(), items)
        }.getOrNull()
    }

    /**
     * [lists] cut down to the entries that match [query]: every word of it in the entry's name or the
     * list's title, case ignored. A blank query keeps everything. Lists left empty are dropped.
     */
    fun search(lists: List<SavedList>, query: String): List<SavedList> {
        val words = Ocr.norm(query).split(' ').filter { it.isNotEmpty() }
        if (words.isEmpty()) return lists
        return lists.mapNotNull { list ->
            val hits = list.items.filter { item -> Ocr.norm("${item.name} ${list.title}").let { text -> words.all { it in text } } }
            if (hits.isEmpty()) null else list.copy(items = hits)
        }
    }

    /**
     * The amount of the entry named [name] (case and punctuation ignored), or null when it is not
     * known: never read, or read without a number. Null is never zero. For an [Item.orMore] entry
     * it is the least the amount can be.
     */
    fun amount(store: MacroStore, name: String): Long? {
        val wanted = Ocr.norm(name)
        return all(store).firstNotNullOfOrNull { list -> list.items.firstOrNull { Ocr.norm(it.name) == wanted }?.amount }
    }

    /** One entry as a line: its name, its amount ("?" when unknown, "+" when or more) and a mark when unsure. */
    fun line(item: Item): String = "${item.name}: ${item.amount ?: "?"}" + (if (item.orMore) "+" else "") + if (item.unsure) " (unsure)" else ""
}
