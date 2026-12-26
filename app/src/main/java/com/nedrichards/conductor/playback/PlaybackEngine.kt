// SPDX-License-Identifier: GPL-3.0-only WITH AdditionRef-Conductor-Cast-Exception
// See COPYING and licenses/AdditionRef-Conductor-Cast-Exception.txt.
package com.nedrichards.conductor.playback

import android.app.PendingIntent
import android.content.Context
import android.media.AudioManager
import android.os.SystemClock
import android.util.Log
import androidx.annotation.OptIn
import androidx.media3.cast.Cast
import androidx.media3.cast.RemoteCastPlayer
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.SimpleBasePlayer
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.okhttp.OkHttpDataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.MediaSource
import androidx.media3.exoplayer.source.ProgressiveMediaSource
import androidx.media3.session.MediaSession
import com.google.android.gms.cast.MediaError
import com.google.android.gms.cast.MediaQueueItem
import com.google.android.gms.cast.MediaSeekOptions
import com.google.android.gms.cast.MediaStatus
import com.google.android.gms.cast.framework.CastContext
import com.google.android.gms.cast.framework.CastSession
import com.google.android.gms.cast.framework.SessionManagerListener
import com.nedrichards.conductor.BuildConfig
import com.nedrichards.conductor.domain.Account
import com.nedrichards.conductor.domain.AccountRepository
import com.nedrichards.conductor.domain.AccountState
import com.nedrichards.conductor.domain.ConductorException
import com.nedrichards.conductor.domain.Issue
import com.nedrichards.conductor.domain.PlayStatus
import com.nedrichards.conductor.domain.PlaybackController
import com.nedrichards.conductor.domain.PlaybackFormat
import com.nedrichards.conductor.domain.PlaybackReport
import com.nedrichards.conductor.domain.PlaybackReporter
import com.nedrichards.conductor.domain.PlaybackState
import com.nedrichards.conductor.domain.QueueEntry
import com.nedrichards.conductor.domain.QueueOperation
import com.nedrichards.conductor.domain.RepeatMode
import com.nedrichards.conductor.domain.RouteKind
import com.nedrichards.conductor.domain.SettingsRepository
import com.nedrichards.conductor.domain.StreamResolver
import com.nedrichards.conductor.domain.StreamRoute
import com.nedrichards.conductor.domain.Track
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.withContext
import kotlinx.coroutines.yield
import okhttp3.OkHttpClient
import java.util.UUID
import java.util.concurrent.atomic.AtomicLong
import kotlin.math.roundToInt

private val routeEpochs = AtomicLong()

