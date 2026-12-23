// SPDX-License-Identifier: GPL-3.0-only WITH AdditionRef-Conductor-Cast-Exception
// See COPYING and licenses/AdditionRef-Conductor-Cast-Exception.txt.
package com.nedrichards.conductor

import android.Manifest
import android.content.ComponentName
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.OptIn
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.layout.ContentScale
import androidx.core.view.WindowCompat
import androidx.fragment.app.FragmentActivity
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.media3.cast.MediaRouteButton
import androidx.media3.common.util.UnstableApi
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import coil3.compose.AsyncImage
import com.google.common.util.concurrent.ListenableFuture
import com.nedrichards.conductor.domain.ThemeMode
import com.nedrichards.conductor.ui.ConductorApp

@OptIn(UnstableApi::class)
class MainActivity : FragmentActivity() {
    private val conductor get() = application as ConductorApplication
    private var playbackConnection: ListenableFuture<MediaController>? = null
    private var permissionRequired by mutableStateOf(false)
    private val requestNetworkPermission =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) {
            updatePermission()
            connectPlayback()
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        if (Build.VERSION.SDK_INT >= 29) window.isNavigationBarContrastEnforced = false
        updatePermission()
        val data = conductor.data
        setContent {
            val preferences by conductor.settings.preferences.collectAsStateWithLifecycle()
            val dark = when (preferences.theme) {
                ThemeMode.SYSTEM -> isSystemInDarkTheme()
                ThemeMode.LIGHT -> false
                ThemeMode.DARK -> true
            }
            SideEffect {
                val systemBars = WindowCompat.getInsetsController(window, window.decorView)
                systemBars.isAppearanceLightStatusBars = !dark
                systemBars.isAppearanceLightNavigationBars = !dark
            }
            ConductorApp(
                accountRepository = data,
                libraryRepository = data,
                playlistRepository = data,
                settingsRepository = conductor.settings,
                playbackController = conductor.playback,
                castButton = {
                    if (!permissionRequired && conductor.castAvailable) MediaRouteButton()
                },
                artwork = { ref, modifier ->
                    AsyncImage(
                        model = data.artwork(ref),
                        imageLoader = data.imageLoader,
                        contentDescription = null,
                        contentScale = ContentScale.Crop,
                        modifier = modifier,
                    )
                },
                versionName = BuildConfig.VERSION_NAME,
                lanPermissionRequired = permissionRequired,
                requestLanPermission = {
                    if (Build.VERSION.SDK_INT >= 37) {
                        requestNetworkPermission.launch(Manifest.permission.ACCESS_LOCAL_NETWORK)
                    }
                },
            )
        }
    }

    override fun onResume() {
        super.onResume()
        updatePermission()
        connectPlayback()
    }

    override fun onStop() {
        playbackConnection?.let(MediaController::releaseFuture)
        playbackConnection = null
        super.onStop()
    }

    private fun updatePermission() {
        permissionRequired = Build.VERSION.SDK_INT >= 37 &&
            checkSelfPermission(Manifest.permission.ACCESS_LOCAL_NETWORK) != PackageManager.PERMISSION_GRANTED
    }

    private fun connectPlayback() {
        if (permissionRequired || playbackConnection != null) return
        val token = SessionToken(this, ComponentName(this, PlaybackService::class.java))
        playbackConnection = MediaController.Builder(this, token).buildAsync()
    }
}
