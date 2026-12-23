// SPDX-License-Identifier: GPL-3.0-only WITH AdditionRef-Conductor-Cast-Exception
// See COPYING and licenses/AdditionRef-Conductor-Cast-Exception.txt.
package com.nedrichards.conductor.data

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.AtomicFile
import com.nedrichards.conductor.domain.Account
import com.nedrichards.conductor.domain.MusicLibrary
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

internal class SavedAccount(val account: Account, val token: String) {
    override fun toString(): String = "SavedAccount([redacted])"
}

internal class AccountVault(context: Context) {
    private val file = AtomicFile(File(context.noBackupFilesDir, "account.v1"))

    fun exists(): Boolean = file.baseFile.exists()

    fun load(): SavedAccount {
        val data = file.readFully()
        require(data.size > 12 && data.size <= 1_048_576)
        val cipher = cipher()
        cipher.init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, data.copyOfRange(0, 12)))
        val plaintext = cipher.doFinal(data, 12, data.size - 12)
        val json = try {
            JSONObject(plaintext.decodeToString())
        } finally {
            plaintext.fill(0)
        }
        val libraries = json.getJSONArray("libraries")
        return SavedAccount(
            Account(
                serverId = json.getString("serverId"),
                serverName = json.getString("serverName"),
                serverUrl = json.getString("serverUrl"),
                username = json.getString("username"),
                userId = json.getString("userId"),
                castUrl = json.optString("castUrl").takeIf { it.isNotBlank() },
                allowHttp = json.getBoolean("allowHttp"),
                allowCastToken = json.getBoolean("allowCastToken"),
                libraries = List(libraries.length()) { index ->
                    val library = libraries.getJSONObject(index)
                    MusicLibrary(library.getString("id"), library.getString("name"))
                },
                libraryId = json.optString("libraryId").takeIf { it.isNotBlank() },
            ),
            json.getString("token"),
        )
    }

    fun save(saved: SavedAccount) {
        val account = saved.account
        val json = JSONObject()
            .put("serverId", account.serverId)
            .put("serverName", account.serverName)
            .put("serverUrl", account.serverUrl)
            .put("username", account.username)
            .put("userId", account.userId)
            .put("castUrl", account.castUrl)
            .put("allowHttp", account.allowHttp)
            .put("allowCastToken", account.allowCastToken)
            .put("libraryId", account.libraryId)
            .put("token", saved.token)
            .put("libraries", JSONArray(account.libraries.map { library ->
                JSONObject().put("id", library.id).put("name", library.name)
            }))
        val cipher = cipher()
        cipher.init(Cipher.ENCRYPT_MODE, key())
        check(cipher.iv.size == 12)
        val plaintext = json.toString().encodeToByteArray()
        val encrypted = try {
            cipher.iv + cipher.doFinal(plaintext)
        } finally {
            plaintext.fill(0)
        }
        val stream = file.startWrite()
        try {
            stream.write(encrypted)
            file.finishWrite(stream)
        } catch (error: Exception) {
            file.failWrite(stream)
            throw error
        }
    }

    fun clear() = file.delete()

    private fun cipher(): Cipher = Cipher.getInstance("AES/GCM/NoPadding")

    private fun key(): SecretKey {
        val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        return store.getKey(ALIAS, null) as? SecretKey
            ?: KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore").run {
                init(KeyGenParameterSpec.Builder(
                    ALIAS,
                    KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT,
                ).setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                    .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                    .setKeySize(256)
                    .build())
                generateKey()
            }
    }

    private companion object {
        const val ALIAS = "conductor.account.aes.v1"
    }
}
