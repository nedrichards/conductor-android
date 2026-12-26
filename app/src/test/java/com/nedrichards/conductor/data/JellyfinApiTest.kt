// SPDX-License-Identifier: GPL-3.0-only WITH AdditionRef-Conductor-Cast-Exception
// See COPYING and licenses/AdditionRef-Conductor-Cast-Exception.txt.
package com.nedrichards.conductor.data

import com.nedrichards.conductor.domain.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import org.jellyfin.sdk.api.client.HttpClientOptions
import org.jellyfin.sdk.api.okhttp.OkHttpFactory
import org.jellyfin.sdk.api.operations.AuthenticationApi
import org.jellyfin.sdk.api.operations.SystemApi
import org.jellyfin.sdk.model.ClientInfo
import org.jellyfin.sdk.model.DeviceInfo
import org.jellyfin.sdk.model.api.AuthenticateUserByName
import org.junit.Assert.*
import org.junit.Test
import java.util.concurrent.TimeUnit

class JellyfinApiTest {
    private val serverId = "fixture-server"
    private val track = "11111111-2222-3333-4444-555555555555"
    private val playlist = "22222222-2222-3333-4444-555555555555"
    private val user = "33333333-2222-3333-4444-555555555555"
    private val library = "44444444-2222-3333-4444-555555555555"
    private val token = "fixture+/= &token"
    private val device = DeviceInfo("fixture-device", "Test phone")
    private val client = ClientInfo("Conductor test", "0.1.0")

    @Test fun catalogReadsOnlyAudioAndUsesServerOffsets() = fixture { server, session ->
        val audio = """{"Id":"$track","Type":"Audio","Name":"Road","MediaType":"Audio","RunTimeTicks":30000000,"IndexNumber":4,"ParentIndexNumber":2}"""
        val notAudio = """{"Id":"$playlist","Type":"AudioBook","Name":"Book"}"""
        server.enqueue(json("""{"Items":[$audio,$notAudio],"TotalRecordCount":10,"StartIndex":3}"""))
        val page = session.catalogue(MusicKind.TRACK, 3, 2, term = "Road &")
        val request = server.takeRequest()
        assertEquals("GET", request.method)
        assertEquals("/media/Items", request.url.encodedPath)
        assertEquals("Audio", request.url.queryParameter("includeItemTypes"))
        assertEquals("Road &", request.url.queryParameter("searchTerm"))
        assertEquals(user, request.url.queryParameter("userId"))
        assertEquals(library, request.url.queryParameter("parentId"))
        assertEquals("3", request.url.queryParameter("startIndex"))
        assertNull(request.url.queryParameter("ApiKey"))
        assertTrue(request.headers["Authorization"].orEmpty().startsWith("MediaBrowser "))
        assertEquals("Road", page.items.single().title)
        assertNull(page.items.single().artwork)
        assertEquals(5, page.nextOffset)
        assertEquals(10, page.total)
    }

    @Test fun allLibrariesMergeMusicGenrePagesWithoutDuplicates() = fixture(selected = false) { server, session ->
        val genre = """{"Id":"$track","Type":"MusicGenre","Name":"Folk"}"""
        val result = json("""{"Items":[$genre],"TotalRecordCount":1,"StartIndex":0}""")
        server.enqueue(result)
        server.enqueue(result)
        val page = session.catalogue(MusicKind.GENRE, 0, 5)
        assertEquals(listOf("Folk"), page.items.map { it.title })
        assertEquals(page, session.catalogue(MusicKind.GENRE, 0, 5))
        assertEquals(2, server.requestCount)
        assertEquals(1, page.total)
        assertNull(page.nextOffset)
        val requests = listOf(server.takeRequest(), server.takeRequest())
        assertEquals(setOf(library, OTHER_LIBRARY), requests.map { it.url.queryParameter("parentId") }.toSet())
        assertTrue(requests.all { it.url.encodedPath == "/media/Genres" })
    }

