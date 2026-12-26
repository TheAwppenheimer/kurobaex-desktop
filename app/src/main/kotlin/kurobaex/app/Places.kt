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
        val old = find(tab.board.code, tab.number)
        if (old != null && old.lastSeen == tab.lastSeen && old.topPost == tab.topPost) return
        val place = PlaceEntity(tab.board.code, tab.number, tab.lastSeen, tab.topPost, System.currentTimeMillis())
        places[key(place.board, place.thread)] = place
        scope.launch { dao.put(place) }
    }
}
