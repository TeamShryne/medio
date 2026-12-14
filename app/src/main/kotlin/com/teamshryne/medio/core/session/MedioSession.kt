package com.teamshryne.medio.core.session

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import ytmusic.Session as GoSession
import ytmusic.Ytmusic
import com.teamshryne.medio.core.model.*
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Bridge to the Go core (medio.aar, package ytmusic.Session).
 * Every call runs on IO (gomobile calls block), parses lossless JSON
 * into typed models, and is safe for concurrent use (Go side is).
 *
 * Auth lifecycle: anonymous by default. [setCookieHeader]/[setCookiesText]
 * install browser credentials; the sync layer (SyncRepository) owns
 * deciding what local data merges into the remote library.
 */
@Singleton
class MedioSession @Inject constructor() {

    private val json = Json {
        ignoreUnknownKeys = true
        isLenient = true
        coerceInputValues = true
    }

    @Volatile
    private var go: GoSession = Ytmusic.newSession()

    // --- identity / auth ---------------------------------------------------

    suspend fun bootstrap() = io { go.bootstrap() }

    fun restoreVisitor(v: String) {
        if (v.isNotBlank()) go.setVisitorData(v)
    }
    fun loggedIn(): Boolean = go.loggedIn()
    fun visitorData(): String = go.visitorData()
    fun clientVersion(): String = go.clientVersion()

    suspend fun setCookieHeader(cookie: String) = io {
        go.setCookieHeader(cookie)
    }

    suspend fun setCookiesText(text: String) = io {
        go.setCookiesText(text)
    }

    fun logout() {
        go.logout()
        go = Ytmusic.newSession()
    }

    /** Recreate the Go session (e.g. after locale change). */
    fun resetWithLocale(hl: String, gl: String) {
        val wasLoggedIn = go.loggedIn()
        val cookie = if (wasLoggedIn) cookieBackup else null
        go = Ytmusic.newSessionWithLocale(hl, gl)
        if (cookie != null) applyCookie(cookie)
    }

    /** Apply a stored credential in whichever format it was saved
     *  (raw Cookie header vs Netscape cookies.txt contents). Storing
     *  cookies.txt text and replaying it as a header silently fails
     *  auth (no SAPISID name parses), which looks like an empty library. */
    fun applyCookie(stored: String) {
        val text = stored.trim()
        if (text.contains('\t') || text.contains('\n')) {
            runCatching { go.setCookiesText(text) }
                .recoverCatching { go.setCookieHeader(text) }
        } else {
            go.setCookieHeader(text)
        }
        cookieBackup = stored
    }

    @Volatile
    private var cookieBackup: String? = null

    fun backupCookie(cookie: String) { cookieBackup = cookie }
    fun clearCookieBackup() { cookieBackup = null }

    // --- catalog ------------------------------------------------------------

    suspend fun home(params: String = ""): Page = io {
        json.decodeFromString<Page>(go.home(params))
    }
    suspend fun explore(): Page = io { json.decodeFromString<Page>(go.explore()) }
    suspend fun newReleases(): Page = io { json.decodeFromString<Page>(go.newReleases()) }
    suspend fun charts(countryCode: String = ""): ChartsPage = io {
        json.decodeFromString<ChartsPage>(go.charts(countryCode))
    }
    suspend fun moods(): Page = io { json.decodeFromString<Page>(go.moods()) }
    suspend fun moodCategory(params: String): Page = io {
        json.decodeFromString<Page>(go.moodCategory(params))
    }
    suspend fun podcasts(): Page = io { json.decodeFromString<Page>(go.podcasts()) }
    suspend fun podcastShow(id: String): Page = io {
        json.decodeFromString<Page>(go.podcastShow(id))
    }
    suspend fun episode(id: String): EpisodePage = io {
        json.decodeFromString<EpisodePage>(go.episode(id))
    }
    suspend fun browse(browseId: String, params: String = ""): Page = io {
        json.decodeFromString<Page>(go.browse(browseId, params))
    }
    suspend fun browseNext(token: String): Page = io {
        json.decodeFromString<Page>(go.browseNext(token))
    }

    // --- search -------------------------------------------------------------

    suspend fun search(query: String, filter: String = ""): SearchPage = io {
        json.decodeFromString<SearchPage>(go.search(query, filter))
    }
    suspend fun searchNext(token: String, itct: String): SearchPage = io {
        json.decodeFromString<SearchPage>(go.searchNext(token, itct))
    }
    suspend fun suggestions(input: String): List<String> = io {
        if (input.isBlank()) return@io emptyList()
        json.decodeFromString<List<String>>(go.suggestions(input))
    }

    // --- detail -------------------------------------------------------------

