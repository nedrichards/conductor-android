// SPDX-License-Identifier: GPL-3.0-only WITH AdditionRef-Conductor-Cast-Exception
// See COPYING and licenses/AdditionRef-Conductor-Cast-Exception.txt.
package com.nedrichards.conductor.data

import com.nedrichards.conductor.clearAccountSearches

import android.content.Context
import android.os.Build
import android.os.SystemClock
import android.util.Log
import coil3.ImageLoader
import coil3.network.okhttp.OkHttpNetworkFetcherFactory
import coil3.request.ImageRequest
import com.nedrichards.conductor.BuildConfig
import com.nedrichards.conductor.domain.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okhttp3.Dns
import okhttp3.HttpUrl
import org.jellyfin.sdk.api.client.ApiClient
import org.jellyfin.sdk.api.client.HttpClientOptions
import org.jellyfin.sdk.api.client.exception.ApiClientException
import org.jellyfin.sdk.api.client.exception.InvalidContentException
import org.jellyfin.sdk.api.client.exception.InvalidStatusException
import org.jellyfin.sdk.api.client.exception.TimeoutException
import org.jellyfin.sdk.api.client.util.AuthorizationHeaderBuilder
import org.jellyfin.sdk.api.okhttp.OkHttpFactory
import org.jellyfin.sdk.api.operations.AuthenticationApi
import org.jellyfin.sdk.api.operations.SessionApi
import org.jellyfin.sdk.api.operations.SystemApi
import org.jellyfin.sdk.api.operations.UserViewApi
import org.jellyfin.sdk.model.ClientInfo
import org.jellyfin.sdk.model.DeviceInfo
import org.jellyfin.sdk.model.api.AuthenticateUserByName
import org.jellyfin.sdk.model.api.CollectionType
import org.json.JSONException
import java.io.IOException
import java.util.UUID
import javax.crypto.AEADBadTagException
import javax.crypto.BadPaddingException
import javax.crypto.IllegalBlockSizeException

