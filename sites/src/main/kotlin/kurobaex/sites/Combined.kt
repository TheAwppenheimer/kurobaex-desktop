package kurobaex.sites

import java.io.Reader

/** Several boards shown as one catalog, KurobaEx's "composite catalog". It is no real site: its threads belong to their own boards. */
object Combined : ChanSite("Combined", "https://combined.invalid") {
    /** The boards of each combined catalog by its name. */
    var lists: Map<String, List<String>> = emptyMap()

    override val builtInBoards get() = lists.map { (name, boards) -> Board(name, boards.joinToString(" ", transform = ::boardLabel), workSafe = true, customSpoilers = -1, site = this.name) }
    override fun boardsUrl(page: Int): String? = null
    override fun catalogUrl(board: String, page: Int) = address
    override fun readCatalog(source: Reader, board: Board) = CatalogPage(emptyList())
    override fun threadUrl(board: String, thread: Long) = address
    override fun readThread(source: Reader, board: Board): List<Post> = emptyList()
}

/** Mixes catalogs evenly, so the most recent threads of every board stay near the top. */
fun mixCatalogs(catalogs: List<List<Post>>): List<Post> = catalogs
    .flatMap { list -> list.mapIndexed { index, post -> (index + 0.5) / list.size to post } }
    .sortedBy { it.first }.map { it.second }
