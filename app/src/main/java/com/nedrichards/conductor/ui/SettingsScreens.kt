// SPDX-License-Identifier: GPL-3.0-only WITH AdditionRef-Conductor-Cast-Exception
// See COPYING and licenses/AdditionRef-Conductor-Cast-Exception.txt.

@file:OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)

package com.nedrichards.conductor.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.TextObfuscationMode
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.colorResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.nedrichards.conductor.R
import com.nedrichards.conductor.domain.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

@Composable
internal fun Onboarding(
    repository: AccountRepository,
    expired: Boolean,
    permissionRequired: Boolean,
    requestPermission: () -> Unit,
    signingIn: () -> Unit,
) {
    var address by rememberSaveable { mutableStateOf("") }
    var username by rememberSaveable { mutableStateOf("") }
    val password = remember { TextFieldState() }
    var passwordVisible by remember { mutableStateOf(false) }
    var castEndpoint by rememberSaveable { mutableStateOf("") }
    var allowHttp by rememberSaveable { mutableStateOf(false) }
    var allowCastToken by rememberSaveable { mutableStateOf(false) }
    var issue by remember { mutableStateOf(if (expired) Issue.EXPIRED else null) }
    var busy by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val canSignIn = !permissionRequired && !busy && address.isNotBlank() && username.isNotBlank() && password.text.isNotEmpty()
    val signIn: () -> Unit = {
        if (canSignIn) {
            val request = LoginRequest(address.trim(), username.trim(), password.text.toString(), allowHttp, allowCastToken,
                castEndpoint.trim().ifBlank { null })
            passwordVisible = false
            busy = true
            issue = null
            scope.launch {
                try {
                    repository.signIn(request)
                    password.edit { replace(0, length, "") }
                    signingIn()
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (error: Exception) {
                    issue = error.issue()
                } finally {
                    busy = false
                }
            }
        }
    }
    Box(Modifier.fillMaxSize().safeDrawingPadding(), contentAlignment = Alignment.TopCenter) {
        Column(
            Modifier.fillMaxHeight().widthIn(max = 520.dp).fillMaxWidth()
                .verticalScroll(rememberScrollState()).padding(horizontal = 24.dp, vertical = 22.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Image(
                painterResource(R.drawable.ic_launcher_foreground), null,
                Modifier.size(74.dp).clip(RoundedCornerShape(18.dp))
                    .background(colorResource(R.color.launcher_background)),
            )
            Text(stringResource(R.string.setup_title), style = MaterialTheme.typography.headlineMedium)
            Text(stringResource(R.string.setup_subtitle), style = MaterialTheme.typography.bodyLarge)
            if (permissionRequired) PermissionNotice(requestPermission)
            issue?.let { ErrorNotice(it) }
            OutlinedTextField(
                value = address, onValueChange = { address = it }, singleLine = true,
                label = { Text(stringResource(R.string.server_url)) },
                placeholder = { Text(stringResource(R.string.server_example)) },
                modifier = Modifier.fillMaxWidth(), enabled = !busy,
                keyboardOptions = KeyboardOptions(
                    capitalization = KeyboardCapitalization.None,
                    autoCorrectEnabled = false,
                    keyboardType = KeyboardType.Uri,
                    imeAction = ImeAction.Next,
                ),
            )
            OutlinedTextField(
                value = username, onValueChange = { username = it }, singleLine = true,
                label = { Text(stringResource(R.string.username)) },
                modifier = Modifier.fillMaxWidth(), enabled = !busy,
                keyboardOptions = KeyboardOptions(
                    capitalization = KeyboardCapitalization.None,
                    autoCorrectEnabled = false,
                    imeAction = ImeAction.Next,
                ),
            )
            OutlinedSecureTextField(
                state = password,
                label = { Text(stringResource(R.string.password)) },
                modifier = Modifier.fillMaxWidth(), enabled = !busy,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, imeAction = ImeAction.Done),
                onKeyboardAction = { signIn() },
                textObfuscationMode = if (passwordVisible) TextObfuscationMode.Visible else TextObfuscationMode.Hidden,
                trailingIcon = {
                    IconButton(onClick = { passwordVisible = !passwordVisible }) {
                        Icon(
                            if (passwordVisible) Icons.Filled.VisibilityOff else Icons.Filled.Visibility,
                            stringResource(if (passwordVisible) R.string.hide_password else R.string.show_password),
                        )
                    }
                },
            )
            if (address.trim().startsWith("http://", ignoreCase = true) ||
                castEndpoint.trim().startsWith("http://", ignoreCase = true)
            ) {
                CheckRow(stringResource(R.string.http_consent), allowHttp, !busy) { allowHttp = it }
                Text(stringResource(R.string.http_help), style = MaterialTheme.typography.bodySmall)
            }
            Button(signIn, enabled = canSignIn, modifier = Modifier.fillMaxWidth()) {
                Text(stringResource(if (busy) R.string.working else R.string.signin))
            }
            HorizontalDivider()
            OutlinedTextField(
                value = castEndpoint, onValueChange = { castEndpoint = it }, singleLine = true,
                label = { Text(stringResource(R.string.cast_endpoint)) },
                placeholder = { Text(stringResource(R.string.cast_endpoint_hint)) },
                modifier = Modifier.fillMaxWidth(), enabled = !busy,
                keyboardOptions = KeyboardOptions(
                    capitalization = KeyboardCapitalization.None,
                    autoCorrectEnabled = false,
                    keyboardType = KeyboardType.Uri,
                ),
            )
            Text(stringResource(R.string.cast_endpoint_help), style = MaterialTheme.typography.bodySmall)
            CheckRow(stringResource(R.string.cast_consent), allowCastToken, !busy) { allowCastToken = it }
            Text(stringResource(R.string.cast_consent_help), style = MaterialTheme.typography.bodySmall)
        }
    }
}

@Composable
internal fun PermissionNotice(requestPermission: () -> Unit) {
    val context = LocalContext.current
    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp)) {
        Text(stringResource(R.string.permission_help), style = MaterialTheme.typography.bodyMedium)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            TextButton(onClick = requestPermission) { Text(stringResource(R.string.allow_network)) }
            TextButton(onClick = {
                context.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", context.packageName, null)))
            }) { Text(stringResource(R.string.open_app_settings)) }
        }
    }
}

