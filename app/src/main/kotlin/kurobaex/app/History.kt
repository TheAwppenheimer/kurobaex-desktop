package kurobaex.app

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

private const val MAX_ENTRIES = 256 // the same limit as KurobaEx

/** Visited threads and catalogs, pinned ones first, then the latest. */
class History(private val dao: HistoryDao, private val scope: CoroutineScope, private val options: Options, saved: List<HistoryEntity>) {
    var entries by mutableStateOf(sorted(saved))
        private set

    // Keeps changes to the database in the order they were made.
    private val writing = Mutex()

    private fun write(action: suspend () -> Unit) {
        scope.launch { writing.withLock { action() } }
    }

    private fun sorted(list: List<HistoryEntity>) =
        list.sortedWith(compareByDescending<HistoryEntity> { it.pinned }.thenByDescending { it.position })

    fun find(board: String, thread: Long) = entries.firstOrNull { it.board == board && it.thread == thread }

    fun visited(board: String, thread: Long, title: String) {
        if (!options.drawerHistory.on) return
        val old = find(board, thread)
        val top = (entries.maxOfOrNull { it.position } ?: 0) + 1
        val entry = when {
            old == null -> HistoryEntity(board, thread, title, null, pinned = false, position = top)
            options.drawerMoveToTop.on -> old.copy(position = top)
            else -> return
        }
        replace(old, entry)
        val extra = entries.filterNot { it.pinned }.drop(MAX_ENTRIES - entries.count { it.pinned })
        if (extra.isNotEmpty()) delete(extra)
    }

    /** Fills in what is known only after a thread has loaded. */
    fun describe(board: String, thread: Long, title: String, thumbnail: String?) {
        val old = find(board, thread) ?: return
        val entry = old.copy(title = title, thumbnail = thumbnail ?: old.thumbnail)
        if (entry != old) replace(old, entry)
    }

    private fun replace(old: HistoryEntity?, entry: HistoryEntity) {
        entries = sorted(entries.filterNot { it === old } + entry)
        write { dao.put(listOf(entry)) }
    }

    /** Pins everything given, or unpins it when all of it is pinned already. */
    fun togglePin(chosen: Collection<HistoryEntity>) {
        val pin = chosen.any { !it.pinned }
        val changed = chosen.map { it.copy(pinned = pin) }
        entries = sorted(entries.filterNot { it in chosen } + changed)
        write { dao.put(changed) }
    }

    fun delete(chosen: Collection<HistoryEntity>) {
        entries = entries.filterNot { it in chosen }
        write { chosen.forEach { dao.remove(it.board, it.thread) } }
    }

    fun clear() {
        entries = emptyList()
        write { dao.clear() }
    }
}
