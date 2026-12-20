package com.reiniertutoriales.vireoexplorertv

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

internal data class SavedSmbSummary(
    val id: String,
    val host: String,
    val share: String,
    val user: String,
    val domain: String,
    val service: SmbServiceIdentity?,
)

internal class SmbCredentials(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences("smb_credentials", Context.MODE_PRIVATE)
    private val alias = "vireo.smb.credentials.v1"

    private fun key(create: Boolean): SecretKey {
        val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (store.getKey(alias, null) as? SecretKey)?.let { return it }
        check(create) { "Credential key unavailable" }
        return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore").apply {
            init(
                KeyGenParameterSpec.Builder(alias, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                    .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                    .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                    .setKeySize(256)
                    .build()
            )
        }.generateKey()
    }

    private fun savedPort(obj: JSONObject): Int =
        obj.optInt("port", DEFAULT_SMB_PORT).takeIf { it in 1..65535 } ?: DEFAULT_SMB_PORT

    private fun savedService(obj: JSONObject): SmbServiceIdentity? {
        if (!obj.has("nsd_service")) return null
        val nsd = obj.getJSONObject("nsd_service")
        return SmbServiceIdentity(nsd.getString("name"), nsd.getString("type"))
    }

    private fun serverId(obj: JSONObject): String =
        smbProfileId(obj.getString("host"), obj.getString("share"), obj.optString("user", ""), savedPort(obj))

    private fun readDecryptedArray(): JSONArray {
        val encodedList = prefs.getString("servers_data", null)
        val encodedListIv = prefs.getString("servers_iv", null)
        if (encodedList != null && encodedListIv != null) {
            val iv = Base64.decode(encodedListIv, Base64.NO_WRAP)
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.DECRYPT_MODE, key(false), GCMParameterSpec(128, iv))
            val bytes = cipher.doFinal(Base64.decode(encodedList, Base64.NO_WRAP))
            return try {
                JSONArray(String(bytes, Charsets.UTF_8))
            } finally {
                bytes.fill(0)
            }
        }
        // Backward compatibility with legacy single saved entry
        val legacyData = prefs.getString("data", null) ?: return JSONArray()
        val legacyIv = prefs.getString("iv", null) ?: return JSONArray()
        val iv = Base64.decode(legacyIv, Base64.NO_WRAP)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, key(false), GCMParameterSpec(128, iv))
        val bytes = cipher.doFinal(Base64.decode(legacyData, Base64.NO_WRAP))
        return try {
            val obj = JSONObject(String(bytes, Charsets.UTF_8))
            JSONArray().put(obj)
        } finally {
            bytes.fill(0)
        }
    }

    private fun writeEncryptedArray(array: JSONArray) {
        if (array.length() == 0) {
            check(prefs.edit().clear().commit())
            KeyStore.getInstance("AndroidKeyStore").apply { load(null); deleteEntry(alias) }
            return
        }
        val bytes = array.toString().toByteArray(Charsets.UTF_8)
        try {
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.ENCRYPT_MODE, key(true))
            val encrypted = cipher.doFinal(bytes)
            check(
                prefs.edit()
                    .remove("data")
                    .remove("iv")
                    .putString("servers_iv", Base64.encodeToString(cipher.iv, Base64.NO_WRAP))
                    .putString("servers_data", Base64.encodeToString(encrypted, Base64.NO_WRAP))
                    .commit()
            )
        } finally {
            bytes.fill(0)
        }
    }

    suspend fun listSaved(): List<SavedSmbSummary> = withContext(Dispatchers.IO) {
        try {
            val array = readDecryptedArray()
            buildList {
                for (i in 0 until array.length()) {
                    // One unreadable profile must not hide the others.
                    runCatching {
                        val obj = array.getJSONObject(i)
                        val host = obj.getString("host")
                        val share = obj.getString("share")
                        val user = obj.optString("user", "")
                        val domain = obj.optString("domain", "")
                        SavedSmbSummary(serverId(obj), formatSmbUriAuthority(host, savedPort(obj)), share, user, domain, savedService(obj))
                    }.getOrNull()?.let(::add)
                }
            }
        } catch (_: Exception) {
            emptyList()
        }
    }

    suspend fun save(endpoint: SmbEndpoint) = withContext(Dispatchers.IO) {
        val existing = runCatching { readDecryptedArray() }.getOrElse { JSONArray() }
        val targetId = smbProfileId(endpoint.host, endpoint.share, endpoint.user, endpoint.port)
        val updated = JSONArray()
        updated.put(
            JSONObject()
                .put("host", endpoint.host)
                .put("port", endpoint.port)
                .put("share", endpoint.share)
                .put("user", endpoint.user)
                .put("domain", endpoint.domain)
                .put("password", String(endpoint.password))
                .apply {
                    endpoint.service?.let {
                        put("nsd_service", JSONObject().put("name", it.name).put("type", it.type))
                    }
                }
        )
        for (i in 0 until existing.length()) {
            if (updated.length() >= 20) break
            val item = runCatching { existing.getJSONObject(i) }.getOrNull() ?: continue
            val id = runCatching { serverId(item) }.getOrNull() ?: continue
            if (id != targetId) updated.put(item)
        }
        writeEncryptedArray(updated)
    }

    suspend fun load(id: String? = null): SmbEndpoint? = withContext(Dispatchers.IO) {
        val array = readDecryptedArray()
        if (array.length() == 0) return@withContext null
        val chosen = if (id == null) {
            array.getJSONObject(0)
        } else {
            (0 until array.length()).mapNotNull { runCatching { array.getJSONObject(it) }.getOrNull() }.firstOrNull {
                runCatching { serverId(it) == id }.getOrDefault(false)
            } ?: return@withContext null
        }
        val service = savedService(chosen)
        SmbEndpoint(
            chosen.getString("host"),
            chosen.getString("share"),
            chosen.optString("user", ""),
            chosen.optString("domain", ""),
            chosen.optString("password", "").toCharArray(),
            port = savedPort(chosen),
            service = service,
        )
    }

    suspend fun remove(id: String) = withContext(Dispatchers.IO) {
        val array = runCatching { readDecryptedArray() }.getOrElse { return@withContext }
        val updated = JSONArray()
        for (i in 0 until array.length()) {
            val item = runCatching { array.getJSONObject(i) }.getOrNull() ?: continue
            val itemId = runCatching { serverId(item) }.getOrNull() ?: continue
            if (itemId != id) {
                updated.put(item)
            }
        }
        writeEncryptedArray(updated)
    }

    suspend fun forget() = withContext(Dispatchers.IO) {
        check(prefs.edit().clear().commit())
        KeyStore.getInstance("AndroidKeyStore").apply { load(null); deleteEntry(alias) }
    }
}