    @Test fun alphabeticalBrowseRequestsOnlyTheSelectedLetterFromJellyfin() = fixture { server, session ->
        server.enqueue(json("""{"Items":[{"Id":"$track","Type":"MusicAlbum","Name":"Zebra Crossing"}],"TotalRecordCount":50,"StartIndex":40}"""))
        val albums = session.catalogue(MusicKind.ALBUM, 40, 10, namePrefix = "Z")
        val albumRequest = server.takeRequest()
        assertEquals("/media/Items", albumRequest.url.encodedPath)
        assertEquals(library, albumRequest.url.queryParameter("parentId"))
        assertEquals("Z", albumRequest.url.queryParameter("nameStartsWith"))
        assertEquals("40", albumRequest.url.queryParameter("startIndex"))
        assertEquals("Zebra Crossing", albums.items.single().title)
        assertEquals(41, albums.nextOffset)

        server.enqueue(json("""{"Items":[{"Id":"$track","Type":"MusicArtist","Name":"Quiet Harbour"}],"TotalRecordCount":1,"StartIndex":0}"""))
        val artists = session.catalogue(MusicKind.ARTIST, 0, 10, namePrefix = "Q")
        val artistRequest = server.takeRequest()
        assertEquals("/media/Artists", artistRequest.url.encodedPath)
        assertEquals(library, artistRequest.url.queryParameter("parentId"))
        assertEquals("Q", artistRequest.url.queryParameter("nameStartsWith"))
        assertEquals("Quiet Harbour", artists.items.single().title)
    }

    @Test fun albumUsesDiscThenTrackAndMapsNullableArtwork() = fixture { server, session ->
        server.enqueue(json("""{"Items":[{"Id":"$track","Type":"Audio","Name":"Across",
            "RunTimeTicks":30000000,"ParentIndexNumber":2,"IndexNumber":4,
            "AlbumId":"$playlist","AlbumPrimaryImageTag":"art"}],"TotalRecordCount":1,"StartIndex":0}"""))
        val song = session.tracksFor(MusicItem(playlist, "Album", MusicKind.ALBUM), 0, 10).items.single()
        val request = server.takeRequest()
        assertEquals(listOf("ParentIndexNumber", "IndexNumber"), request.url.queryParameterValues("sortBy"))
        assertEquals(playlist, request.url.queryParameter("parentId"))
        assertEquals(2, song.discNumber)
        assertEquals(4, song.trackNumber)
        assertEquals(3_000L, song.durationMs)
        assertEquals(ArtworkRef(playlist, "art"), song.artwork)
    }

    @Test fun playlistDuplicateOccurrencesUseTheServerEntryKey() = fixture { server, session ->
        val first = "55555555111122223333444444444444"
        val second = "66666666111122223333444444444444"
        val page = json("""{"Items":[
           {"Id":"$track","Type":"Audio","PlaylistItemId":"$first"},
           {"Id":"$track","Type":"Audio","PlaylistItemId":"$second"}
          ],"TotalRecordCount":2,"StartIndex":0}""")
        server.enqueue(page)
        val entries = session.playlistEntries(playlist, 0, 100).items
        assertEquals(listOf(first, second), entries.map { it.id })
        assertEquals(listOf(track, track), entries.map { it.track.id })
        assertEquals("/media/Playlists/$playlist/Items", server.takeRequest().url.encodedPath)

        server.enqueue(page)
        server.enqueue(status(204))
        session.movePlaylistEntry(playlist, second, 0)
        assertEquals("GET", server.takeRequest().method)
        val move = server.takeRequest()
        assertEquals("POST", move.method)
        assertEquals("/media/Playlists/$playlist/Items/$second/Move/0", move.url.encodedPath)

        server.enqueue(page)
        server.enqueue(status(204))
        session.removePlaylistEntry(playlist, first)
        assertEquals("GET", server.takeRequest().method)
        val remove = server.takeRequest()
        assertEquals("DELETE", remove.method)
        assertEquals(first, remove.url.queryParameter("entryIds"))
    }

    @Test fun movesPlaylistEntryToTrueEndAcrossPages() = fixture { server, session ->
        val first = """{"Id":"$track","Type":"Audio","PlaylistItemId":"first"}"""
        val last = """{"Id":"$track","Type":"Audio","PlaylistItemId":"last"}"""
        server.enqueue(json("""{"Items":[$first],"TotalRecordCount":2,"StartIndex":0}"""))
        server.enqueue(json("""{"Items":[$last],"TotalRecordCount":2,"StartIndex":1}"""))
        server.enqueue(status(204))
        session.movePlaylistEntry(playlist, "first", toIndex = null)
        assertEquals("0", server.takeRequest().url.queryParameter("startIndex"))
        assertEquals("1", server.takeRequest().url.queryParameter("startIndex"))
        val move = server.takeRequest()
        assertEquals("POST", move.method)
        assertEquals("/media/Playlists/$playlist/Items/first/Move/1", move.url.encodedPath)
    }

