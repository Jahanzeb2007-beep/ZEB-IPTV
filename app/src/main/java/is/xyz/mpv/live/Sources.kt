package `is`.xyz.mpv.live

import `is`.xyz.mpv.BuildConfig

object Sources {
    const val FAV_ID = "fav"
    const val RECENT_ID = "recent"
    const val DEFAULT_TAB = "pk"

    // Optional: raw-URL folder of YOUR OWN curated playlists made by tools/curate.py
    // (the "curate-playlists" GitHub Action). Example:
    // "https://raw.githubusercontent.com/YOUR_NAME/YOUR_REPO/main/playlists"
    // When filled, it is tried FIRST for Pakistan / India / USA.
    // Left empty = filled automatically from the GitHub repo this APK was built in (see BuildConfig.REPO).
    val CURATED_BASE: String = if (BuildConfig.REPO.isBlank()) "" else
        "https://raw.githubusercontent.com/${BuildConfig.REPO}/main/playlists"

    // Daily merged guides made by .github/workflows/epg.yml (branch "epg-data"). Example:
    // "https://raw.githubusercontent.com/YOUR_NAME/YOUR_REPO/epg-data"
    // When filled, epg_pk.xml.gz / epg_in.xml.gz are tried FIRST for the guide.
    val EPG_BASE: String = if (BuildConfig.REPO.isBlank()) "" else
        "https://raw.githubusercontent.com/${BuildConfig.REPO}/epg-data"

    private const val IPTV = "https://iptv-org.github.io/iptv"
    private const val FREETV = "https://raw.githubusercontent.com/Free-TV/IPTV/master/playlist.m3u8"
    private const val CUR_MAIN =
        "https://raw.githubusercontent.com/Rayyan98/my-curated-iptv/refs/heads/main/real_data/main_working.m3u"
    private const val CUR_EXT =
        "https://raw.githubusercontent.com/Rayyan98/my-curated-iptv/refs/heads/main/real_data/extended_working.m3u"

    /** xtream != null: the list comes from an Xtream Codes login (vod = movies instead of live TV). */
    data class Tab(
        val id: String,
        val title: String,
        val urls: List<String>,
        val xtream: XtreamAccount? = null,
        val vod: Boolean = false,
        val series: Boolean = false
    )

    private fun own(id: String): List<String> =
        if (CURATED_BASE.isBlank()) emptyList() else listOf("$CURATED_BASE/$id.m3u")

    // Every tab has fallbacks: if the first URL fails the next one is tried,
    // and if all fail the last saved offline copy is used.
    fun builtIn(): List<Tab> = listOf(
        Tab(FAV_ID, "\u2605 Favourites", emptyList()),
        Tab(RECENT_ID, "Recent", emptyList()),
        Tab("pk", "Pakistan", own("pk") + listOf("$IPTV/countries/pk.m3u", CUR_MAIN)),
        Tab("in", "India", own("in") + listOf("$IPTV/countries/in.m3u", CUR_EXT)),
        Tab("us", "USA", own("us") + listOf("$IPTV/countries/us.m3u", FREETV)),
        Tab("world", "World", listOf("$IPTV/index.m3u", FREETV)),
        Tab("kids", "Kids & Cartoons", own("kids") + listOf(
            "$IPTV/categories/kids.m3u", "$IPTV/categories/animation.m3u", "$IPTV/categories/family.m3u")),
        Tab("movies", "Movie Channels", own("movies") + listOf(
            "$IPTV/categories/movies.m3u", "$IPTV/categories/classic.m3u")),
        Tab("freetv", "Free TV", listOf(FREETV)),
        Tab("curated", "PK + IN checked", listOf(CUR_MAIN, CUR_EXT))
    )
}
