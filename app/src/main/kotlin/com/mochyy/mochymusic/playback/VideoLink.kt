package com.mochyy.mochymusic.playback

import java.net.URI

internal data class VideoLink(val id: String, val startMs: Long) {
    companion object {
        private val allowed = setOf("youtube.com","www.youtube.com","m.youtube.com","music.youtube.com","youtu.be","www.youtube-nocookie.com")
        private val ids = Regex("[A-Za-z0-9_-]{11}")
        private val time = Regex("""(?:(\d{1,3})h)?(?:(\d{1,3})m)?(?:(\d{1,6})s?)?""")
        private val urls = Regex("""(?i)(?:https?://|(?:www\.|m\.|music\.)?youtube\.com/|youtu\.be/)[^\s<>"]+""")

        fun parse(input: String): VideoLink? {
            for (token in urls.findAll(input.take(8192))) {
                val raw = token.value.trimEnd(')',']','.',',','!',';')
                val uri = runCatching { URI(if ("://" in raw) raw else "https://$raw") }.getOrNull() ?: continue
                val host = uri.host?.lowercase() ?: continue
                if (host !in allowed || uri.userInfo != null || uri.port !in listOf(-1,443,80)) continue
                val path = uri.path.trim('/').split('/')
                val query = (uri.rawQuery.orEmpty() + "&" + uri.rawFragment.orEmpty())
                    .split('&').associate { it.substringBefore('=') to it.substringAfter('=', "") }
                val id = when {
                    host == "youtu.be" -> path.first()
                    path.first() == "watch" -> query["v"]
                    path.first() in setOf("shorts","embed","live","v") -> path.getOrNull(1)
                    else -> null
                } ?: continue
                if (!ids.matches(id)) continue
                val parts = time.matchEntire(query["t"] ?: query["start"].orEmpty())?.groupValues
                fun part(i: Int) = parts?.get(i)?.toLongOrNull() ?: 0L
                return VideoLink(id, (part(1)*3600 + part(2)*60 + part(3))*1000L)
            }
            return null
        }
    }
}