@Composable
internal fun SettingsScreen(
    account: Account,
    preferences: Preferences,
    playback: PlaybackState,
    accounts: AccountRepository,
    settings: SettingsRepository,
    model: ConductorModel,
    version: String,
    permissionRequired: Boolean,
    requestPermission: () -> Unit,
    openNotices: () -> Unit,
) {
    var editEndpoint by rememberSaveable { mutableStateOf(false) }
    var signOut by rememberSaveable { mutableStateOf(false) }
    var diagnostics by rememberSaveable { mutableStateOf(false) }
    var chooseLibrary by rememberSaveable { mutableStateOf(false) }
    val switch = if (account.libraryId == null) stringResource(R.string.all_libraries)
        else account.libraries.firstOrNull { it.id == account.libraryId }?.name ?: stringResource(R.string.all_libraries)
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
        if (permissionRequired) PermissionNotice(requestPermission)
        Heading(stringResource(R.string.account))
        ListItem(
            headlineContent = { Text(account.serverName) },
            supportingContent = { Text(account.username) },
        )
        SettingRow(stringResource(R.string.music_library), switch) { chooseLibrary = true }
        SettingRow(stringResource(R.string.signout), stringResource(R.string.change_account)) { signOut = true }
        HorizontalDivider()
        Heading(stringResource(R.string.playback))
        SettingRow(
            stringResource(R.string.cast_endpoint), account.castUrl ?: stringResource(R.string.cast_endpoint_hint),
        ) { editEndpoint = true }
        SettingChoice(
            stringResource(R.string.format), preferences.format, PlaybackFormat.entries, { it.label() },
        ) { model.runControl { settings.setFormat(it) } }
        HorizontalDivider()
        Heading(stringResource(R.string.appearance))
        SettingChoice(stringResource(R.string.theme), preferences.theme, ThemeMode.entries, { it.label() }) {
            model.runControl { settings.setTheme(it) }
        }
        ListItem(
            headlineContent = { Text(stringResource(R.string.dynamic_colour)) },
            trailingContent = { Switch(preferences.dynamicColour, null) },
            modifier = Modifier.toggleable(preferences.dynamicColour, role = Role.Switch, onValueChange = {
                model.runControl { settings.setDynamicColour(it) }
            }),
        )
        HorizontalDivider()
        Heading(stringResource(R.string.maintenance))
        SettingRow(stringResource(R.string.clear_history)) { model.run(R.string.cleared_history) { settings.clearSearches() } }
        SettingRow(stringResource(R.string.clear_artwork)) { model.run(R.string.cleared_artwork) { settings.clearArtworkCache() } }
        SettingRow(stringResource(R.string.diagnostics)) { diagnostics = true }
        SettingRow(stringResource(R.string.notices), stringResource(R.string.version, version), openNotices)
    }
    if (editEndpoint) EndpointDialog(account, accounts, model) { editEndpoint = false }
    if (chooseLibrary) LibraryPicker(account, { chooseLibrary = false }) { id ->
        chooseLibrary = false
        model.run { accounts.selectLibrary(id) }
    }
    if (signOut) {
        var revoke by remember { mutableStateOf(false) }
        AlertDialog(
            onDismissRequest = { signOut = false },
            title = { Text(stringResource(R.string.signout)) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(stringResource(if (playback.route in listOf(RouteKind.CAST, RouteKind.SUSPENDED))
                        R.string.signout_cast_warning else R.string.signout_message))
                    CheckRow(stringResource(R.string.revoke), revoke, true) { revoke = it }
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    signOut = false
                    model.run {
                        try {
                            accounts.signOut(revoke)
                        } finally {
                            model.endSession()
                        }
                    }
                }, enabled = !model.busy) { Text(stringResource(R.string.signout)) }
            },
            dismissButton = { TextButton(onClick = { signOut = false }) { Text(stringResource(R.string.cancel)) } },
        )
    }
    if (diagnostics) {
        val context = LocalContext.current
        val scheme = if (account.serverUrl.trim().startsWith("https://", ignoreCase = true)) "https" else "http"
        val summary = buildString {
            appendLine("Conductor $version (Android SDK ${Build.VERSION.SDK_INT})")
            appendLine("Primary scheme: $scheme")
            appendLine("Separate speaker address: ${if (account.castUrl != null) "yes" else "no"}")
            appendLine("HTTP consent: ${if (account.allowHttp) "yes" else "no"}")
            appendLine("Cast token consent: ${if (account.allowCastToken) "yes" else "no"}")
            appendLine("Cast available: ${if (playback.castAvailable) "yes" else "no"}")
            appendLine("LAN permission: ${if (permissionRequired) "required" else "granted"}")
            appendLine("Output route: ${playback.route.name}")
            append("Last issue: ${playback.issue?.name ?: "none"}")
        }
        AlertDialog(
            onDismissRequest = { diagnostics = false },
            title = { Text(stringResource(R.string.diagnostics)) },
            text = {
                Column(
                    Modifier.verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text(stringResource(R.string.network_help))
                    if (!playback.castAvailable) Text(stringResource(R.string.device_unavailable))
                    if (permissionRequired) Text(stringResource(R.string.permission_help))
                    playback.issue?.let { Text(stringResource(it.label())) }
                    Surface(
                        color = MaterialTheme.colorScheme.surfaceContainerHigh,
                        shape = RoundedCornerShape(8.dp),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text(summary, style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(12.dp))
                    }
                    TextButton(onClick = {
                        val clipboard = context.getSystemService(ClipboardManager::class.java)
                        clipboard?.setPrimaryClip(ClipData.newPlainText("Conductor diagnostics", summary))
                        model.feedback = R.string.diagnostics_copied
                    }) { Text(stringResource(R.string.copy_diagnostics)) }
                }
            },
            confirmButton = {
                TextButton(
                    enabled = !permissionRequired,
                    onClick = {
                        diagnostics = false
                        model.run(R.string.connection_checked) { accounts.checkConnection() }
                    },
                ) { Text(stringResource(R.string.check_connection)) }
            },
            dismissButton = { TextButton(onClick = { diagnostics = false }) { Text(stringResource(R.string.done)) } },
        )
    }
}

