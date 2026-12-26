// SPDX-License-Identifier: GPL-3.0-only WITH AdditionRef-Conductor-Cast-Exception
// See COPYING and licenses/AdditionRef-Conductor-Cast-Exception.txt.
package com.nedrichards.conductor

import android.app.Application
import androidx.annotation.OptIn
import androidx.media3.cast.Cast
import androidx.media3.cast.CastParams
import androidx.media3.common.util.Log
import androidx.media3.common.util.UnstableApi
import com.google.android.gms.common.ConnectionResult
import com.google.android.gms.common.GoogleApiAvailability
import com.nedrichards.conductor.data.JellyfinData
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob

@OptIn(UnstableApi::class)
class ConductorApplication : Application() {
    private val applicationScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    internal val data by lazy { JellyfinData(this) }
    internal val settings by lazy { AppSettings(this, applicationScope, data::clearArtworkCache) }
    internal val playback by lazy { ServicePlayback(applicationScope) }

    override fun onCreate() {
        super.onCreate()
        // Framework exception messages can include stream URIs. UI diagnostics use typed issues.
        Log.setLogLevel(Log.LOG_LEVEL_OFF)
    }

    internal val castAvailable by lazy {
        if (GoogleApiAvailability.getInstance().isGooglePlayServicesAvailable(this) != ConnectionResult.SUCCESS) {
            false
        } else {
            runCatching {
                Cast.getSingletonInstance(this).initialize(
                    CastParams.Builder()
                        .apply {
                            if (BuildConfig.CAST_RECEIVER_ID.isNotEmpty()) {
                                setReceiverApplicationId(BuildConfig.CAST_RECEIVER_ID)
                            }
                        }
                        .setRemoteToLocalEnabled(false)
                        .setShowSystemOutputSwitcherOnCastButtonClick(false)
                        .build(),
                )
            }.isSuccess
        }
    }
}
