package eu.kanade.tachiyomi.source.model

import android.net.Uri
import okhttp3.Headers
import java.io.Serializable

enum class UpdateStrategy {
    ALWAYS_UPDATE,
    ONLY_FETCH_ONCE,
}

sealed class Filter<T>(val name: String, var state: T) {
    abstract class Header(name: String) : Filter<Any>(name, 0)
}

data class FilterList(val list: List<Filter<*>>) : List<Filter<*>> by list {
    constructor(vararg fs: Filter<*>) : this(if (fs.isNotEmpty()) fs.asList() else emptyList())
}

interface SManga : Serializable {
    var url: String
    var title: String
    var thumbnail_url: String?
    var artist: String?
    var author: String?
    var status: Int
    var description: String?
    var genre: String?
    var update_strategy: UpdateStrategy
    var initialized: Boolean

    companion object {
        const val UNKNOWN = 0
        const val ONGOING = 1
        const val COMPLETED = 2
        const val LICENSED = 3
        const val PUBLISHING_FINISHED = 4
        const val CANCELLED = 5
        const val ON_HIATUS = 6

        fun create(): SManga = throw RuntimeException("Stub!")
    }
}

interface SChapter : Serializable {
    var url: String
    var name: String
    var chapter_number: Float
    var scanlator: String?
    var date_upload: Long

    companion object {
        fun create(): SChapter = throw RuntimeException("Stub!")
    }
}

class MangasPage(val mangas: List<SManga>, val hasNextPage: Boolean)

class SMangaUpdate(val manga: SManga, val chapters: List<SChapter>)

open class Page(
    val index: Int,
    val url: String = "",
    var imageUrl: String? = null,
    var uri: Uri? = null,
)

data class SubtitleTrack(
    val url: String,
    val lang: String,
)

data class Video(
    val url: String,
    val quality: String = "Default",
    val videoUrl: String? = url,
    val headers: Headers? = null,
    val subtitleTracks: List<SubtitleTrack> = emptyList(),
)
