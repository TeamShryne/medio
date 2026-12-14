package com.teamshryne.medio.core.model

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/** Category ints mirror the Go library (types.go). */
object Cat {
    const val UNKNOWN = 0
    const val SONG = 1
    const val VIDEO = 2
    const val ALBUM = 3
    const val ARTIST = 4
    const val PLAYLIST = 5
    const val EPISODE = 6
    const val PODCAST = 7
    const val PROFILE = 8
    const val CHAPTER = 9
}

@Serializable
data class Thumb(val URL: String = "", val Width: Int = 0, val Height: Int = 0)

@Serializable
data class Ref(val Name: String = "", val ID: String = "", val PageType: String = "", val Params: String = "")

@Serializable
data class Run(
    val Text: String = "",
    val BrowseID: String = "",
    val BrowseParams: String = "",
    val PageType: String = "",
    val VideoID: String = "",
    val PlaylistID: String = "",
    val Params: String = "",
)

@Serializable
data class MenuItem(
    val Label: String = "",
    val IconType: String = "",
    val Kind: String = "",
    val ToggleState: String = "",
    val VideoID: String = "",
    val PlaylistID: String = "",
    val BrowseID: String = "",
    val PageType: String = "",
)

@Serializable
data class Item(
    val Category: Int = Cat.UNKNOWN,
    val Title: String = "",
    val TitleRuns: List<Run> = emptyList(),
    val SubtitleRuns: List<Run> = emptyList(),
    val Subtitle: String = "",
    val Columns: List<List<Run>> = emptyList(),
    val Artists: List<Ref> = emptyList(),
    val Album: Ref? = null,
    val Channel: Ref? = null,
    val VideoID: String = "",
    val BrowseID: String = "",
    val BrowseParams: String = "",
    val PlaylistID: String = "",
    val WatchParams: String = "",
    val WatchIndex: Long = 0,
    val PageType: String = "",
    val MusicVideoType: String = "",
    val SetVideoID: String = "",
    val Year: String = "",
    val Info: String = "",
    val Duration: String = "",
    val TrackNumber: String = "",
    val Rank: String = "",
    val RankIcon: String = "",
    val RankLabel: String = "",
    val Thumbnails: List<Thumb> = emptyList(),
    val Explicit: Boolean = false,
    val Badges: List<String> = emptyList(),
    val Menu: List<MenuItem> = emptyList(),
    val TopResult: Boolean = false,
) {
    val isPlayable: Boolean get() = VideoID.isNotBlank()
    val isEpisode: Boolean get() = Category == Cat.EPISODE || BrowseID.startsWith("MPED")
    fun subtitleText(): String {
        val bits = mutableListOf<String>()
        if (Artists.isNotEmpty()) bits += Artists.joinToString(", ") { it.Name }
        Album?.Name?.takeIf { it.isNotBlank() }?.let { bits += it }
        if (Year.isNotBlank()) bits += Year
        if (Info.isNotBlank()) bits += Info
        if (bits.isEmpty() && Subtitle.isNotBlank()) return Subtitle
        return bits.joinToString(" • ")
    }
    /** Every artwork quality the server sent, widest last-as-sent order preserved. */
    fun bestThumb(): Thumb? = Thumbnails.maxByOrNull { it.Width }
    /** Smallest thumb at least [minWidth] wide, else widest. */
    fun thumbFor(minWidth: Int): Thumb? =
        Thumbnails.filter { it.Width >= minWidth }.minByOrNull { it.Width } ?: bestThumb()
}

@Serializable
data class ViewAll(val Title: String = "", val BrowseID: String = "", val Params: String = "", val PageType: String = "")

@Serializable
data class Section(
    val Title: String = "",
    val Subtitle: String = "",
    val Renderer: String = "",
    val Items: List<Item> = emptyList(),
    val Continuation: String = "",
    val ContinuationItct: String = "",
    val ViewAll: ViewAll? = null,
    val Description: String = "",
)

@Serializable
data class Chip(
    val Label: String = "",
    val Selected: Boolean = false,
    val Query: String = "",
    val Params: String = "",
    val BrowseID: String = "",
    val BrowseParams: String = "",
    val PageType: String = "",
)