@OptIn(UnstableApi::class)
internal class PlaybackEngine(
    private val context: Context,
    private val resolver: StreamResolver,
    private val reporter: PlaybackReporter,
    private val settings: SettingsRepository,
    private val account: AccountRepository,
    private val castAvailable: Boolean,
    httpClient: OkHttpClient,
    reportingOwnerId: String = "",
) : PlaybackController {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val mutations = Mutex()
    private val reportingOwner = reportingOwnerId.takeIf(String::isNotBlank)?.let { castIdentity("install\u0000$it") }
    private val mutableState = MutableStateFlow(PlaybackState(castAvailable = castAvailable))
    override val state = mutableState.asStateFlow()
    private val localClient = httpClient.newBuilder().followRedirects(false).followSslRedirects(false).build()
    private val local = ExoPlayer.Builder(context).setDeviceVolumeControlEnabled(true).build().apply {
        setAudioAttributes(
            AudioAttributes.Builder().setUsage(C.USAGE_MEDIA).setContentType(C.AUDIO_CONTENT_TYPE_MUSIC).build(),
            true,
        )
        setHandleAudioBecomingNoisy(true)
    }
    private val idle = object : SimpleBasePlayer(context.mainLooper) {
        override fun getState(): State = State.Builder()
            .setPlaybackState(Player.STATE_IDLE)
            .setAvailableCommands(
                Player.Commands.Builder()
                    .addAll(
                        Player.COMMAND_GET_CURRENT_MEDIA_ITEM,
                        Player.COMMAND_GET_TIMELINE,
                        Player.COMMAND_GET_METADATA,
                        Player.COMMAND_GET_AUDIO_ATTRIBUTES,
                    )
                    .build(),
            )
            .build()
    }
    private val cast = Cast.getSingletonInstance(context).takeIf { castAvailable }
    private val remote = cast?.let {
        RemoteCastPlayer.Builder(context).setMediaItemConverter(CastSessionConverter).build()
    }
    private val audio = context.getSystemService(AudioManager::class.java)
    private var session: MediaSession? = null
    private var peer: CastPeer? = null
    private var connectionDeadline: Job? = null
    private var connecting: CastSession? = null
    private var route = RouteKind.NONE
    private var routeRevision = routeEpochs.incrementAndGet()
    private var routeName: String? = null
    private var issue: Issue? = null
    private var pending = false
    private var operation: QueueOperation? = null

    private fun showOperation(value: QueueOperation) {
        operation = value
        mutableState.value = state.value.copy(operation = value)
    }
    private var drafts = emptyList<QueueEntry>()
    private val phoneMedia = mutableMapOf<String, LocalMedia>()
    private var phoneWasPlaying = false
    private val phoneFallbacks = mutableSetOf<String>()
    private var castFallback: CastFallback? = null
    private var castCache: CastItemsCache? = null
    private var phoneShuffleOrder: List<String>? = null
    private var castShuffleOrder: List<Int>? = null
    private var resume: Remaining? = null
    private var observedAccount = currentAccount()
    private var observedScope = observedAccount?.castScope()
    private val reports = Channel<Pair<String, PlaybackReport>>(capacity = 64)
    private val reporting = PlaybackReports(android.os.SystemClock::elapsedRealtime) { event ->
        observedScope?.let { reports.trySend(it to event) }
    }
    private var closed = false

    private class LocalMedia(val entry: QueueEntry, val source: MediaSource, val report: ReportMedia)

    private class CastItemsCache(
        val peer: CastPeer,
        val accountScope: String?,
        val ids: List<Int>,
        val revision: Long,
        val items: List<ObservedCastItem>,
    )

    private class Insertion(val media: List<CastMedia>, val before: Int?)

    private class Remaining(
        val peer: CastPeer,
        val previousIds: List<Int>,
        val uncertain: Insertion,
        val remaining: List<Insertion>,
        val autoplayId: Int?,
    ) {
        fun confirmed(): Boolean = peer.active && (autoplayId == null || peer.currentId == autoplayId) &&
            peer.confirmsInsertion(previousIds, uncertain.before, uncertain.media)
    }

    private class CastFallback(
        val peer: CastPeer,
        val entry: QueueEntry,
        val shouldPlay: Boolean,
        val repeat: RepeatMode,
    )

    private val playerListener = object : Player.Listener {
        override fun onEvents(player: Player, events: Player.Events) = publish()

        override fun onPlayerError(error: PlaybackException) {
            if (route != RouteKind.LOCAL || local.playerError !== error) return
            issue = Issue.STREAM
            val id = local.currentMediaItem?.mediaId ?: return
            val direct = phoneMedia[id]?.report?.transcoded == false
            val unsupported = error.errorCode in listOf(
                PlaybackException.ERROR_CODE_DECODING_FORMAT_UNSUPPORTED,
                PlaybackException.ERROR_CODE_PARSING_CONTAINER_UNSUPPORTED,
                PlaybackException.ERROR_CODE_DECODER_INIT_FAILED,
            )
            if (!direct || !unsupported || settings.preferences.value.format == PlaybackFormat.MP3 || !phoneFallbacks.add(id)) return
            val shouldPlay = local.playWhenReady
            val revision = routeRevision
            scope.launch {
                yield()
                try {
                    runCommand {
                        if (revision != routeRevision || local.currentMediaItem?.mediaId != id || local.playerError !== error) return@runCommand
                        val current = phoneMedia[id]?.entry ?: return@runCommand
                        val fallback = preparePhone(listOf(current), PlaybackFormat.MP3).single()
                        requireRoute(revision)
                        if (local.currentMediaItem?.mediaId != id || local.playerError !== error) return@runCommand
                        val order = phoneEntries()
                        val index = order.indexOfFirst { it.id == id }
                        val position = local.currentPosition
                        val sources = order.map { if (it.id == id) fallback else phoneMedia.getValue(it.id) }
                        replacePhoneSources(sources, index, position, shouldPlay, local.repeatMode.toRepeat())
                    }
                } catch (_: ConductorException) {
                    issue = Issue.STREAM
                    publish()
                }
            }
        }
    }

    private val castListener = object : SessionManagerListener<CastSession> {
        override fun onSessionStarting(session: CastSession) = beginConnection(session)
        override fun onSessionStarted(session: CastSession, sessionId: String) = attach(session)
        override fun onSessionStartFailed(session: CastSession, error: Int) = connectionFailed(session, error)
        override fun onSessionEnding(session: CastSession) = Unit
        override fun onSessionEnded(session: CastSession, error: Int) {
            if (peer?.session !== session && connecting !== session) return
            if (BuildConfig.DEBUG) Log.d("ConductorCast", "Cast session ended: $error")
            disconnected()
        }
        override fun onSessionResuming(session: CastSession, sessionId: String) = beginConnection(session)
        override fun onSessionResumed(session: CastSession, wasSuspended: Boolean) = attach(session)
        override fun onSessionResumeFailed(session: CastSession, error: Int) = connectionFailed(session, error)
        override fun onSessionSuspended(session: CastSession, reason: Int) {
            if (peer?.session !== session && connecting !== session) return
            Log.w("ConductorCast", "Cast session suspended: $reason")
            discardPeer()
            connecting = session
            route = RouteKind.SUSPENDED
            awaitConnection(session)
            syncSession()
            publish()
        }
    }

    init {
        local.addListener(playerListener)
        remote?.addListener(playerListener)
        cast?.addSessionManagerListener(castListener)
        cast?.currentCastSession?.takeIf { it.isConnected }?.let(::attach)
        scope.launch {
            for ((accountScope, event) in reports) {
                if (accountScope != observedScope) continue
                try {
                    reporter.report(event)
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: Exception) {
                    // Server reporting can fail independently of playback.
                }
            }
        }
        scope.launch {
            account.state.collect {
                val updated = currentAccount()
                val previous = observedAccount
                if (updated?.castUrl != previous?.castUrl || (previous?.allowCastToken == true && updated?.allowCastToken != true) ||
                    updated?.allowHttp != previous?.allowHttp || updated?.serverUrl != previous?.serverUrl
                ) {
                    routeRevision = routeEpochs.incrementAndGet()
                    castFallback = null
                    resume = null
                }
                if (updated?.serverId != previous?.serverId || updated?.userId != previous?.userId) {
                    routeRevision = routeEpochs.incrementAndGet()
                    reporting.clear()
                    drafts = emptyList()
                    phoneMedia.clear()
                    phoneFallbacks.clear()
                    castFallback = null
                    resume = null
                    local.stop()
                    local.clearMediaItems()
                    phoneWasPlaying = false
                    observedScope = updated?.castScope()
                    if (updated == null && cast?.currentCastSession != null) {
                        disconnected()
                        cast.endCurrentSession(false)
                    }
                }
                observedAccount = updated
                publish()
            }
        }
    }

    fun createSession(activity: PendingIntent): MediaSession =
        MediaSession.Builder(context, sessionPlayer()).setSessionActivity(activity)
            .setCallback(object : MediaSession.Callback {
                override fun onConnect(session: MediaSession, controller: MediaSession.ControllerInfo): MediaSession.ConnectionResult {
                    if (!controller.isTrusted && controller.packageName != context.packageName) {
                        return MediaSession.ConnectionResult.reject()
                    }
                    val commands = Player.Commands.Builder()
                        .addAll(
                            Player.COMMAND_PLAY_PAUSE, Player.COMMAND_SEEK_IN_CURRENT_MEDIA_ITEM,
                            Player.COMMAND_SEEK_BACK, Player.COMMAND_SEEK_FORWARD,
                            Player.COMMAND_SEEK_TO_PREVIOUS, Player.COMMAND_SEEK_TO_NEXT,
                            Player.COMMAND_SEEK_TO_PREVIOUS_MEDIA_ITEM, Player.COMMAND_SEEK_TO_NEXT_MEDIA_ITEM,
                            Player.COMMAND_GET_CURRENT_MEDIA_ITEM, Player.COMMAND_GET_TIMELINE,
                            Player.COMMAND_GET_METADATA, Player.COMMAND_GET_AUDIO_ATTRIBUTES,
                            Player.COMMAND_GET_DEVICE_VOLUME, Player.COMMAND_SET_DEVICE_VOLUME_WITH_FLAGS,
                            Player.COMMAND_ADJUST_DEVICE_VOLUME_WITH_FLAGS,
                        )
                        .build()
                    return MediaSession.ConnectionResult.AcceptedResultBuilder(session, controller)
                        .setAvailablePlayerCommands(commands).build()
                }
            }).build().also { session = it }

    fun close() {
        if (closed) return
        closed = true
        routeRevision = routeEpochs.incrementAndGet()
        cast?.removeSessionManagerListener(castListener)
        peer?.close()
        remote?.removeListener(playerListener)
        local.removeListener(playerListener)
        scope.cancel()
        reports.close()
        remote?.release()
        local.release()
        idle.release()
    }

    private fun currentAccount(): Account? = (account.state.value as? AccountState.SignedIn)?.account

    private fun sessionPlayer(): Player = when (route) {
        RouteKind.LOCAL -> local
        RouteKind.CAST -> remote ?: idle
        else -> idle
    }

    private fun syncSession() {
        val session = session ?: return
        val player = sessionPlayer()
        if (session.player !== player) session.setPlayer(player)
    }

    private fun beginConnection(session: CastSession) {
        if (route == RouteKind.LOCAL) {
            phoneWasPlaying = local.playWhenReady
            local.pause()
        }
        discardPeer()
        connecting = session
        route = RouteKind.CONNECTING
        awaitConnection(session)
        routeName = session.castDevice?.friendlyName
        issue = null
        syncSession()
        publish()
    }

    private fun awaitConnection(session: CastSession) {
        connectionDeadline = scope.launch {
            delay(20_000)
            if (connecting !== session || route == RouteKind.CAST) return@launch
            disconnected()
            issue = Issue.CAST_CONNECTION_FAILED
            publish()
            if (cast?.currentCastSession === session) cast?.endCurrentSession(false)
        }
    }

    private fun attach(session: CastSession) {
        if (peer?.session === session) return
        val client = session.remoteMediaClient ?: return
        beginConnection(session)
        peer = CastPeer(session, client) {
            val connected = peer?.statusObserved == true
            if (connected && route == RouteKind.CONNECTING) {
                if (BuildConfig.DEBUG) Log.d("ConductorCast", "Cast receiver status received")
                routeRevision = routeEpochs.incrementAndGet()
                connectionDeadline?.cancel()
                route = RouteKind.CAST
                syncSession()
            }
            if (client.idleReason == MediaStatus.IDLE_REASON_ERROR && !pending) issue = Issue.STREAM
            maybeRetryCast()
            publish()
        }
        peer?.start()
        routeName?.let { name ->
            scope.launch {
                try {
                    settings.rememberRoute(name)
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: Exception) {
                    // The route hint is optional.
                }
            }
        }
    }

    private fun connectionFailed(session: CastSession, error: Int) {
        if (connecting !== session) return
        val reason = CastContext.getSharedInstance()?.getCastReasonCodeForCastStatusCode(error)
        Log.w("ConductorCast", "Cast session connection failed: $error reason: $reason")
        disconnected()
        issue = Issue.CAST_CONNECTION_FAILED
        publish()
    }

    private fun discardPeer() {
        connectionDeadline?.cancel()
        peer?.close()
        peer = null
        routeRevision = routeEpochs.incrementAndGet()
        resume = null
        castFallback = null
        castCache = null
        castShuffleOrder = null
    }

    private fun disconnected() {
        discardPeer()
        connecting = null
        route = RouteKind.NONE
        routeName = null
        local.pause()
        syncSession()
        publish()
    }

    private fun requireRoute(expected: Long) {
        if (closed || routeRevision != expected) throw ConductorException(Issue.ROUTE_CHANGED)
    }

    private fun requireReadyPeer(): CastPeer = peer?.takeIf { route == RouteKind.CAST && it.active && it.statusObserved }
        ?: throw ConductorException(Issue.NO_ROUTE)

    private fun requireAccount(): Account = currentAccount() ?: throw ConductorException(Issue.EXPIRED)

    private fun occurrences(tracks: List<Track>): List<QueueEntry> =
        tracks.map { QueueEntry(UUID.randomUUID().toString(), it) }

    private fun phoneEntries(): List<QueueEntry> =
        (0 until local.mediaItemCount).mapNotNull { phoneMedia[local.getMediaItemAt(it).mediaId]?.entry }

    private fun castItems(peer: CastPeer, ids: List<Int>): List<ObservedCastItem> {
        val scope = observedScope
        val cached = castCache
        if (cached != null && cached.peer === peer && cached.accountScope == scope &&
            cached.ids == ids && cached.revision == peer.metadataRevision
        ) return cached.items
        val occurrences = mutableSetOf<String>()
        val items = ids.take(MAX_CAST_QUEUE).map { id ->
            val media = peer.mediaById[id]?.observe(id, observedAccount, scope)
            when {
                media == null -> ObservedCastItem(QueueEntry("cast-$id", Track("", ""), id), false, null)
                occurrences.add(media.entry.id) -> media
                else -> ObservedCastItem(media.entry.copy(id = "${media.entry.id}:$id"), false, null)
            }
        }
        castCache = CastItemsCache(peer, scope, ids, peer.metadataRevision, items)
        return items
    }

    private suspend fun <T> runCommand(
        showPending: Boolean = true,
        requireSameTrack: Boolean = false,
        block: suspend () -> T,
    ): T =
        withContext(Dispatchers.Main.immediate) {
            mutations.onPlaybackTarget({ state.value }, requireSameTrack) {
                if (closed) throw ConductorException(Issue.NO_ROUTE)
                if (showPending) pending = true
                issue = null
                if (showPending) publish()
                try {
                    block()
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (failure: ConductorException) {
                    issue = failure.issue
                    throw failure
                } catch (_: Exception) {
                    issue = Issue.PLAYBACK
                    throw ConductorException(Issue.PLAYBACK)
                } finally {
                    operation = null
                    if (showPending) pending = false
                    publish()
                }
            }
        }

    override suspend fun selectPhone(transfer: Boolean) = runCommand {
        requireAccount()
        if (route == RouteKind.LOCAL) return@runCommand
        if (transfer) {
            val activePeer = requireReadyPeer()
            val snapshot = state.value
            if (!snapshot.queueEditable || !snapshot.queueComplete || snapshot.current == null) {
                throw ConductorException(Issue.QUEUE_PARTIAL)
            }
            val expected = routeRevision
            val tracks = snapshot.queue.map { it.copy(receiverId = null) }
            val sources = preparePhone(tracks)
            requireRoute(expected)
            if (activePeer.ids != snapshot.queue.mapNotNull(QueueEntry::receiverId) ||
                activePeer.currentId != snapshot.current.receiverId
            ) throw ConductorException(Issue.QUEUE_CHANGED)
            val shouldPlay = activePeer.client.isPlaying || activePeer.client.isBuffering
            val ids = snapshot.queue.mapNotNull(QueueEntry::receiverId)
            if (shouldPlay) activePeer.pauseForTransfer(ids, snapshot.current.receiverId)
            requireRoute(expected)
            if (activePeer.ids != ids || activePeer.currentId != snapshot.current.receiverId) {
                throw ConductorException(Issue.QUEUE_CHANGED)
            }
            val position = activePeer.client.approximateStreamPosition.coerceAtLeast(0)
            disconnected()
            cast?.endCurrentSession(false)
            chooseLocal()
            startPhone(sources, tracks.indexOfFirst { it.id == snapshot.current.id }, position, shouldPlay, snapshot.repeat)
        } else {
            if (route != RouteKind.NONE) {
                disconnected()
                cast?.endCurrentSession(false)
            }
            chooseLocal()
        }
    }

    private fun chooseLocal() {
        routeRevision = routeEpochs.incrementAndGet()
        route = RouteKind.LOCAL
        routeName = null
        syncSession()
    }

    override suspend fun transferToCast() = runCommand {
        val activePeer = requireReadyPeer()
        if (activePeer.ids.isNotEmpty() || activePeer.client.hasMediaSession()) throw ConductorException(Issue.QUEUE_CHANGED)
        val entries = phoneEntries()
        if (entries.isEmpty()) throw ConductorException(Issue.NO_ROUTE)
        val expected = routeRevision
        val oldIds = activePeer.ids
        val batches = prepareCast(entries)
        requireRoute(expected)
        if (activePeer.ids != oldIds || activePeer.client.hasMediaSession()) throw ConductorException(Issue.QUEUE_CHANGED)
        val index = local.currentMediaItemIndex.coerceIn(entries.indices)
        launchCast(activePeer, batches, entries[index], local.currentPosition, phoneWasPlaying, local.repeatMode.toRepeat())
        local.clearMediaItems()
        phoneMedia.clear()
    }

    override suspend fun disconnectCast(stop: Boolean) = runCommand {
        if (route !in listOf(RouteKind.CAST, RouteKind.CONNECTING, RouteKind.SUSPENDED)) return@runCommand
        disconnected()
        cast?.endCurrentSession(stop)
    }

    override suspend fun play(
        tracks: List<Track>,
        startIndex: Int,
        shuffle: Boolean,
        replaceConfirmed: Boolean,
        expectedRouteEpoch: Long?,
    ) = runCommand {
        expectedRouteEpoch?.let(::requireRoute)
        if (tracks.isEmpty() || startIndex !in tracks.indices) throw ConductorException(Issue.NOT_FOUND)
        val revision = routeRevision
        val (entries, index) = shuffledSelection(occurrences(tracks), startIndex, shuffle)
        when (route) {
            RouteKind.LOCAL -> {
                if (!replaceConfirmed && (local.mediaItemCount != 0 || drafts.isNotEmpty())) throw ConductorException(Issue.QUEUE_CHANGED)
                val sources = preparePhone(entries)
                requireRoute(revision)
                startPhone(sources, index, 0, true, RepeatMode.OFF)
            }

            RouteKind.CAST -> {
                val activePeer = requireReadyPeer()
                val ids = activePeer.ids
                val current = activePeer.currentId
                if (!replaceConfirmed && (ids.isNotEmpty() || activePeer.client.hasMediaSession())) {
                    throw ConductorException(Issue.QUEUE_CHANGED)
                }
                val selected = entries[index]
                val timing = if (BuildConfig.DEBUG) {
                    CastStartTiming(revision, selected.id, entries.size, SystemClock.elapsedRealtime())
                } else null
                castStartTiming = timing
                try {
                    val batches = prepareCast(entries)
                    timing?.record("prepared", batches.size)
                    requireRoute(revision)
                    if (activePeer.ids != ids || activePeer.currentId != current) throw ConductorException(Issue.QUEUE_CHANGED)
                    launchCast(activePeer, batches, selected, 0, true, RepeatMode.OFF)
                    timing?.record("queue acknowledged and play sent", batches.size)
                    Unit
                } catch (failure: Exception) {
                    if (castStartTiming == timing) castStartTiming = null
                    throw failure
                }
            }

            else -> throw ConductorException(Issue.NO_ROUTE)
        }
    }

    override suspend fun enqueue(tracks: List<Track>, next: Boolean, expectedRouteEpoch: Long?) = runCommand {
        expectedRouteEpoch?.let(::requireRoute)
        if (tracks.isEmpty()) return@runCommand
        requireAccount()
        val entries = occurrences(tracks)
        val revision = routeRevision
        when (route) {
            RouteKind.LOCAL -> {
                if (local.mediaItemCount == 0) {
                    drafts = if (next) entries + drafts else drafts + entries
                } else {
                    val prepared = preparePhone(entries)
                    requireRoute(revision)
                    val index = if (next) local.currentMediaItemIndex + 1 else local.mediaItemCount
                    prepared.forEach { phoneMedia[it.entry.id] = it }
                    local.addMediaSources(index, prepared.map(LocalMedia::source))
                    phoneShuffleOrder = null
                }
            }

            RouteKind.CAST -> {
                val activePeer = requireReadyPeer()
                val ids = activePeer.ids
                if (ids.isEmpty() && !activePeer.client.hasMediaSession()) {
                    drafts = if (next) entries + drafts else drafts + entries
                } else {
                    if (!state.value.queueEditable) throw ConductorException(Issue.QUEUE_PARTIAL)
                    if (ids.size + entries.size > MAX_CAST_QUEUE) throw ConductorException(Issue.QUEUE_LIMIT)
                    val batches = prepareCast(entries)
                    requireRoute(revision)
                    if (activePeer.ids != ids) throw ConductorException(Issue.QUEUE_CHANGED)
                    val index = activePeer.currentId?.let(ids::indexOf) ?: -1
                    val before = if (next && index >= 0) ids.getOrNull(index + 1) else null
                    submitBatches(activePeer, batches.map { Insertion(it, before) })
                    castShuffleOrder = null
                }
            }

            RouteKind.NONE -> drafts = if (next) entries + drafts else drafts + entries
            else -> throw ConductorException(Issue.NO_ROUTE)
        }
    }

    override suspend fun togglePlay(expectedRouteEpoch: Long?) = runCommand {
        expectedRouteEpoch?.let(::requireRoute)
        val revision = routeRevision
        when (route) {
            RouteKind.LOCAL -> when {
                local.mediaItemCount == 0 && drafts.isNotEmpty() -> {
                    val sources = preparePhone(drafts)
                    requireRoute(revision)
                    startPhone(sources, 0, 0, true, RepeatMode.OFF)
                }
                local.mediaItemCount == 0 -> throw ConductorException(Issue.NOT_FOUND)
                local.playWhenReady && local.playbackState in listOf(Player.STATE_BUFFERING, Player.STATE_READY) -> local.pause()
                else -> {
                    if (local.playbackState == Player.STATE_ENDED) local.seekToDefaultPosition(0)
                    if (local.playbackState == Player.STATE_IDLE) local.prepare()
                    local.play()
                }
            }

            RouteKind.CAST -> {
                val activePeer = requireReadyPeer()
                if (activePeer.ids.isEmpty() && !activePeer.client.hasMediaSession()) {
                    if (drafts.isEmpty()) throw ConductorException(Issue.NOT_FOUND)
                    val selected = drafts.first()
                    val batches = prepareCast(drafts)
                    requireRoute(revision)
                    if (activePeer.ids.isNotEmpty() || activePeer.client.hasMediaSession()) throw ConductorException(Issue.QUEUE_CHANGED)
                    launchCast(activePeer, batches, selected, 0, true, RepeatMode.OFF)
                } else if (activePeer.client.isPlaying || activePeer.client.isBuffering) {
                    activePeer.command { pause() }
                } else {
                    activePeer.command { play() }
                }
            }

            else -> throw ConductorException(Issue.NO_ROUTE)
        }
    }

    override suspend fun previous() = runCommand {
        when (route) {
            RouteKind.LOCAL -> local.seekToPrevious()
            RouteKind.CAST -> requireReadyPeer().command { queuePrev(null) }
            else -> throw ConductorException(Issue.NO_ROUTE)
        }
    }

    override suspend fun next() = runCommand {
        when (route) {
            RouteKind.LOCAL -> local.seekToNext()
            RouteKind.CAST -> requireReadyPeer().command { queueNext(null) }
            else -> throw ConductorException(Issue.NO_ROUTE)
        }
    }

    override suspend fun seek(positionMs: Long) = runCommand(showPending = false, requireSameTrack = true) {
        val snapshot = state.value
        if (!snapshot.canSeek) throw ConductorException(Issue.UNSUPPORTED)
        val position = positionMs.coerceIn(0, snapshot.durationMs)
        when (route) {
            RouteKind.LOCAL -> local.seekTo(position)
            RouteKind.CAST -> requireReadyPeer().command { seek(MediaSeekOptions.Builder().setPosition(position).build()) }
            else -> throw ConductorException(Issue.NO_ROUTE)
        }
        if (snapshot.routeEpoch == routeRevision && snapshot.current?.id == state.value.current?.id) {
            reporting.seek(position)
        }
    }

    override suspend fun jump(entryId: String) = runCommand {
        val draftIndex = drafts.indexOfFirst { it.id == entryId }
        if (draftIndex >= 0 && state.value.queue == drafts) {
            val revision = routeRevision
            val selection = drafts
            when (route) {
                RouteKind.LOCAL -> {
                    val sources = preparePhone(selection)
                    requireRoute(revision)
                    startPhone(sources, draftIndex, 0, true, RepeatMode.OFF)
                }
                RouteKind.CAST -> {
                    val active = requireReadyPeer()
                    val batches = prepareCast(selection)
                    requireRoute(revision)
                    if (active.ids.isNotEmpty() || active.client.hasMediaSession()) throw ConductorException(Issue.QUEUE_CHANGED)
                    launchCast(active, batches, selection[draftIndex], 0, true, RepeatMode.OFF)
                }
                else -> throw ConductorException(Issue.NO_ROUTE)
            }
            return@runCommand
        }
        when (route) {
            RouteKind.LOCAL -> {
                val index = phoneEntries().indexOfFirst { it.id == entryId }
                if (index < 0) throw ConductorException(Issue.NOT_FOUND)
                local.seekToDefaultPosition(index)
            }
            RouteKind.CAST -> {
                val activePeer = requireReadyPeer()
                val id = castId(entryId)
                if (id !in activePeer.ids) throw ConductorException(Issue.QUEUE_CHANGED)
                activePeer.command { queueJumpToItem(id, null) }
            }
            else -> throw ConductorException(Issue.NO_ROUTE)
        }
    }

    override suspend fun move(entryId: String, toIndex: Int) = runCommand {
        val snapshot = state.value
        val from = snapshot.queue.indexOfFirst { it.id == entryId }
        if (from < 0 || toIndex !in snapshot.queue.indices) throw ConductorException(Issue.NOT_FOUND)
        if (from == toIndex) return@runCommand
        when {
            snapshot.queue.all { it.receiverId == null } && (route != RouteKind.LOCAL || local.mediaItemCount == 0) ->
                drafts = drafts.moved(from, toIndex)
            route == RouteKind.LOCAL -> {
                local.moveMediaItem(from, toIndex)
                phoneShuffleOrder = null
            }
            route == RouteKind.CAST -> {
                val activePeer = requireReadyPeer()
                val moving = castId(entryId)
                val newOrder = activePeer.ids.moved(from, toIndex)
                val anchor = newOrder.getOrNull(toIndex + 1) ?: MediaQueueItem.INVALID_ITEM_ID
                activePeer.command { queueReorderItems(intArrayOf(moving), anchor, null) }
                activePeer.waitForOrder(newOrder)
                castShuffleOrder = null
            }
            else -> throw ConductorException(Issue.NO_ROUTE)
        }
    }

    override suspend fun remove(entryId: String) = runCommand {
        val snapshot = state.value
        val index = snapshot.queue.indexOfFirst { it.id == entryId }
        if (index < 0) throw ConductorException(Issue.NOT_FOUND)
        when {
            snapshot.queue[index].receiverId == null && (route != RouteKind.LOCAL || local.mediaItemCount == 0) ->
                drafts = drafts.filterNot { it.id == entryId }
            route == RouteKind.LOCAL -> {
                local.removeMediaItem(index)
                phoneMedia.remove(entryId)
                phoneShuffleOrder = null
            }
            route == RouteKind.CAST -> {
                val activePeer = requireReadyPeer()
                val id = castId(entryId)
                val expected = activePeer.ids - id
                activePeer.command { queueRemoveItem(id, null) }
                activePeer.waitForOrder(expected)
                castShuffleOrder = null
            }
            else -> throw ConductorException(Issue.NO_ROUTE)
        }
    }

    override suspend fun clearUpcoming() = runCommand {
        val snapshot = state.value
        val currentIndex = snapshot.queue.indexOfFirst { it.id == snapshot.current?.id }
        if (currentIndex < 0) {
            if (snapshot.queue.all { it.receiverId == null } && (route != RouteKind.LOCAL || local.mediaItemCount == 0)) {
                drafts = emptyList()
            }
            return@runCommand
        }
        when (route) {
            RouteKind.LOCAL -> {
                local.removeMediaItems(currentIndex + 1, local.mediaItemCount)
                snapshot.queue.drop(currentIndex + 1).forEach { phoneMedia.remove(it.id) }
                phoneShuffleOrder = null
            }
            RouteKind.CAST -> {
                if (!snapshot.queueEditable) throw ConductorException(Issue.QUEUE_PARTIAL)
                val activePeer = requireReadyPeer()
                val expected = activePeer.ids.take(currentIndex + 1)
                val remove = activePeer.ids.drop(currentIndex + 1).toIntArray()
                if (remove.isNotEmpty()) {
                    activePeer.command { queueRemoveItems(remove, null) }
                    activePeer.waitForOrder(expected)
                }
                castShuffleOrder = null
            }
            else -> throw ConductorException(Issue.NO_ROUTE)
        }
    }

    override suspend fun setRepeat(mode: RepeatMode) = runCommand {
        when (route) {
            RouteKind.LOCAL -> local.repeatMode = mode.playerRepeat()
            RouteKind.CAST -> requireReadyPeer().command { queueSetRepeatMode(mode.castRepeat(), null) }
            else -> throw ConductorException(Issue.NO_ROUTE)
        }
    }

    override suspend fun setShuffle(enabled: Boolean) = runCommand {
        when (route) {
            RouteKind.LOCAL -> {
                val entries = phoneEntries().map(QueueEntry::id)
                val start = local.currentMediaItemIndex + 1
                val original = phoneShuffleOrder
                if (enabled == (original != null) || start !in 0..entries.size) return@runCommand
                val upcoming = entries.drop(start)
                val revised = if (enabled) upcoming.shuffled() else original.orEmpty().filter(upcoming.toHashSet()::contains)
                if (revised != upcoming) {
                    val sources = revised.map { phoneMedia.getValue(it).source }
                    // Leave the active source and its buffered position intact.
                    local.removeMediaItems(start, entries.size)
                    local.addMediaSources(sources)
                }
                phoneShuffleOrder = if (enabled) upcoming else null
            }
            RouteKind.CAST -> {
                if (!state.value.queueEditable) throw ConductorException(Issue.QUEUE_PARTIAL)
                val activePeer = requireReadyPeer()
                val receiverRepeat = activePeer.client.mediaStatus?.queueRepeatMode
                val receiverShuffle = receiverRepeat == MediaStatus.REPEAT_MODE_REPEAT_ALL_AND_SHUFFLE
                if (!enabled && receiverShuffle) {
                    activePeer.command { queueSetRepeatMode(MediaStatus.REPEAT_MODE_REPEAT_ALL, null) }
                }
                val ids = activePeer.ids
                val start = (activePeer.currentId?.let(ids::indexOf) ?: -1) + 1
                if (start == 0 || enabled == (castShuffleOrder != null)) return@runCommand
                val upcoming = ids.drop(start)
                val original = castShuffleOrder.orEmpty()
                val revised = if (enabled) upcoming.shuffled() else {
                    original.filter(upcoming.toHashSet()::contains) + upcoming.filterNot(original.toHashSet()::contains)
                }
                if (revised.isNotEmpty()) {
                    activePeer.command { queueReorderItems(revised.toIntArray(), MediaQueueItem.INVALID_ITEM_ID, null) }
                    activePeer.waitForOrder(ids.take(start) + revised)
                }
                castShuffleOrder = if (enabled) upcoming else null
            }
            else -> throw ConductorException(Issue.NO_ROUTE)
        }
    }

    override suspend fun setVolume(volume: Float) = runCommand(showPending = false) {
        if (!volume.isFinite()) return@runCommand
        val value = volume.coerceIn(0f, 1f)
        when (route) {
            RouteKind.LOCAL -> {
                if (audio.isVolumeFixed) throw ConductorException(Issue.UNSUPPORTED)
                audio.setStreamVolume(AudioManager.STREAM_MUSIC, (value * audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC)).roundToInt(), 0)
            }
            RouteKind.CAST -> requireReadyPeer().session.setVolume(value.toDouble())
            else -> throw ConductorException(Issue.NO_ROUTE)
        }
    }

    override suspend fun setMuted(muted: Boolean) = runCommand(showPending = false) {
        when (route) {
            RouteKind.LOCAL -> {
                if (audio.isVolumeFixed) throw ConductorException(Issue.UNSUPPORTED)
                audio.adjustStreamVolume(AudioManager.STREAM_MUSIC, if (muted) AudioManager.ADJUST_MUTE else AudioManager.ADJUST_UNMUTE, 0)
            }
            RouteKind.CAST -> requireReadyPeer().session.setMute(muted)
            else -> throw ConductorException(Issue.NO_ROUTE)
        }
    }

    override suspend fun resumeQueue() = runCommand {
        showOperation(QueueOperation.RECONCILING)
        val plan = resume ?: throw ConductorException(Issue.QUEUE_CHANGED)
        val activePeer = requireReadyPeer()
        if (activePeer !== plan.peer || !plan.confirmed()) throw ConductorException(Issue.QUEUE_CHANGED)
        submitBatches(activePeer, plan.remaining, plan.autoplayId)
    }

    private fun castId(id: String): Int {
        if (!state.value.queueEditable) throw ConductorException(Issue.QUEUE_PARTIAL)
        return state.value.queue.firstOrNull { it.id == id }?.receiverId
            ?: throw ConductorException(Issue.QUEUE_CHANGED)
    }

    private suspend fun preparePhone(
        entries: List<QueueEntry>,
        format: PlaybackFormat = settings.preferences.value.format,
    ): List<LocalMedia> {
        requireAccount()
        return withContext(Dispatchers.Default) {
            entries.map { entry ->
                val stream = resolver.resolve(entry.track, StreamRoute.LOCAL, format)
                val media = MediaItem.Builder().setMediaId(entry.id).setUri(stream.url).setMimeType(stream.mimeType)
                    .setMediaMetadata(
                        MediaMetadata.Builder().setTitle(entry.track.title).setArtist(entry.track.artist)
                            .setAlbumTitle(entry.track.album).setMediaType(MediaMetadata.MEDIA_TYPE_MUSIC).build(),
                    ).build()
                val factory = OkHttpDataSource.Factory(localClient).setDefaultRequestProperties(stream.headers)
                LocalMedia(
                    entry,
                    ProgressiveMediaSource.Factory(factory).createMediaSource(media),
                    ReportMedia(stream.mediaSourceId, stream.playSessionId, stream.transcoded),
                )
            }
        }
    }

    private fun startPhone(media: List<LocalMedia>, index: Int, position: Long, shouldPlay: Boolean, repeat: RepeatMode) {
        phoneShuffleOrder = null
        phoneFallbacks.clear()
        drafts = emptyList()
        replacePhoneSources(media, index, position, shouldPlay, repeat)
    }

    private fun replacePhoneSources(media: List<LocalMedia>, index: Int, position: Long, shouldPlay: Boolean, repeat: RepeatMode) {
        local.pause()
        phoneMedia.clear()
        media.forEach { phoneMedia[it.entry.id] = it }
        local.setMediaSources(media.map(LocalMedia::source), index, position)
        local.repeatMode = repeat.playerRepeat()
        local.prepare()
        if (shouldPlay) local.play()
    }

    private suspend fun prepareCast(entries: List<QueueEntry>): List<List<CastMedia>> {
        showOperation(QueueOperation.PREPARING)
        if (entries.size > MAX_CAST_QUEUE) throw ConductorException(Issue.QUEUE_LIMIT)
        val scope = requireAccount().castScope()
        val format = settings.preferences.value.format
        return withContext(Dispatchers.Default) {
            val media = entries.map {
                castMedia(it, resolver.resolve(it.track, StreamRoute.CAST, format), scope, reportingOwner)
            }
            castBatches(media, CastMedia::encodedBytes)
        }
    }

    private suspend fun launchCast(
        activePeer: CastPeer,
        batches: List<List<CastMedia>>,
        selected: QueueEntry,
        position: Long,
        shouldPlay: Boolean,
        repeat: RepeatMode,
    ) {
        val batchIndex = batches.indexOfFirst { batch -> batch.any { it.occurrence == selected.id } }
        val first = batches[batchIndex]
        val before = batches.take(batchIndex)
        val after = batches.drop(batchIndex + 1)
        resume = null
        castShuffleOrder = null
        castFallback = if (batches.size == 1 && first.size == 1 && !first.single().transcoded &&
            settings.preferences.value.format == PlaybackFormat.AUTO
        ) {
            CastFallback(activePeer, selected, shouldPlay, repeat)
        } else {
            null
        }
        val revision = routeRevision
        showOperation(QueueOperation.WAITING)
        activePeer.load(first, first.indexOfFirst { it.occurrence == selected.id }, position, repeat, false)
        requireRoute(revision)
        drafts = emptyList()
        val firstId = activePeer.ids.firstOrNull() ?: throw ConductorException(Issue.QUEUE_CHANGED)
        val expectedCurrent = activePeer.currentId ?: throw ConductorException(Issue.QUEUE_CHANGED)
        val insertions = before.map { Insertion(it, firstId) } + after.map { Insertion(it, before = null) }
        submitBatches(activePeer, insertions, expectedCurrent.takeIf { shouldPlay })
    }

    private suspend fun submitBatches(
        activePeer: CastPeer,
        insertions: List<Insertion>,
        autoplayId: Int? = null,
    ) {
        val revision = routeRevision
        resume = null
        if (insertions.isNotEmpty()) showOperation(QueueOperation.ADDING)
        insertions.forEachIndexed { index, insertion ->
            requireRoute(revision)
            val prior = activePeer.ids
            try {
                activePeer.insert(insertion.media, insertion.before)
            } catch (failure: ConductorException) {
                // Keep the unsent suffix only. A timed-out or rejected command is never repeated.
                // Resume becomes available if the receiver later confirms where the batch landed.
                val tail = insertions.drop(index + 1)
                if (activePeer.active && revision == routeRevision && (tail.isNotEmpty() || autoplayId != null)) {
                    resume = Remaining(activePeer, prior, insertion, tail, autoplayId)
                }
                throw failure
            }
        }
        requireRoute(revision)
        if (autoplayId != null) {
            if (activePeer.currentId != autoplayId) throw ConductorException(Issue.QUEUE_CHANGED)
            showOperation(QueueOperation.WAITING)
            activePeer.command { play() }
        }
    }

    private fun maybeRetryCast() {
        val candidate = castFallback ?: return
        val activePeer = candidate.peer
        val code = activePeer.mediaErrorCode
        if (code != MediaError.DetailedErrorCode.MEDIA_DECODE && code != MediaError.DetailedErrorCode.MEDIA_SRC_NOT_SUPPORTED) return
        val revision = routeRevision
        val currentId = activePeer.currentId ?: return
        val confirmed = listOf(currentId)
        if (activePeer.ids != confirmed || activePeer.mediaById[currentId]?.contentId != candidate.entry.id) return
        castFallback = null
        scope.launch {
            yield()
            try {
                runCommand {
                    requireRoute(revision)
                    if (activePeer.ids != confirmed || activePeer.currentId != currentId || activePeer.client.isPlaying) return@runCommand
                    val format = resolver.resolve(candidate.entry.track, StreamRoute.CAST, PlaybackFormat.MP3)
                    requireRoute(revision)
                    if (activePeer.ids != confirmed || activePeer.currentId != currentId || activePeer.client.isPlaying) return@runCommand
                    val fallback = castMedia(candidate.entry, format, requireAccount().castScope(), reportingOwner)
                    if (fallback.encodedBytes > CAST_MESSAGE_BUDGET) throw ConductorException(Issue.QUEUE_LIMIT)
                    val position = activePeer.client.approximateStreamPosition.coerceAtLeast(0)
                    activePeer.load(listOf(fallback), 0, position, candidate.repeat, candidate.shouldPlay)
                    drafts = emptyList()
                }
            } catch (_: ConductorException) {
                issue = Issue.STREAM
                publish()
            }
        }
    }

    private class CastStartTiming(
        val revision: Long,
        val entry: String,
        private val tracks: Int,
        private val startedAt: Long,
    ) {
        fun record(phase: String, batches: Int? = null) {
            val elapsed = SystemClock.elapsedRealtime() - startedAt
            val batchCount = batches?.let { " batches=$it" }.orEmpty()
            if (BuildConfig.DEBUG) Log.d("ConductorTiming", "Cast start $phase tracks=$tracks$batchCount elapsedMs=$elapsed")
        }
    }

    private var castStartTiming: CastStartTiming? = null
    private var tickerJob: Job? = null

    private fun publish() {
        if (closed) return
        val currentPeer = peer
        val snapshot = when {
            route == RouteKind.CAST && currentPeer != null -> castState(currentPeer)
            route == RouteKind.LOCAL -> localState()
            else -> PlaybackState(route = route, routeName = routeName, queue = drafts, queueEditable = route == RouteKind.NONE)
        }.copy(
            issue = issue ?: if (cast?.castContextLoadFailure != null && route == RouteKind.CONNECTING) Issue.CAST_UNAVAILABLE else null,
            pending = pending,
            operation = operation,
            castAvailable = castAvailable && cast?.castContextLoadFailure == null,
            routeEpoch = routeRevision,
        )
        castStartTiming?.let { timing ->
            if (timing.revision != routeRevision) {
                castStartTiming = null
            } else if (snapshot.current?.id == timing.entry && snapshot.status == PlayStatus.PLAYING) {
                timing.record("receiver playing")
                castStartTiming = null
            }
        }
        mutableState.value = snapshot
        observePlayback(snapshot)
        updateTicker(snapshot)
    }

    private fun updateTicker(snapshot: PlaybackState) {
        val activePlayback = snapshot.status == PlayStatus.PLAYING || snapshot.status == PlayStatus.BUFFERING
        val needsTick = (snapshot.route == RouteKind.LOCAL && activePlayback) ||
            (snapshot.route == RouteKind.CAST && (activePlayback || peer?.hasUnfetchedItems() == true))
        if (needsTick) {
            if (tickerJob?.isActive != true) {
                tickerJob = scope.launch {
                    mutableState.subscriptionCount.map { it > 0 }.distinctUntilChanged().collectLatest { visible ->
                        if (visible) updatePosition()
                        while (true) {
                            val fetching = route == RouteKind.CAST && peer?.hasUnfetchedItems() == true
                            delay(if (visible || fetching) 500L else 15_000L)
                            if (route == RouteKind.CAST && peer?.hasUnfetchedItems() == true) {
                                peer?.refresh()
                            } else {
                                updatePosition()
                            }
                        }
                    }
                }
            }
        } else {
            tickerJob?.cancel()
            tickerJob = null
        }
    }

    private fun updatePosition() {
        val snapshot = state.value
        val position = when (snapshot.route) {
            RouteKind.LOCAL -> local.currentPosition
            RouteKind.CAST -> peer?.client?.approximateStreamPosition ?: return
            else -> return
        }
        val updated = snapshot.copy(positionMs = position.coerceAtLeast(0))
        mutableState.value = updated
        observePlayback(updated)
    }

    private fun localState(): PlaybackState {
        val entries = phoneEntries()
        val current = phoneMedia[local.currentMediaItem?.mediaId]?.entry
        val duration = local.duration.takeIf { it > 0 } ?: current?.track?.durationMs ?: 0
        val volume = if (audio.isVolumeFixed) null else {
            audio.getStreamVolume(AudioManager.STREAM_MUSIC).toFloat() /
                audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC).coerceAtLeast(1)
        }
        return PlaybackState(
            route = RouteKind.LOCAL,
            queue = entries.ifEmpty { drafts },
            current = current,
            status = when {
                local.isPlaying -> PlayStatus.PLAYING
                local.playbackState == Player.STATE_BUFFERING -> PlayStatus.BUFFERING
                local.playbackState == Player.STATE_READY -> PlayStatus.PAUSED
                local.playbackState == Player.STATE_ENDED -> PlayStatus.ENDED
                else -> PlayStatus.IDLE
            },
            positionMs = local.currentPosition.coerceAtLeast(0),
            durationMs = duration,
            repeat = local.repeatMode.toRepeat(),
            shuffle = phoneShuffleOrder != null,
            canPlay = entries.isNotEmpty() || drafts.isNotEmpty(),
            canSeek = current != null && duration > 0 && local.isCurrentMediaItemSeekable,
            canPrevious = current != null && local.isCommandAvailable(Player.COMMAND_SEEK_TO_PREVIOUS),
            canNext = local.hasNextMediaItem(),
            volume = volume,
            muted = volume?.let { audio.isStreamMute(AudioManager.STREAM_MUSIC) },
        )
    }

    private fun castState(peer: CastPeer): PlaybackState {
        val ids = peer.ids
        val items = castItems(peer, ids)
        val currentId = peer.currentId
        val current = items.firstOrNull { it.entry.receiverId == currentId }
            ?: currentId?.let { id -> peer.mediaById[id]?.observe(id, observedAccount, observedScope) }
        val active = peer.client.hasMediaSession()
        val complete = ids.size == items.size && ids.all(peer.mediaById::containsKey) &&
            (!active || (currentId != null && currentId in ids))
        val index = currentId?.let(ids::indexOf) ?: -1
        val duration = peer.client.streamDuration.takeIf { it > 0 } ?: current?.entry?.track?.durationMs ?: 0
        val repeat = peer.client.mediaStatus?.queueRepeatMode
        val repeatsAll = repeat == MediaStatus.REPEAT_MODE_REPEAT_ALL ||
            repeat == MediaStatus.REPEAT_MODE_REPEAT_ALL_AND_SHUFFLE
        val volume = runCatching { peer.session.volume.toFloat() }.getOrNull()
            ?.takeIf(Float::isFinite)?.coerceIn(0f, 1f)
        return PlaybackState(
            route = RouteKind.CAST, routeName = routeName,
            queue = if (ids.isEmpty() && !active) drafts else items.map(ObservedCastItem::entry),
            totalQueueSize = ids.size.takeIf { active || ids.isNotEmpty() },
            queueComplete = complete,
            queueEditable = complete && items.all(ObservedCastItem::owned),
            current = current?.entry,
            status = when {
                peer.client.isPlaying -> PlayStatus.PLAYING
                peer.client.isBuffering -> PlayStatus.BUFFERING
                peer.client.isPaused -> PlayStatus.PAUSED
                peer.client.idleReason == MediaStatus.IDLE_REASON_FINISHED -> PlayStatus.ENDED
                else -> PlayStatus.IDLE
            },
            positionMs = peer.client.approximateStreamPosition.coerceAtLeast(0),
            durationMs = duration,
            repeat = when (repeat) {
                MediaStatus.REPEAT_MODE_REPEAT_ALL, MediaStatus.REPEAT_MODE_REPEAT_ALL_AND_SHUFFLE -> RepeatMode.ALL
                MediaStatus.REPEAT_MODE_REPEAT_SINGLE -> RepeatMode.ONE
                else -> RepeatMode.OFF
            },
            shuffle = castShuffleOrder != null || repeat == MediaStatus.REPEAT_MODE_REPEAT_ALL_AND_SHUFFLE,
            canPlay = current != null || (ids.isEmpty() && !active && drafts.isNotEmpty()),
            canTransferToCast = complete && !active && ids.isEmpty() && local.mediaItemCount > 0,
            canSeek = current != null && duration > 0 && remote?.isCommandAvailable(Player.COMMAND_SEEK_IN_CURRENT_MEDIA_ITEM) == true,
            canPrevious = index > 0 || (index == 0 && ids.size > 1 && repeatsAll),
            canNext = index >= 0 && (index < ids.lastIndex || (ids.size > 1 && repeatsAll)),
            volume = volume,
            muted = volume?.let { runCatching { peer.session.isMute }.getOrNull() },
            canResumeQueue = resume?.let { it.peer === peer && it.confirmed() } == true,
        )
    }

    private fun observePlayback(snapshot: PlaybackState) {
        val owner = observedAccount
        val active = currentAccount()
        if (owner == null || active?.serverId != owner.serverId || active.userId != owner.userId) return
        val entry = snapshot.current?.takeIf {
            it.track.id.isNotBlank() && (it.track.serverId == null || it.track.serverId == owner.serverId)
        }
        val playbackRoute = when (snapshot.route) {
            RouteKind.LOCAL -> StreamRoute.LOCAL
            RouteKind.CAST -> StreamRoute.CAST
            else -> null
        }
        val castObservation = if (playbackRoute == StreamRoute.CAST) entry?.receiverId?.let { id ->
            peer?.mediaById?.get(id)?.observe(id, owner, observedScope)
        } else {
            null
        }
        val canReportCast = reportingOwner != null && castObservation?.reportingOwner == reportingOwner
        val reportable = entry?.takeIf { playbackRoute != StreamRoute.CAST || canReportCast }
        val media = when (playbackRoute) {
            StreamRoute.LOCAL -> reportable?.let { phoneMedia[it.id]?.report }
            StreamRoute.CAST -> castObservation?.reportMedia
            null -> null
        }
        reporting.update(
            reportable, playbackRoute, snapshot.status, snapshot.positionMs, media,
            castReconnecting = snapshot.route == RouteKind.SUSPENDED || snapshot.route == RouteKind.CONNECTING,
        )
    }

    private fun Int.toRepeat(): RepeatMode = when (this) {
        Player.REPEAT_MODE_ALL -> RepeatMode.ALL
        Player.REPEAT_MODE_ONE -> RepeatMode.ONE
        else -> RepeatMode.OFF
    }

    private fun RepeatMode.playerRepeat(): Int = when (this) {
        RepeatMode.ALL -> Player.REPEAT_MODE_ALL
        RepeatMode.ONE -> Player.REPEAT_MODE_ONE
        RepeatMode.OFF -> Player.REPEAT_MODE_OFF
    }
}