    suspend fun artist(id: String): ArtistPage = io {
        json.decodeFromString<ArtistPage>(go.artist(id))
    }
    suspend fun artistSection(browseId: String, params: String = ""): Page = io {
        json.decodeFromString<Page>(go.artistSection(browseId, params))
    }
    suspend fun album(id: String): DiscographyView = io {
        json.decodeFromString<DiscographyView>(go.album(id))
    }
    suspend fun playlist(id: String): DiscographyView = io {
        json.decodeFromString<DiscographyView>(go.playlist(id))
    }
    suspend fun channel(id: String, params: String = ""): Page = io {
        json.decodeFromString<Page>(go.channel(id, params))
    }

    // --- watch (metadata; streams resolve via NewPipe in playback) ----------

    suspend fun watch(videoId: String, playlistId: String = ""): WatchPage = io {
        json.decodeFromString<WatchPage>(go.watch(videoId, playlistId))
    }
    suspend fun watchNext(token: String): WatchPage = io {
        json.decodeFromString<WatchPage>(go.watchNext(token))
    }
    suspend fun lyrics(browseId: String): Lyrics = io {
        json.decodeFromString<Lyrics>(go.lyrics(browseId))
    }
    suspend fun comments(token: String): CommentsPage = io {
        json.decodeFromString<CommentsPage>(go.comments(token))
    }

    // --- library / account ---------------------------------------------------

    suspend fun library(section: String): LibraryPage = io {
        json.decodeFromString<LibraryPage>(go.library(section))
    }
    suspend fun account(): AccountInfo = io {
        json.decodeFromString<AccountInfo>(go.account())
    }

    // --- mutations (login required; Go side throws auth error otherwise) ----

    suspend fun rateSong(videoId: String, status: String): MutationResult = io {
        json.decodeFromString<MutationResult>(go.rateSong(videoId, status))
    }
    suspend fun ratePlaylist(playlistId: String, status: String): MutationResult = io {
        json.decodeFromString<MutationResult>(go.ratePlaylist(playlistId, status))
    }
    suspend fun subscribe(channelIds: List<String>): MutationResult = io {
        json.decodeFromString<MutationResult>(go.subscribe(channelIds.joinToString("\n")))
    }
    suspend fun unsubscribe(channelIds: List<String>): MutationResult = io {
        json.decodeFromString<MutationResult>(go.unsubscribe(channelIds.joinToString("\n")))
    }
    suspend fun createPlaylist(title: String, description: String, privacy: String): CreatePlaylistResult = io {
        json.decodeFromString<CreatePlaylistResult>(go.createPlaylist(title, description, privacy))
    }
    suspend fun editPlaylist(playlistId: String, title: String, description: String): MutationResult = io {
        json.decodeFromString<MutationResult>(go.editPlaylist(playlistId, title, description))
    }
    suspend fun deletePlaylist(playlistId: String): MutationResult = io {
        json.decodeFromString<MutationResult>(go.deletePlaylist(playlistId))
    }
    suspend fun addToPlaylist(playlistId: String, videoIds: List<String>): MutationResult = io {
        json.decodeFromString<MutationResult>(go.addToPlaylist(playlistId, videoIds.joinToString("\n")))
    }
    suspend fun removeFromPlaylist(playlistId: String, setVideoId: String, videoId: String): MutationResult = io {
        json.decodeFromString<MutationResult>(go.removeFromPlaylist(playlistId, setVideoId, videoId))
    }

    // --- static helpers -------------------------------------------------------

    companion object {
        fun normalizeAlbumID(s: String) = Ytmusic.normalizeAlbumID(s)
        fun normalizePlaylistID(s: String) = Ytmusic.normalizePlaylistID(s)
        fun normalizeShowID(s: String) = Ytmusic.normalizeShowID(s)
        fun normalizeArtistID(s: String) = Ytmusic.normalizeArtistID(s)
        fun normalizeEpisodeID(s: String) = Ytmusic.normalizeEpisodeID(s)
        fun discographyID(artistId: String) = Ytmusic.discographyID(artistId)
        val searchParamSongs: String = Ytmusic.SearchParamSongs
        val searchParamAlbums: String = Ytmusic.SearchParamAlbums
        val searchParamArtists: String = Ytmusic.SearchParamArtists
        val searchParamVideos: String = Ytmusic.SearchParamVideos
        val searchParamFeatured: String = Ytmusic.SearchParamFeaturedPlaylists
        val searchParamCommunity: String = Ytmusic.SearchParamCommunityPlaylists
        val searchParamProfiles: String = Ytmusic.SearchParamProfiles
        val searchParamEpisodes: String = Ytmusic.SearchParamEpisodes
        val searchParamPodcasts: String = Ytmusic.SearchParamPodcasts
    }

    private suspend fun <T> io(block: () -> T): T = withContext(Dispatchers.IO) { block() }
}
