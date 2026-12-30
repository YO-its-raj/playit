package com.mochyy.mochymusic.ui.screens.search

import com.mochyy.mochymusic.module.catalog.CatalogItem
import com.mochyy.mochymusic.module.catalog.SongItem

private val qualifier = Regex("""(?i)(?:\s*[\[(]|\s+[-–—|]\s+)[^\])]*?\b(?:remix|mix|live|instrumental|slowed|reverb|sped up|acoustic|official audio|official video|radio edit|remaster(?:ed)?)\b[^\])]*[\])]?$""")
private val punctuation = Regex("""[^\p{L}\p{N}]+""")

internal fun versionGroups(results: List<CatalogItem>): Map<String, List<SongItem>> {
    val groups = results.filterIsInstance<SongItem>().filter { it.artists.isNotEmpty() }.groupBy {
        val title = it.title.lowercase().replace(qualifier, "").replace(punctuation, " ").trim()
        it.artists.first().name.lowercase() to title
    }
    return buildMap {
        for ((key, songs) in groups) {
            if (key.second.isEmpty() || songs.size < 2 || songs.none { qualifier.containsMatchIn(it.title) }) continue
            val sorted = songs.distinctBy { it.id }.sortedBy { qualifier.containsMatchIn(it.title) }
            if (sorted.size > 1) sorted.forEach { put(it.id, sorted) }
        }
    }
}
