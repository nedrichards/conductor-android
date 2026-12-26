// SPDX-License-Identifier: GPL-3.0-only WITH AdditionRef-Conductor-Cast-Exception
// See COPYING and licenses/AdditionRef-Conductor-Cast-Exception.txt.
package com.nedrichards.conductor.playback

import android.app.PendingIntent
import android.content.Context
import androidx.annotation.OptIn
import androidx.media3.common.Player
import androidx.media3.common.SimpleBasePlayer
import androidx.media3.common.util.UnstableApi
import androidx.media3.session.MediaSession
import com.nedrichards.conductor.domain.RouteKind

/** The service releases the session. This adapter owns the silent player for inactive routes. */
@OptIn(UnstableApi::class)
internal class PlaybackSession(
    private val context: Context,
    private val local: Player,
    private val remote: Player?,
) {
    private var session: MediaSession? = null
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

    fun create(activity: PendingIntent, route: RouteKind): MediaSession =
        MediaSession.Builder(context, sessionPlayer(route)).setSessionActivity(activity)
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

    private fun sessionPlayer(route: RouteKind): Player = when (route) {
        RouteKind.LOCAL -> local
        RouteKind.CAST -> remote ?: idle
        else -> idle
    }

    fun sync(route: RouteKind) {
        val session = session ?: return
        val player = sessionPlayer(route)
        if (session.player !== player) session.setPlayer(player)
    }

    fun close() {
        session = null
        idle.release()
    }
}