internal class JellyfinData(context: Context) :
    AccountRepository, LibraryRepository, PlaylistRepository, StreamResolver, PlaybackReporter {
    private val app = context.applicationContext
    private val vault = AccountVault(app)
    private val stateLock = Mutex()
    private val castVerificationLock = Mutex()
    private val tlsHttp = safeHttpClient()
    private val plainHttp = tlsHttp.newBuilder().dns(privateDns()).build()
    private val plainFactory = OkHttpFactory(plainHttp)
    private val tlsFactory = OkHttpFactory(tlsHttp)
    private val publicState = MutableStateFlow<AccountState>(AccountState.Loading)
    override val state = publicState.asStateFlow()

    @Volatile private var session: JellyfinSession? = null

    // Open requests carry neither a URL token nor an arbitrary supplied auth header.
    // Only the current API endpoint, including its path prefix, receives the current token.
    val streamHttpClient = tlsHttp.newBuilder()
        .dns(Dns { host ->
            val origin = session?.origin
            if (origin?.host == host && !origin.isHttps) privateDns().lookup(host)
            else Dns.SYSTEM.lookup(host)
        })
        .addNetworkInterceptor { chain ->
            val request = chain.request()
            if (!request.url.isHttps && chain.connection()?.route()?.socketAddress?.address?.let(::privateAddress) != true) {
                throw IOException("Cleartext connection left the private network")
            }
            chain.proceed(request)
        }
        .addInterceptor { chain ->
            val active = session ?: throw IOException("Sign in to Jellyfin")
            val request = chain.request()
            if (!active.origin.contains(request.url)) throw IOException("Untrusted Jellyfin media address")
            val response = chain.proceed(request.newBuilder()
                .header("Authorization", active.authorization)
                .build())
            if (session !== active) {
                response.close()
                throw IOException("Jellyfin account changed")
            }
            response
        }
        .build()

    val imageLoader: ImageLoader by lazy {
        ImageLoader.Builder(app)
            .components { add(OkHttpNetworkFetcherFactory(callFactory = { streamHttpClient })) }
            .build()
    }

    private val installId by lazy {
        val preferences = app.getSharedPreferences("device", Context.MODE_PRIVATE)
        preferences.getString("install-id", null) ?: UUID.randomUUID().toString().also {
            check(preferences.edit().putString("install-id", it).commit())
        }
    }

    private val clientInfo = ClientInfo("Conductor", "0.1.0")
    init {
        CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
            stateLock.withLock {
                if (publicState.value != AccountState.Loading) return@withLock
                try {
                    if (vault.exists()) {
                        val saved = vault.load()
                        activate(newSession(saved))
                    } else {
                        publicState.value = AccountState.SignedOut
                    }
                } catch (error: Exception) {
                    if (error is CancellationException) throw error
                    if (error is AEADBadTagException ||
                        error is BadPaddingException ||
                        error is IllegalBlockSizeException ||
                        error is JSONException ||
                        error is IllegalArgumentException ||
                        error is ConductorException
                    ) {
                        vault.clear()
                    }
                    activate(null, expired = true)
                }
            }
        }
    }

    override suspend fun signIn(request: LoginRequest) = onIo(authentication = true) {
        stateLock.withLock {
            val primary = endpoint(request.serverUrl, request.allowHttp)
            val cast = request.castUrl?.takeIf(String::isNotBlank)?.let { endpoint(it, request.allowHttp) }
            val username = request.username.trim()
            if (username.isEmpty()) throw ConductorException(Issue.AUTHENTICATION)
            val device = device(primary.host, username.lowercase(java.util.Locale.ROOT))
            val anonymous = api(primary, device)
            val server = SystemApi(anonymous).getPublicSystemInfo().content
            val serverId = server.id?.takeIf(::validServerId) ?: throw ConductorException(Issue.WRONG_SERVER)
            if (cast != null && cast != primary) verifySpeakerServer(cast, serverId, device)
            val auth = AuthenticationApi(anonymous)
                .authenticateUserByName(AuthenticateUserByName(username, request.password)).content
            if (!auth.serverId.equals(serverId, ignoreCase = true)) throw ConductorException(Issue.WRONG_SERVER)
            val user = auth.user ?: throw ConductorException(Issue.AUTHENTICATION)
            val token = auth.accessToken?.takeIf(String::isNotBlank)
                ?: throw ConductorException(Issue.AUTHENTICATION)
            val authenticated = api(primary, device, token)
            var committed = false
            try {
                val libraries = libraries(authenticated, user.id)
                if (libraries.isEmpty()) throw ConductorException(Issue.NO_MUSIC_LIBRARY)
                val account = Account(
                    serverId = serverId,
                    serverName = server.serverName?.takeIf(String::isNotBlank) ?: BRAND,
                    serverUrl = primary.toString(),
                    username = username,
                    userId = user.id.toString(),
                    castUrl = cast?.takeUnless { it == primary }?.toString(),
                    allowHttp = request.allowHttp,
                    allowCastToken = request.allowCastToken,
                    libraries = libraries,
                )
                val saved = SavedAccount(account, token)
                val active = newSession(saved, device, authenticated)
                active.castVerifiedAt = SystemClock.elapsedRealtime()
                app.clearAccountSearches()
                vault.save(saved)
                activate(active)
                committed = true
            } finally {
                if (!committed) {
                    withContext(NonCancellable) {
                        try {
                            SessionApi(authenticated).reportSessionEnded()
                        } catch (error: Exception) {
                            if (error is CancellationException) throw error
                        }
                    }
                }
            }
        }
    }

    override suspend fun selectLibrary(id: String?) = onIo {
        stateLock.withLock {
            val active = requireSession()
            if (id != null && active.account.libraries.none { it.id == id }) {
                throw ConductorException(Issue.NOT_FOUND)
            }
            saveAccount(active, active.account.copy(libraryId = id))
            Unit
        }
    }

    override suspend fun setCastEndpoint(url: String?, allowHttp: Boolean, allowCastToken: Boolean) = onIo {
        stateLock.withLock {
            val active = requireSession()
            endpoint(active.account.serverUrl, allowHttp)
            val cast = url?.takeIf(String::isNotBlank)?.let { endpoint(it, allowHttp) }
                ?.takeUnless { it == active.origin }
            if (cast == null) verifyServer(active.origin, active.account.serverId, active.device)
            else verifySpeakerServer(cast, active.account.serverId, active.device)
            val updated = saveAccount(active, active.account.copy(
                castUrl = cast?.toString(),
                allowHttp = allowHttp,
                allowCastToken = allowCastToken,
            ))
            updated.castVerifiedAt = SystemClock.elapsedRealtime()
        }
    }

    override suspend fun allowCasting(expected: Account) = onIo {
        stateLock.withLock {
            val active = requireSession()
            if (active.account != expected) throw ConductorException(Issue.ROUTE_CHANGED)
            saveAccount(active, expected.copy(allowCastToken = true))
            Unit
        }
    }

    override suspend fun checkConnection() = withSession {
        verifyServer(origin, account.serverId, device)
        if (castOrigin != origin) verifySpeakerServer(castOrigin, account.serverId, device)
        libraries(api, userId).takeIf { it.isNotEmpty() }
            ?: throw ConductorException(Issue.NO_MUSIC_LIBRARY)
        Unit
    }

    override suspend fun signOut(revoke: Boolean) = onIo {
        stateLock.withLock {
            val active = session
            try {
                if (revoke && active != null) SessionApi(active.api).reportSessionEnded()
            } finally {
                vault.clear()
                activate(null)
                app.clearAccountSearches()
                clearArtworkCache()
            }
        }
    }

    fun artwork(ref: ArtworkRef): ImageRequest? {
        val active = session ?: return null
        val id = parseUuid(ref.itemId) ?: return null
        val key = "${active.account.serverId}:${active.account.userId}:$id:${ref.tag.orEmpty()}"
        return ImageRequest.Builder(app)
            .data(artworkUrl(active.origin, id, ref.tag, 512).toString())
            .memoryCacheKey(key)
            .diskCacheKey(key)
            .build()
    }

    suspend fun clearArtworkCache() = withContext(Dispatchers.IO) {
        imageLoader.memoryCache?.clear()
        imageLoader.diskCache?.clear()
        Unit
    }

    override suspend fun search(query: String, kind: MusicKind, offset: Int, limit: Int) =
        withSession { catalogue(kind, offset, limit, term = query.trim()) }

    override suspend fun browse(
        kind: MusicKind,
        offset: Int,
        limit: Int,
        parent: MusicItem?,
        sort: MusicSort,
        namePrefix: String?,
        searchTerm: String?,
    ) = withSession { catalogue(kind, offset, limit, searchTerm, parent, sort, namePrefix) }

    override suspend fun tracks(item: MusicItem, offset: Int, limit: Int) =
        withSession { tracksFor(item, offset, limit) }

    override suspend fun recent(offset: Int, limit: Int) = withSession { recentTracks(offset, limit) }

    override suspend fun favourites(offset: Int, limit: Int) = withSession { favouriteTracks(offset, limit) }

    override suspend fun instantMix(item: MusicItem, limit: Int) = withSession { mix(item, limit) }

    override suspend fun setFavourite(item: MusicItem, favourite: Boolean) =
        withSession { setItemFavourite(item, favourite) }

    override suspend fun canEdit(item: MusicItem) = withSession {
        requireServer(item.serverId)
        canEditPlaylist(requireUuid(item.id))
    }

    override suspend fun playlists(offset: Int, limit: Int) =
        withSession { catalogue(MusicKind.PLAYLIST, offset, limit) }

    override suspend fun entries(playlistId: String, offset: Int, limit: Int) =
        withSession { playlistEntries(playlistId, offset, limit) }

    override suspend fun create(name: String, trackIds: List<String>) =
        withSession { createMusicPlaylist(name, trackIds) }

    override suspend fun rename(playlistId: String, name: String) =
        withSession { renamePlaylist(playlistId, name) }

    override suspend fun add(playlistId: String, trackIds: List<String>) =
        withSession { addPlaylistTracks(playlistId, trackIds) }

    override suspend fun remove(playlistId: String, entryId: String) =
        withSession { removePlaylistEntry(playlistId, entryId) }

    override suspend fun move(playlistId: String, entryId: String, toIndex: Int) =
        withSession { movePlaylistEntry(playlistId, entryId, toIndex) }

    override suspend fun moveToEnd(playlistId: String, entryId: String) =
        withSession { movePlaylistEntry(playlistId, entryId, toIndex = null) }

    override suspend fun delete(playlistId: String) = withSession { deletePlaylist(playlistId) }

    override suspend fun report(event: PlaybackReport) = withSession { sendReport(event) }

    override suspend fun resolve(track: Track, route: StreamRoute, format: PlaybackFormat) = withSession {
        requireServer(track.serverId)
        val base = when (route) {
            StreamRoute.LOCAL -> origin
            StreamRoute.CAST -> {
                if (!account.allowCastToken) throw ConductorException(Issue.CAST_CONSENT_REQUIRED)
                castVerificationLock.withLock {
                    val verifiedAt = castVerifiedAt
                    if (verifiedAt == null || SystemClock.elapsedRealtime() - verifiedAt > 60_000L) {
                        verifySpeakerServer(castOrigin, account.serverId, device, hasAlternateAddress = castOrigin != origin)
                        castVerifiedAt = SystemClock.elapsedRealtime()
                    }
                }
                castOrigin
            }
        }
        streamFor(track, base, route, format)
    }

    private fun requireSession(): JellyfinSession = session ?: throw ConductorException(
        if (publicState.value == AccountState.Expired) Issue.EXPIRED else Issue.AUTHENTICATION
    )

    private suspend fun <T> withSession(block: suspend JellyfinSession.() -> T): T = onIo {
        val active = requireSession()
        try {
            active.block().also {
                if (session !== active) throw ConductorException(Issue.AUTHENTICATION)
            }
        } catch (error: InvalidStatusException) {
            if (error.status == 401) {
                stateLock.withLock {
                    if (session === active) {
                        vault.clear()
                        activate(null, expired = true)
                        app.clearAccountSearches()
                    }
                }
            }
            throw error
        }
    }

    private fun activate(value: JellyfinSession?, expired: Boolean = false) {
        session = value
        publicState.value = when {
            value != null -> AccountState.SignedIn(value.account)
            expired -> AccountState.Expired
            else -> AccountState.SignedOut
        }
    }

    private fun saveAccount(active: JellyfinSession, updated: Account): JellyfinSession {
        val saved = SavedAccount(updated, active.saved.token)
        val replacement = newSession(saved, active.device, active.api)
        if (replacement.castOrigin == active.castOrigin) replacement.castVerifiedAt = active.castVerifiedAt
        vault.save(saved)
        activate(replacement)
        return replacement
    }

    private fun newSession(
        saved: SavedAccount,
        device: DeviceInfo = device(endpoint(saved.account.serverUrl, saved.account.allowHttp).host, saved.account.username.lowercase(java.util.Locale.ROOT)),
        authenticated: ApiClient? = null,
    ): JellyfinSession {
        val origin = endpoint(saved.account.serverUrl, saved.account.allowHttp)
        return JellyfinSession(
            saved, origin, saved.account.castUrl?.let { endpoint(it, saved.account.allowHttp) } ?: origin,
            device, authenticated ?: api(origin, device, saved.token),
        )
    }

    private suspend fun verifyServer(base: HttpUrl, expected: String, device: DeviceInfo) {
        // Request public identity without credentials, even when this is a separately supplied address.
        val server = try {
            SystemApi(api(base, device)).getPublicSystemInfo().content
        } catch (error: InvalidStatusException) {
            throw ConductorException(Issue.WRONG_SERVER)
        }
        if (!server.id.equals(expected, ignoreCase = true)) throw ConductorException(Issue.WRONG_SERVER)
    }

    private suspend fun verifySpeakerServer(
        base: HttpUrl,
        expected: String,
        device: DeviceInfo,
        hasAlternateAddress: Boolean = true,
    ) {
        try {
            verifyServer(base, expected, device)
            if (BuildConfig.DEBUG) Log.d("ConductorCast", "Speaker server identity verified by phone")
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: Exception) {
            val issue = failure.jellyfinIssue()
            Log.w("ConductorCast", "Speaker server identity check failed: ${issue.name}")
            throw ConductorException(speakerServerIssue(issue, hasAlternateAddress))
        }
    }

    private fun api(base: HttpUrl, device: DeviceInfo, token: String? = null): ApiClient {
        val factory = if (base.isHttps) tlsFactory else plainFactory
        return factory.create(
            baseUrl = base.toString().trimEnd('/'),
            accessToken = token,
            clientInfo = clientInfo,
            deviceInfo = device,
            httpClientOptions = HttpClientOptions(followRedirects = false),
            socketConnectionFactory = factory,
        )
    }

    private fun device(host: String, username: String): DeviceInfo = DeviceInfo(
        UUID.nameUUIDFromBytes("$installId:$host:$username".encodeToByteArray()).toString(),
        Build.MODEL.orEmpty().ifBlank { "Android" },
    )

    private companion object {
        const val BRAND = "Jellyfin"
        fun validServerId(id: String) = id.isNotEmpty() && id.length <= 100 &&
            id.all { it.isLetterOrDigit() || it == '-' }
    }
}

