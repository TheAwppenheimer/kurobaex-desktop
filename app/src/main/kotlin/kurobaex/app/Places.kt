package kurobaex.app

import androidx.compose.runtime.mutableStateMapOf
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

/** How far each thread was read, for unread marks and for coming back to the same place. */
class Places(private val dao: PlaceDao, private val scope: CoroutineScope, saved: List<PlaceEntity>) {
    private val places = mutableStateMapOf<String, PlaceEntity>().apply {
        saved.forEach { put(key(it.board, it.thread), it) }
    }

    private fun key(board: String, thread: Long) = "$board/$thread"

    fun find(board: String, thread: Long): PlaceEntity? = places[key(board, thread)]

    fun store(tab: ThreadTab) {
        if (tab.lastSeen == 0L) return
        put(tab.board.code, tab.number, tab.lastSeen, tab.topPost)
    }

    fun markRead(board: String, thread: Long, post: Long) = put(board, thread, post, find(board, thread)?.topPost ?: 0L)

    private fun put(board: String, thread: Long, seen: Long, top: Long) {
        val old = find(board, thread)
        val lastSeen = maxOf(seen, old?.lastSeen ?: 0L)
        if (old != null && old.lastSeen == lastSeen && old.topPost == top) return
        val place = PlaceEntity(board, thread, lastSeen, top, System.currentTimeMillis())
        places[key(board, thread)] = place
        scope.launch { dao.put(place) }
    }
}