@Composable
internal fun LibraryPicker(account: Account, close: () -> Unit, choose: (String?) -> Unit) {
    AlertDialog(
        onDismissRequest = close,
        title = { Text(stringResource(R.string.music_library)) },
        text = {
            Column(Modifier.heightIn(max = 340.dp).verticalScroll(rememberScrollState())) {
                val choices = listOf(null to stringResource(R.string.all_libraries)) + account.libraries.map { it.id to it.name }
                choices.forEach { (id, name) ->
                    ListItem(
                        headlineContent = { Text(name) },
                        leadingContent = { RadioButton(account.libraryId == id, null) },
                        modifier = Modifier.clickable { choose(id) },
                    )
                }
            }
        },
        confirmButton = { TextButton(onClick = close) { Text(stringResource(R.string.done)) } },
    )
}

@Composable
private fun EndpointDialog(account: Account, accounts: AccountRepository, model: ConductorModel, close: () -> Unit) {
    val primaryUsesHttp = account.serverUrl.trim().startsWith("http://", ignoreCase = true)
    var address by remember { mutableStateOf(account.castUrl.orEmpty()) }
    var http by remember { mutableStateOf(account.allowHttp || primaryUsesHttp) }
    var token by remember { mutableStateOf(account.allowCastToken) }
    AlertDialog(
        onDismissRequest = close,
        title = { Text(stringResource(R.string.cast_endpoint)) },
        text = {
            Column(
                Modifier.heightIn(max = 460.dp).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(stringResource(R.string.cast_endpoint_help))
                OutlinedTextField(
                    value = address, onValueChange = { address = it },
                    label = { Text(stringResource(R.string.cast_endpoint_hint)) },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(
                        capitalization = KeyboardCapitalization.None,
                        autoCorrectEnabled = false,
                        keyboardType = KeyboardType.Uri,
                    ),
                )
                CheckRow(stringResource(R.string.http_consent), http, enabled = !primaryUsesHttp) { http = it }
                if (primaryUsesHttp) {
                    Text(stringResource(R.string.http_required_by_server), style = MaterialTheme.typography.bodySmall)
                }
                CheckRow(stringResource(R.string.cast_consent), token, true) { token = it }
                Text(stringResource(R.string.cast_consent_help), style = MaterialTheme.typography.bodySmall)
            }
        },
        confirmButton = {
            TextButton(onClick = {
                close()
                model.run { accounts.setCastEndpoint(address.trim().ifBlank { null }, http, token) }
            }) { Text(stringResource(R.string.save)) }
        },
        dismissButton = { TextButton(onClick = close) { Text(stringResource(R.string.cancel)) } },
    )
}