internal class JellyfinSession(
    val saved: SavedAccount,
    val origin: HttpUrl,
    val castOrigin: HttpUrl,
    val device: DeviceInfo,
    val api: ApiClient,
) {
    val account get() = saved.account
    val userId = requireUuid(account.userId)
    val libraryId = account.libraryId?.let(::requireUuid)
    val authorization = AuthorizationHeaderBuilder.buildHeader(
        api.clientInfo.name, api.clientInfo.version, device.id, device.name, saved.token,
    )

    val genrePages = java.util.Collections.synchronizedMap(
        object : LinkedHashMap<List<Any?>, Pair<Long, org.jellyfin.sdk.model.api.BaseItemDtoQueryResult>>() {
            override fun removeEldestEntry(eldest: MutableMap.MutableEntry<List<Any?>, Pair<Long, org.jellyfin.sdk.model.api.BaseItemDtoQueryResult>>?) = size > 32
        },
    )

    @Volatile var castVerifiedAt: Long? = null

    fun requireServer(serverId: String?) {
        if (serverId != null && serverId != account.serverId) throw ConductorException(Issue.WRONG_SERVER)
    }
}

private suspend fun libraries(api: ApiClient, userId: UUID): List<MusicLibrary> =
    UserViewApi(api).getUserViews(userId, includeExternalContent = false, includeHidden = false)
        .content.items.filter { it.collectionType == CollectionType.MUSIC }
        .map { MusicLibrary(it.id.toString(), it.name.orEmpty()) }