@Serializable
data class PageHeader(
    val Title: String = "",
    val Subtitle: String = "",
    val Description: String = "",
    val Artists: List<Ref> = emptyList(),
    val ChannelID: String = "",
    val Year: String = "",
    val Stats: String = "",
    val TrackStatsCount: String = "",
    val TrackStatsDuration: String = "",
    val Thumbnails: List<Thumb> = emptyList(),
    val Explicit: Boolean = false,
    val Badges: List<String> = emptyList(),
    val PlayVideoID: String = "",
    val PlayPlaylistID: String = "",
    val ShufflePlaylistID: String = "",
    val ShuffleParams: String = "",
    val RadioPlaylistID: String = "",
    val RadioVideoID: String = "",
    val SubscriberCount: String = "",
    val MonthlyAudience: String = "",
    val Editable: Boolean = false,
    val Saved: Boolean = false,
    val DurationText: String = "",
    val ProgressPct: Double = 0.0,
    val ProgressToken: String = "",
) {
    fun bestThumb(): Thumb? = Thumbnails.maxByOrNull { it.Width }
    fun thumbFor(minWidth: Int): Thumb? =
        Thumbnails.filter { it.Width >= minWidth }.minByOrNull { it.Width } ?: bestThumb()
}

@Serializable
data class Page(
    val Header: PageHeader? = null,
    val Chips: List<Chip> = emptyList(),
    val Sections: List<Section> = emptyList(),
    val Continuation: String = "",
    val ContinuationItct: String = "",
    val LoggedIn: Boolean = false,
    val Items: List<Item> = emptyList(),
)

@Serializable
data class SearchPage(
    val Header: PageHeader? = null,
    val Chips: List<Chip> = emptyList(),
    val Filters: List<Chip> = emptyList(),
    val TopResult: Item? = null,
    val Sections: List<Section> = emptyList(),
    val Continuation: String = "",
    val ContinuationItct: String = "",
    val LoggedIn: Boolean = false,
    val Items: List<Item> = emptyList(),
)

@Serializable
data class ChartOption(
    val Label: String = "",
    val Code: String = "",
    val Selected: Boolean = false,
    val BrowseID: String = "",
    val Params: String = "",
    val FormEntityKey: String = "",
)

@Serializable
data class ChartsPage(
    val Page: Page = Page(),
    val Countries: List<ChartOption> = emptyList(),
    val SelectedCountry: String = "",
)

@Serializable
data class ArtistPage(
    val Page: Page = Page(),
    val Header: PageHeader? = null,
    val TopSongs: List<Item> = emptyList(),
    val TopSongsViewAll: ViewAll? = null,
    val Sections: List<Section> = emptyList(),
    val Continuation: String = "",
    val Description: String = "",
)

@Serializable
data class DiscographyView(
    val Page: Page? = null,
    val Header: PageHeader? = null,
    val Tracks: List<Item> = emptyList(),
    val Sections: List<Section> = emptyList(),
    val Related: List<Section> = emptyList(),
    val Continuation: String = "",
)

@Serializable
data class Chapter(val TimeText: String = "", val Seconds: Long = 0, val Title: String = "")

@Serializable
data class EpisodePage(
    val Page: Page? = null,
    val Header: PageHeader? = null,
    val VideoID: String = "",
    val BrowseID: String = "",
    val ShowBrowseID: String = "",
    val ShowName: String = "",
    val ShowPlaylistID: String = "",
    val Description: String = "",
    val Chapters: List<Chapter> = emptyList(),
    val DurationText: String = "",
    val ProgressPct: Double = 0.0,
    val Subtitle: String = "",
)

@Serializable
data class QueueItem(
    val VideoID: String = "",
    val PlaylistSetVideoID: String = "",
    val Title: String = "",
    val Artists: List<Ref> = emptyList(),
    val Album: String = "",
    val AlbumID: String = "",
    val Duration: String = "",
    val Selected: Boolean = false,
    val Index: Long = 0,
    val HasIndex: Boolean = false,
    val Thumbnails: List<Thumb> = emptyList(),
    val Explicit: Boolean = false,
    val WatchPlaylistID: String = "",
    val WatchParams: String = "",
) {
    fun toItem(playlistId: String = ""): Item = Item(
        Category = Cat.SONG, Title = Title, VideoID = VideoID,
        PlaylistID = WatchPlaylistID.ifBlank { playlistId },
        Artists = Artists, Duration = Duration, Thumbnails = Thumbnails,
        Explicit = Explicit, SetVideoID = PlaylistSetVideoID,
        Album = Album.takeIf { it.isNotBlank() }?.let { Ref(Name = it, ID = AlbumID) },
        WatchParams = WatchParams,
    )
}