@Composable
private fun CheckRow(label: String, checked: Boolean, enabled: Boolean, toggle: (Boolean) -> Unit) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = 48.dp)
            .toggleable(checked, enabled = enabled, role = Role.Checkbox, onValueChange = toggle),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Checkbox(checked, onCheckedChange = null, enabled = enabled)
        Text(label)
    }
}

@Composable
private fun SettingRow(title: String, description: String? = null, action: () -> Unit) {
    ListItem(
        headlineContent = { Text(title) },
        supportingContent = description?.let { { Text(it) } },
        modifier = Modifier.clickable(onClick = action),
    )
}

@Composable
private fun <T> SettingChoice(title: String, current: T, values: List<T>, label: (T) -> Int, select: (T) -> Unit) {
    var expanded by remember { mutableStateOf(false) }
    Box {
        SettingRow(title, stringResource(label(current))) { expanded = true }
        DropdownMenu(expanded, { expanded = false }) {
            values.forEach { option ->
                DropdownMenuItem(
                    text = { Text(stringResource(label(option))) },
                    leadingIcon = { RadioButton(current == option, null) },
                    onClick = { expanded = false; select(option) },
                )
            }
        }
    }
}

private fun ThemeMode.label(): Int = when (this) {
    ThemeMode.SYSTEM -> R.string.system_theme
    ThemeMode.LIGHT -> R.string.light_theme
    ThemeMode.DARK -> R.string.dark_theme
}

private fun PlaybackFormat.label(): Int = when (this) {
    PlaybackFormat.AUTO -> R.string.format_auto
    PlaybackFormat.MP3 -> R.string.format_mp3
}