internal fun artworkUrl(base: HttpUrl, id: UUID, tag: String?, width: Int): HttpUrl =
    base.apiPath("Items", id.toString(), "Images", "Primary")
        .addQueryParameter("maxWidth", width.toString())
        .apply { tag?.let { addQueryParameter("tag", it) } }
        .build()

internal suspend fun <T> onIo(authentication: Boolean = false, block: suspend () -> T): T =
    withContext(Dispatchers.IO) {
        try {
            block()
        } catch (error: CancellationException) {
            throw error
        } catch (error: ConductorException) {
            throw error
        } catch (error: Exception) {
            throw ConductorException(error.jellyfinIssue(authentication))
        }
    }

internal fun Exception.jellyfinIssue(authentication: Boolean = false): Issue = when (this) {
    is ConductorException -> issue
    is InvalidStatusException -> when (status) {
        401 -> if (authentication) Issue.AUTHENTICATION else Issue.EXPIRED
        403 -> Issue.FORBIDDEN
        404 -> Issue.NOT_FOUND
        408, 504 -> Issue.TIMEOUT
        405, 501 -> Issue.UNSUPPORTED
        else -> Issue.NETWORK
    }
    is TimeoutException -> Issue.TIMEOUT
    is InvalidContentException -> Issue.INVALID_SERVER_RESPONSE
    is ApiClientException, is IOException -> Issue.NETWORK
    else -> Issue.UNKNOWN
}

internal fun speakerServerIssue(issue: Issue, hasAlternateAddress: Boolean): Issue =
    if (hasAlternateAddress && (issue == Issue.NETWORK || issue == Issue.TIMEOUT)) Issue.SPEAKER_SERVER_UNREACHABLE else issue

internal fun parseUuid(input: String): UUID? {
    val canonical = if (input.length == 32) {
        "${input.substring(0, 8)}-${input.substring(8, 12)}-${input.substring(12, 16)}-" +
            "${input.substring(16, 20)}-${input.substring(20)}"
    } else input
    if (!canonical.matches(Regex("[0-9a-fA-F]{8}(-[0-9a-fA-F]{4}){3}-[0-9a-fA-F]{12}"))) return null
    return UUID.fromString(canonical)
}

internal fun requireUuid(input: String): UUID = parseUuid(input) ?: throw ConductorException(Issue.NOT_FOUND)
