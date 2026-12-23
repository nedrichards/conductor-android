// SPDX-License-Identifier: GPL-3.0-only WITH AdditionRef-Conductor-Cast-Exception
// See COPYING and licenses/AdditionRef-Conductor-Cast-Exception.txt.
package com.nedrichards.conductor

import android.annotation.SuppressLint
import android.app.PendingIntent
import android.content.Intent
import android.provider.Settings
import androidx.annotation.OptIn
import androidx.media3.common.util.UnstableApi
import androidx.media3.session.DefaultMediaNotificationProvider
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaSessionService
import com.nedrichards.conductor.playback.PlaybackEngine

@OptIn(UnstableApi::class)
class PlaybackService : MediaSessionService() {
    private lateinit var engine: PlaybackEngine
    private lateinit var session: MediaSession
    private val conductor get() = application as ConductorApplication

    @SuppressLint("HardwareIds") // Android scopes the ID to the signer, device and user. The engine hashes it.
    override fun onCreate() {
        super.onCreate()
        val data = conductor.data
        val androidId = Settings.Secure.getString(contentResolver, Settings.Secure.ANDROID_ID)
        // The side-by-side dev build can share the release certificate on the same phone.
        // Keep its Cast reporting identity distinct and preserve the base package's existing identity.
        val reportingOwnerId = androidId?.takeIf(String::isNotBlank)?.let {
            if (BuildConfig.DEBUG) "$packageName:$it" else it
        }.orEmpty()
        engine = PlaybackEngine(
            context = this,
            resolver = data,
            reporter = data,
            settings = conductor.settings,
            account = data,
            castAvailable = conductor.castAvailable,
            httpClient = data.streamHttpClient,
            reportingOwnerId = reportingOwnerId,
        )
        val openApp = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val notifications = DefaultMediaNotificationProvider.Builder(this).build()
        notifications.setSmallIcon(R.drawable.ic_notification)
        setMediaNotificationProvider(notifications)
        session = engine.createSession(openApp)
        conductor.playback.attach(engine)
    }

    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo): MediaSession = session

    override fun onDestroy() {
        conductor.playback.detach(engine)
        session.release()
        engine.close()
        super.onDestroy()
    }
}
