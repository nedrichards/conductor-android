// SPDX-License-Identifier: GPL-3.0-only WITH AdditionRef-Conductor-Cast-Exception
// See COPYING and licenses/AdditionRef-Conductor-Cast-Exception.txt.

package com.nedrichards.conductor.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.nedrichards.conductor.R
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private enum class LegalText(val asset: String, val label: Int) {
    NOTICES("THIRD_PARTY_NOTICES.md", R.string.notices),
    GPL("COPYING", R.string.license_gpl),
    CAST_EXCEPTION("AdditionRef-Conductor-Cast-Exception.txt", R.string.license_cast_exception),
    LGPL("LGPL-3.0.txt", R.string.license_lgpl),
    APACHE("Apache-2.0.txt", R.string.license_apache),
    PROTOBUF("Protobuf-BSD-3-Clause.txt", R.string.license_protobuf),
    SLF4J("SLF4J-MIT.txt", R.string.license_slf4j),
    GOOGLE("Google-Play-services-third-party.txt", R.string.license_google),
}

@Composable
internal fun NoticesScreen(version: String) {
    val assets = LocalContext.current.assets
    var selected by rememberSaveable { mutableStateOf(LegalText.NOTICES) }
    var expanded by rememberSaveable { mutableStateOf(false) }
    val blocks by produceState<List<String>?>(null, assets, selected) {
        val file = selected.asset
        value = null
        value = withContext(Dispatchers.IO) {
            try {
                assets.open(file).bufferedReader().useLines { lines ->
                    lines.chunked(12) { it.joinToString("\n") }.toList()
                }
            } catch (_: java.io.IOException) {
                emptyList()
            }
        }
    }
    key(selected) {
        LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(horizontal = 24.dp, vertical = 12.dp)) {
            item {
                Text(stringResource(R.string.version, version), style = MaterialTheme.typography.titleLarge)
                Text(stringResource(R.string.license_summary), modifier = Modifier.padding(vertical = 8.dp))
                Box {
                    TextButton(onClick = { expanded = true }) { Text(stringResource(selected.label)) }
                    DropdownMenu(expanded, { expanded = false }) {
                        LegalText.entries.forEach { license ->
                            DropdownMenuItem(
                                text = { Text(stringResource(license.label)) },
                                onClick = {
                                    selected = license
                                    expanded = false
                                },
                            )
                        }
                    }
                }
            }
            val current = blocks
            when {
                current == null -> item { Loading() }
                current.isEmpty() -> item { Text(stringResource(R.string.notices_unavailable)) }
                else -> items(current) { block -> SelectionContainer { Text(block) } }
            }
        }
    }
}