    @Test fun refusesWritingAnAmbiguousServerEntryEvenAcrossPages() = fixture { server, session ->
        val occurrence = track.replace("-", "")
        val dto = """{"Id":"$track","Type":"Audio","PlaylistItemId":"$occurrence"}"""
        for (operation in listOf<suspend () -> Unit>(
            { session.removePlaylistEntry(playlist, occurrence) },
            { session.movePlaylistEntry(playlist, occurrence, 0) },
            { session.movePlaylistEntry(playlist, occurrence, null) },
        )) {
            server.enqueue(json("""{"Items":[$dto],"TotalRecordCount":2,"StartIndex":0}"""))
            server.enqueue(json("""{"Items":[$dto],"TotalRecordCount":2,"StartIndex":1}"""))
            failWith(Issue.AMBIGUOUS_PLAYLIST_ENTRY, operation)
            assertEquals("0", server.takeRequest().url.queryParameter("startIndex"))
            assertEquals("1", server.takeRequest().url.queryParameter("startIndex"))
            assertNull(server.takeRequest(30, TimeUnit.MILLISECONDS))
        }
    }

    @Test fun createsAndAddsPlaylistTracksInOrderIncludingDuplicates() = fixture { server, session ->
        server.enqueue(json("""{"Id":"$playlist"}"""))
        assertEquals(playlist, session.createMusicPlaylist("Evening", listOf(track, track)))
        val create = server.takeRequest()
        assertEquals("POST", create.method)
        assertEquals("/media/Playlists", create.url.encodedPath)
        val body = create.body!!.utf8()
        assertTrue(body.contains(""""$track","$track""""))
        assertTrue(body.contains(""""IsPublic":false"""))

        server.enqueue(status(204))
        session.addPlaylistTracks(playlist, listOf(track, track))
        assertEquals(listOf(track, track), server.takeRequest().url.queryParameterValues("ids"))

        server.enqueue(status(204))
        session.renamePlaylist(playlist, "Supper")
        val rename = server.takeRequest()
        assertEquals("/media/Playlists/$playlist", rename.url.encodedPath)
        assertEquals("""{"Name":"Supper"}""", rename.body!!.utf8())
    }

    @Test fun preventsDeletingAnythingExceptAnOwnedMusicPlaylist() = fixture { server, session ->
        server.enqueue(json("""{"Id":"$track","Type":"Audio","MediaType":"Audio"}"""))
        failWith(Issue.FORBIDDEN) { session.deletePlaylist(track) }
        assertEquals("GET", server.takeRequest().method)
        assertNull(server.takeRequest(30, TimeUnit.MILLISECONDS))

        val item = json("""{"Id":"$playlist","Type":"Playlist","MediaType":"Audio"}""")
        server.enqueue(item)
        server.enqueue(status(403))
        failWith(Issue.FORBIDDEN) { session.deletePlaylist(playlist) }
        assertEquals("GET", server.takeRequest().method)
        assertEquals("GET", server.takeRequest().method)
        assertNull(server.takeRequest(30, TimeUnit.MILLISECONDS))

        server.enqueue(item)
        server.enqueue(json("[]"))
        server.enqueue(status(204))
        session.deletePlaylist(playlist)
        assertEquals("GET", server.takeRequest().method)
        assertEquals("/media/Playlists/$playlist/Users", server.takeRequest().url.encodedPath)
        assertEquals("DELETE", server.takeRequest().method)
    }

    @Test fun neverFollowsRedirectsOrRetriesDeniedMutations() = fixture { server, session ->
        MockWebServer().use { external ->
            external.start()
            server.enqueue(MockResponse.Builder().code(307).addHeader("Location", external.url("/bad")).build())
            failWith(Issue.NETWORK) { session.renamePlaylist(playlist, "Attempt") }
            assertEquals("POST", server.takeRequest().method)
            assertNull(external.takeRequest(30, TimeUnit.MILLISECONDS))
            assertNull(server.takeRequest(30, TimeUnit.MILLISECONDS))
        }

        server.enqueue(status(403))
        failWith(Issue.FORBIDDEN) { session.addPlaylistTracks(playlist, listOf(track)) }
        assertEquals("POST", server.takeRequest().method)
        assertNull(server.takeRequest(30, TimeUnit.MILLISECONDS))
    }

    @Test fun sdkAuthenticationUsesRequestBodyAndCanReportExpiry() = fixture { server, session ->
        server.enqueue(status(401))
        val error = try {
            onIo(authentication = true) {
                AuthenticationApi(session.api).authenticateUserByName(AuthenticateUserByName("fixture", "fixture-password"))
            }
            null
        } catch (error: ConductorException) {
            error
        }
        assertEquals(Issue.AUTHENTICATION, error?.issue)
        assertFalse(error.toString().contains("fixture-password"))
        val req = server.takeRequest()
        assertEquals("POST", req.method)
        assertEquals("/media/Users/AuthenticateByName", req.url.encodedPath)
        assertNull(req.url.query)
        assertTrue(req.body!!.utf8().contains("fixture-password"))

        server.enqueue(status(401))
        failWith(Issue.EXPIRED) { session.catalogue(MusicKind.TRACK, 0, 10) }
    }

    @Test fun invalidServerResponseIsDistinctFromNetworkFailure() = fixture { server, session ->
        server.enqueue(json("<html>fixture proxy response</html>"))
        failWith(Issue.INVALID_SERVER_RESPONSE) { session.catalogue(MusicKind.TRACK, 0, 10) }
    }

    @Test fun alternateSpeakerAddressFailuresIdentifyTheUnreachableAddress() {
        assertEquals(Issue.SPEAKER_SERVER_UNREACHABLE, speakerServerIssue(Issue.NETWORK, true))
        assertEquals(Issue.SPEAKER_SERVER_UNREACHABLE, speakerServerIssue(Issue.TIMEOUT, true))
        assertEquals(Issue.NETWORK, speakerServerIssue(Issue.NETWORK, false))
        assertEquals(Issue.WRONG_SERVER, speakerServerIssue(Issue.WRONG_SERVER, true))
        assertEquals(Issue.INVALID_SERVER_RESPONSE, speakerServerIssue(Issue.INVALID_SERVER_RESPONSE, true))
    }

    @Test fun cancelledQueriesNeverPublishTheirResults() = fixture { server, session ->
        server.enqueue(MockResponse.Builder().bodyDelay(1, TimeUnit.SECONDS)
            .body("""{"Items":[],"TotalRecordCount":0,"StartIndex":0}""").build())
        var published = false
        val request = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.Default).launch {
            try {
                onIo { session.catalogue(MusicKind.TRACK, 0, 10) }
                published = true
            } catch (error: CancellationException) {
                throw error
            }
        }
        assertNotNull(server.takeRequest(2, TimeUnit.SECONDS))
        request.cancelAndJoin()
        assertFalse(published)
    }

    @Test fun buildsScopedLocalAndCastDescriptorsWithConservativeFallback() = fixture { _, session ->
        val song = Track(track, "Song", source = AudioSource("source-1", "flac", "flac", 900_000, 44_100, 2, 16))
        val local = session.streamFor(song, session.origin, StreamRoute.LOCAL, PlaybackFormat.AUTO)
        val localUrl = endpoint(session.origin.toString().replace("http://", "https://"), false)
        assertTrue(local.url.contains("/media/Audio/$track/stream.flac?"))
        assertTrue(localUrl.encodedPath.startsWith("/media"))
        assertFalse(local.url.contains("ApiKey"))
        assertNotNull(local.headers["Authorization"])
        assertFalse(local.toString().contains("fixture"))
        assertEquals("audio/flac", local.mimeType)
        val castBase = endpoint("https://receiver.example.test/music", false)
        val highRes = song.copy(source = song.source?.copy(sampleRate = 96_000, bitDepth = 24))
        val cast = session.streamFor(highRes, castBase, StreamRoute.CAST, PlaybackFormat.AUTO)
        val parsedCast = okhttp3.Request.Builder().url(cast.url).build().url
        assertEquals("/music/Audio/$track/stream.mp3", parsedCast.encodedPath)
        assertEquals(token, parsedCast.queryParameter("ApiKey"))
        assertEquals("192000", parsedCast.queryParameter("audioBitRate"))
        assertEquals("false", parsedCast.queryParameter("allowAudioStreamCopy"))
        assertEquals(cast.playSessionId, parsedCast.queryParameter("playSessionId"))
        assertEquals("source-1", parsedCast.queryParameter("mediaSourceId"))
        assertTrue(cast.headers.isEmpty())
        assertTrue(cast.transcoded)
        assertFalse(cast.toString().contains("fixture"))
    }

    @Test fun reportingUsesExactTicksAndMediaIds() = fixture { server, session ->
        server.enqueue(status(204))
        session.sendReport(PlaybackReport(ReportKind.PAUSE, track, 987, true, StreamRoute.CAST,
            mediaSourceId = "fixture-source", playSessionId = "fixture-session", transcoded = true))
        val request = server.takeRequest()
        assertEquals("/media/Sessions/Playing/Progress", request.url.encodedPath)
        val body = request.body!!.utf8()
        for (part in listOf(""""PositionTicks":9870000""", """"MediaSourceId":"fixture-source"""",
            """"PlaySessionId":"fixture-session"""", """"IsPaused":true""", """"PlayMethod":"Transcode"""")) {
            assertTrue(part, body.contains(part))
        }
    }

    @Test fun publicIdentityProbeUsesNoAccessToken() = fixture { server, _ ->
        val base = server.url("/media")
        val factory = OkHttpFactory(safeHttpClient())
        val anonymous = factory.create(base.toString(), null, client, device,
            HttpClientOptions(followRedirects = false), factory)
        server.enqueue(json("""{"Id":"$serverId","Version":"12.4.0"}"""))
        assertEquals(serverId, SystemApi(anonymous).getPublicSystemInfo().content.id)
        val request = server.takeRequest()
        assertEquals("/media/System/Info/Public", request.url.encodedPath)
        assertFalse(request.headers["Authorization"].orEmpty().contains("Token="))
        assertNull(request.url.query)
    }

    @Test fun reportsPartialPlaylistWithoutReplayingConfirmedBatch() = fixture { server, session ->
        server.enqueue(status(204))
        server.enqueue(status(503))
        failWith(Issue.PLAYLIST_PARTIAL) { session.addPlaylistTracks(playlist, List(81) { track }) }
        assertEquals(2, server.requestCount)
    }

    @Test fun playlistPageNeedsOneRequestRegardlessOfSize() = fixture { server, session ->
        val items = (1..40).joinToString(",") {
            """{"Id":"${java.util.UUID.randomUUID()}","Type":"Playlist","MediaType":"Audio","Name":"List $it"}"""
        }
        server.enqueue(json("""{"Items":[$items],"TotalRecordCount":40,"StartIndex":0}"""))
        repeat(40) { server.enqueue(status(403)) }
        val page = session.catalogue(MusicKind.PLAYLIST, 0, 40)
        assertEquals(40, page.items.size)
        assertEquals(1, server.requestCount)
        assertEquals(false, session.canEditPlaylist(requireUuid(page.items.first().id)))
        assertEquals(2, server.requestCount)
    }

    private fun fixture(
        selected: Boolean = true,
        block: suspend (MockWebServer, JellyfinSession) -> Unit,
    ) {
        MockWebServer().use { server ->
            server.start()
            val base = server.url("/media")
            val factory = OkHttpFactory(safeHttpClient())
            val api = factory.create(base.toString(), token, client, device,
                HttpClientOptions(followRedirects = false), factory)
            val account = Account(serverId, "Fixture", base.toString(), "fixture", user,
                libraries = listOf(MusicLibrary(library, "One"), MusicLibrary(OTHER_LIBRARY, "Two")),
                libraryId = library.takeIf { selected },
            )
            runBlocking { block(server, JellyfinSession(SavedAccount(account, token), base, base, device, api)) }
        }
    }

    private companion object {
        const val OTHER_LIBRARY = "77777777-2222-3333-4444-555555555555"
    }

    private fun json(body: String) = MockResponse.Builder().code(200).body(body)
        .addHeader("Content-Type", "application/json").build()

    private fun status(code: Int) = MockResponse.Builder().code(code).build()

    private suspend fun failWith(issue: Issue, action: suspend () -> Unit) {
        try {
            onIo { action() }
            fail("Expected $issue")
        } catch (error: ConductorException) {
            assertEquals(issue, error.issue)
            assertNull(error.cause)
            assertFalse(error.toString().contains("fixture"))
        }
    }
}