@Serializable
data class WatchPage(
    val VideoID: String = "",
    val PlaylistID: String = "",
    val PlaylistSetVideoID: String = "",
    val Title: String = "",
    val Artists: List<Ref> = emptyList(),
    val Album: String = "",
    val Duration: String = "",
    val Thumbnails: List<Thumb> = emptyList(),
    val Queue: List<QueueItem> = emptyList(),
    val Current: QueueItem? = null,
    val QueueContinuation: String = "",
    val IsInfinite: Boolean = false,
    val LyricsBrowseID: String = "",
    val RelatedBrowseID: String = "",
    val CommentsContinuation: String = "",
    val TunerSettingValue: String = "",
    val LoggedIn: Boolean = false,
) {
    fun currentItem(): Item = Current?.toItem(PlaylistID) ?: Item(
        Category = Cat.SONG, Title = Title, VideoID = VideoID, PlaylistID = PlaylistID,
        Artists = Artists, Duration = Duration, Thumbnails = Thumbnails,
        Album = Album.takeIf { it.isNotBlank() }?.let { Ref(Name = it) },
        SetVideoID = PlaylistSetVideoID,
    )
}

@Serializable
data class Lyrics(val Text: String = "", val Lines: List<String> = emptyList(), val Title: String = "", val SourceBrowseID: String = "")

@Serializable
data class CommentAuthor(val ChannelID: String = "", val Name: String = "", val Avatar: String = "", val IsVerified: Boolean = false, val IsCreator: Boolean = false, val IsArtist: Boolean = false)

@Serializable
data class Comment(
    val CommentID: String = "",
    val Content: String = "",
    val PublishedTime: String = "",
    val Author: CommentAuthor = CommentAuthor(),
    val LikeCount: String = "",
    val ReplyCount: String = "",
    val ReplyLevel: Int = 0,
    val RepliesContinuation: String = "",
    val EntityKey: String = "",
)

@Serializable
data class CommentSortFilter(val Title: String = "", val Selected: Boolean = false, val ContinuationToken: String = "", val Subtitle: String = "")

@Serializable
data class CommentsPage(
    val Count: String = "",
    val Comments: List<Comment> = emptyList(),
    val Continuation: String = "",
    val SortFilters: List<CommentSortFilter> = emptyList(),
    val LoggedIn: Boolean = false,
)

@Serializable
data class LibraryPage(val Page: Page? = null, val Items: List<Item> = emptyList(), val Continuation: String = "")

@Serializable
data class AccountInfo(
    val Name: String = "",
    val ChannelHandle: String = "",
    val ChannelID: String = "",
    val AvatarURL: String = "",
    val Avatars: List<Thumb> = emptyList(),
    val Email: String = "",
    val Membership: String = "",
)

@Serializable
data class MutationResult(val FeedbackTokens: List<String>? = null)

@Serializable
data class CreatePlaylistResult(val playlistId: String = "", val result: MutationResult? = null)

@Serializable
data class Suggestion(val Text: String = "")

/** Domain track used by the player/queue/Downloads (normalized from Item/QueueItem). */
data class Track(
    val videoId: String,
    val title: String,
    val artists: List<Ref> = emptyList(),
    val album: String = "",
    val albumId: String = "",
    val durationText: String = "",
    val thumbnails: List<Thumb> = emptyList(),
    val playlistId: String = "",
    val setVideoId: String = "",
    val category: Int = Cat.SONG,
    val browseId: String = "",
) {
    fun artistNames(): String = artists.joinToString(", ") { it.Name }.ifBlank { album }
    fun toItem(): Item = Item(
        Category = category, Title = title, VideoID = videoId, BrowseID = browseId,
        Artists = artists, Duration = durationText, Thumbnails = thumbnails,
        PlaylistID = playlistId, SetVideoID = setVideoId,
        Album = album.takeIf { it.isNotBlank() }?.let { Ref(Name = it, ID = albumId) },
    )
    companion object {
        fun fromItem(it: Item, playlistIdOverride: String = ""): Track = Track(
            videoId = it.VideoID, title = it.Title, artists = it.Artists,
            album = it.Album?.Name ?: "", albumId = it.Album?.ID ?: "",
            durationText = it.Duration, thumbnails = it.Thumbnails,
            playlistId = playlistIdOverride.ifBlank { it.PlaylistID },
            setVideoId = it.SetVideoID, category = it.Category, browseId = it.BrowseID,
        )
        fun fromQueue(q: QueueItem, playlistId: String = ""): Track = Track(
            videoId = q.VideoID, title = q.Title, artists = q.Artists,
            album = q.Album, albumId = q.AlbumID, durationText = q.Duration,
            thumbnails = q.Thumbnails, playlistId = playlistId.ifBlank { q.WatchPlaylistID },
            setVideoId = q.PlaylistSetVideoID,
        )
    }
}
