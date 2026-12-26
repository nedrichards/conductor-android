// SPDX-License-Identifier: GPL-3.0-only WITH AdditionRef-Conductor-Cast-Exception
// See COPYING and licenses/AdditionRef-Conductor-Cast-Exception.txt.
package com.nedrichards.conductor.playback

import android.util.Log
import com.google.android.gms.cast.MediaError
import com.google.android.gms.cast.MediaInfo
import com.google.android.gms.cast.MediaLoadRequestData
import com.google.android.gms.cast.MediaQueueData
import com.google.android.gms.cast.MediaQueueItem
import com.google.android.gms.cast.MediaStatus
import com.google.android.gms.cast.framework.CastSession
import com.google.android.gms.cast.framework.media.MediaQueue
import com.google.android.gms.cast.framework.media.RemoteMediaClient
import com.google.android.gms.common.api.PendingResult
import com.nedrichards.conductor.BuildConfig
import com.nedrichards.conductor.domain.ConductorException
import com.nedrichards.conductor.domain.Issue
import com.nedrichards.conductor.domain.RepeatMode
import kotlinx.coroutines.delay
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.coroutines.resume

private const val CAST_TIMEOUT_MS = 12_000L
internal const val MAX_CAST_QUEUE = 1_500

internal class CastPeer(
    val session: CastSession,
    val client: RemoteMediaClient,
    private val changed: () -> Unit,
) {
    val queue = client.mediaQueue
    private val retries = MetadataRetries()
    private var missing = false
    val mediaById = mutableMapOf<Int, MediaInfo>()
    var metadataRevision = 0L
        private set
    var active = true
        private set
    var statusObserved = false
        private set
    var mediaErrorCode: Int? = null
        private set

    val ids: List<Int> get() = queue.itemIds.toList()
    val currentId: Int? get() = client.mediaStatus?.currentItemId
        ?.takeUnless { it == MediaQueueItem.INVALID_ITEM_ID }

    private val callback = object : RemoteMediaClient.Callback() {
        override fun onStatusUpdated() {
            statusObserved = true
            refresh()
        }

        override fun onMediaError(mediaError: MediaError) {
            mediaErrorCode = mediaError.detailedErrorCode
            Log.w("ConductorCast", "Cast receiver media error: $mediaErrorCode")
            changed()
        }

        override fun onMetadataUpdated() = refresh()
        override fun onQueueStatusUpdated() = refresh()
    }

    private val queueCallback = object : MediaQueue.Callback() {
        override fun itemsReloaded() {
            mediaById.clear()
            retries.clear()
            metadataRevision++
        }

        override fun mediaQueueChanged() = refresh()
    }

    fun start() {
        queue.setCacheCapacity(MAX_CAST_QUEUE)
        queue.registerCallback(queueCallback)
        client.registerCallback(callback)
        client.requestStatus().setResultCallback { result ->
            if (!active) return@setResultCallback
            if (result.status.isSuccess) {
                statusObserved = true
                refresh()
            } else {
                Log.w("ConductorCast", "Cast receiver status request failed: ${result.status.statusCode}")
            }
        }
        refresh()
    }

    fun refresh() {
        if (!active) return
        val currentIds = ids
        val currentSet = currentIds.toHashSet()
        currentId?.let(currentSet::add)
        if (mediaById.keys.retainAll(currentSet)) metadataRevision++
        val mediaStatus = client.mediaStatus
        mediaStatus?.queueItems.orEmpty().forEach { item ->
            item.media?.let { remember(item.itemId, it) }
        }
        currentId?.let { id -> client.mediaInfo?.let { remember(id, it) } }
        // Details are an SDK cache layered over an authoritative ID list. Fetch missing metadata
        // in small windows and keep already confirmed metadata independently of SDK eviction.
        retries.retain(currentSet)
        missing = false
        val now = android.os.SystemClock.elapsedRealtime()
        var requested = 0
        currentIds.take(MAX_CAST_QUEUE).forEachIndexed { index, id ->
            val cached = queue.getItemAtIndex(index, false)?.media
            if (cached != null) {
                remember(id, cached)
            } else if (id !in mediaById && retries.available(id)) {
                if (requested < 20 && retries.request(id, now)) {
                    requested++
                    queue.getItemAtIndex(index, true)
                }
                if (retries.available(id)) missing = true
            }
        }
        changed()
    }

    fun hasUnfetchedItems(): Boolean = missing

    private fun remember(id: Int, info: MediaInfo) {
        retries.received(id)
        if (mediaById.put(id, info) != info) metadataRevision++
    }

    fun close() {
        active = false
        client.unregisterCallback(callback)
        queue.unregisterCallback(queueCallback)
        mediaById.clear()
    }

    suspend fun command(block: RemoteMediaClient.() -> PendingResult<RemoteMediaClient.MediaChannelResult>) {
        if (!active) throw ConductorException(Issue.ROUTE_CHANGED)
        val success = withTimeoutOrNull(CAST_TIMEOUT_MS) {
            suspendCancellableCoroutine { continuation ->
                val pending = client.block()
                continuation.invokeOnCancellation { pending.cancel() }
                pending.setResultCallback { result ->
                    if (continuation.isActive) {
                        if (!result.status.isSuccess) {
                            Log.w("ConductorCast", "Cast media command failed: ${result.status.statusCode}")
                        }
                        continuation.resume(result.status.isSuccess)
                    }
                }
            }
        }
        if (!active) throw ConductorException(Issue.ROUTE_CHANGED)
        if (success == null) throw ConductorException(Issue.TIMEOUT)
        if (!success) throw ConductorException(Issue.PLAYBACK)
    }

    suspend fun waitForOrder(expected: List<Int>) = confirm { ids == expected }

    suspend fun pauseForTransfer(expectedIds: List<Int>, expectedCurrent: Int?) {
        command { pause() }
        confirm {
            if (ids != expectedIds || currentId != expectedCurrent) throw ConductorException(Issue.QUEUE_CHANGED)
            client.isPaused
        }
    }

    suspend fun load(items: List<CastMedia>, start: Int, positionMs: Long, repeat: RepeatMode, autoplay: Boolean) {
        val candidate = MediaQueueData.Builder()
            .setItems(items.map(CastMedia::item))
            .setStartIndex(start)
            .setStartTime(positionMs)
            .setRepeatMode(repeat.castRepeat())
            .build()
        val request = MediaLoadRequestData.Builder().setQueueData(candidate)
            .setCurrentTime(positionMs).setAutoplay(autoplay).build()
        mediaErrorCode = null
        if (BuildConfig.DEBUG) Log.d("ConductorCast", "Sending media load to Cast receiver")
        command { load(request) }
        confirm {
            val actual = ids
            actual.size == items.size && matches(actual, items) && currentId == actual.getOrNull(start)
        }
    }

    suspend fun insert(items: List<CastMedia>, before: Int?) {
        val old = ids
        if (old.size + items.size > MAX_CAST_QUEUE) throw ConductorException(Issue.QUEUE_LIMIT)
        if (before != null && before !in old) throw ConductorException(Issue.QUEUE_CHANGED)
        command { queueInsertItems(items.map(CastMedia::item).toTypedArray(), before ?: MediaQueueItem.INVALID_ITEM_ID, null) }
        confirm {
            confirmsInsertion(old, before, items)
        }
    }

    fun confirmsInsertion(old: List<Int>, before: Int?, items: List<CastMedia>): Boolean =
        insertionIds(old, ids, before, items.size)?.let { matches(it, items) } == true

    private fun matches(actual: List<Int>, expected: List<CastMedia>): Boolean =
        actual.zip(expected).all { (id, media) -> mediaById[id]?.contentId == media.occurrence }

    private suspend fun confirm(confirmed: () -> Boolean) {
        val result = withTimeoutOrNull(CAST_TIMEOUT_MS) {
            while (active && !confirmed()) {
                delay(100)
                if (active) refresh()
            }
            active
        }
        if (result == false) throw ConductorException(Issue.ROUTE_CHANGED)
        if (result == null) throw ConductorException(Issue.QUEUE_CHANGED)
    }
}

internal fun RepeatMode.castRepeat(): Int = when (this) {
    RepeatMode.OFF -> MediaStatus.REPEAT_MODE_REPEAT_OFF
    RepeatMode.ALL -> MediaStatus.REPEAT_MODE_REPEAT_ALL
    RepeatMode.ONE -> MediaStatus.REPEAT_MODE_REPEAT_SINGLE
}
