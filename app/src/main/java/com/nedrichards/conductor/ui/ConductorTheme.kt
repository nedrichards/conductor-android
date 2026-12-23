// SPDX-License-Identifier: GPL-3.0-only WITH AdditionRef-Conductor-Cast-Exception
// See COPYING and licenses/AdditionRef-Conductor-Cast-Exception.txt.

package com.nedrichards.conductor.ui

import android.app.Activity
import android.os.Build
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.core.view.WindowCompat
import com.nedrichards.conductor.domain.Preferences
import com.nedrichards.conductor.domain.ThemeMode

private val Light = lightColorScheme(
    primary = Color(0xFF51578C),
    onPrimary = Color.White,
    primaryContainer = Color(0xFFDEE1FF),
    onPrimaryContainer = Color(0xFF161D4B),
    secondary = Color(0xFF765528),
    secondaryContainer = Color(0xFFFFDEAE),
    onSecondaryContainer = Color(0xFF2B1800),
    surface = Color(0xFFFAF8FF),
    onSurface = Color(0xFF1B1B22),
    surfaceContainer = Color(0xFFEEEDF6),
    surfaceContainerHigh = Color(0xFFE8E6F0),
    surfaceContainerHighest = Color(0xFFE2E1EA),
)

private val Dark = darkColorScheme(
    primary = Color(0xFFBEC4FF),
    onPrimary = Color(0xFF272E60),
    primaryContainer = Color(0xFF3E4474),
    onPrimaryContainer = Color(0xFFDEE1FF),
    secondary = Color(0xFFE8BD82),
    secondaryContainer = Color(0xFF5A3D15),
    onSecondaryContainer = Color(0xFFFFDDAE),
    surface = Color(0xFF14141C),
    onSurface = Color(0xFFE4E1ED),
    surfaceContainer = Color(0xFF20212A),
    surfaceContainerHigh = Color(0xFF2B2B35),
    surfaceContainerHighest = Color(0xFF363640),
)

@Composable
internal fun ConductorTheme(preferences: Preferences, content: @Composable () -> Unit) {
    val dark = when (preferences.theme) {
        ThemeMode.SYSTEM -> isSystemInDarkTheme()
        ThemeMode.LIGHT -> false
        ThemeMode.DARK -> true
    }
    val context = LocalContext.current
    val view = LocalView.current
    SideEffect {
        val window = (context as? Activity)?.window
        if (window != null && !view.isInEditMode) {
            WindowCompat.getInsetsController(window, view).apply {
                isAppearanceLightStatusBars = !dark
                isAppearanceLightNavigationBars = !dark
            }
        }
    }
    val colours = when {
        preferences.dynamicColour && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && dark -> dynamicDarkColorScheme(context)
        preferences.dynamicColour && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S -> dynamicLightColorScheme(context)
        dark -> Dark
        else -> Light
    }
    MaterialTheme(colorScheme = colours, content = content)
}
