package com.tubeflow.app.security

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * Pure parser converting Netscape cookies.txt, JSON Cookie-Editor exports, or raw Cookie headers
 * into clean Netscape format usable by yt-dlp. Extracted for unit testing.
 */
object CookieParser {

    fun toNetscapeFormat(rawInput: String): String {
        val trimmed = rawInput.trim()
        if (trimmed.isEmpty()) return ""

        // Case 1: JSON array exported by Cookie-Editor / EditThisCookie
        if (trimmed.startsWith("[")) {
            return parseJsonCookies(trimmed)
        }

        // Case 2: Already Netscape cookie format (tab-separated 7 columns or header)
        if (trimmed.contains("# Netscape HTTP Cookie File", ignoreCase = true) ||
            trimmed.lines().any { line ->
                val t = line.trim()
                !t.startsWith("#") && t.split('\t').size >= 7
            }
        ) {
            return buildString {
                appendLine("# Netscape HTTP Cookie File")
                trimmed.lines().forEach { line ->
                    val raw = line.trim()
                    if (raw.isEmpty() || raw.startsWith("#")) return@forEach
                    val cols = raw.split('\t')
                    if (cols.size >= 7) {
                        val domain = sanitizeDomain(cols[0])
                        if (domain.isNotEmpty()) {
                            val includeSub = cols[1].uppercase().let { if (it == "TRUE") "TRUE" else "FALSE" }
                            val path = cols[2].ifBlank { "/" }
                            val secure = cols[3].uppercase().let { if (it == "TRUE") "TRUE" else "FALSE" }
                            val expiry = cols[4].toLongOrNull()?.toString() ?: "0"
                            val name = cols[5].trim()
                            val value = cols[6].trim()
                            if (name.isNotEmpty()) {
                                appendLine("$domain\t$includeSub\t$path\t$secure\t$expiry\t$name\t$value")
                            }
                        }
                    }
                }
            }.trim()
        }

        // Case 3: Raw HTTP Cookie header (name=value; name2=value2)
        val pairs = trimmed
            .removePrefix("Cookie:")
            .removePrefix("cookie:")
            .split(';')
            .mapNotNull { part ->
                val idx = part.indexOf('=')
                if (idx <= 0) return@mapNotNull null
                val name = part.substring(0, idx).trim()
                val value = part.substring(idx + 1).trim()
                if (name.isEmpty()) null else name to value
            }

        if (pairs.isEmpty()) return ""

        val expiry = (System.currentTimeMillis() / 1000L) + 365L * 24L * 3600L
        return buildString {
            appendLine("# Netscape HTTP Cookie File")
            pairs.forEach { (name, value) ->
                appendLine(".youtube.com\tTRUE\t/\tTRUE\t$expiry\t$name\t$value")
            }
        }.trim()
    }

    private fun parseJsonCookies(jsonText: String): String {
        return runCatching {
            val arr = JSONArray(jsonText)
            buildString {
                appendLine("# Netscape HTTP Cookie File")
                for (i in 0 until arr.length()) {
                    val obj = arr.optJSONObject(i) ?: continue
                    val domain = sanitizeDomain(obj.optString("domain", ".youtube.com"))
                    val name = obj.optString("name", "").trim()
                    val value = obj.optString("value", "")
                    if (domain.isEmpty() || name.isEmpty()) continue
                    val includeSub = if (domain.startsWith(".")) "TRUE" else "FALSE"
                    val path = obj.optString("path", "/").ifBlank { "/" }
                    val secure = if (obj.optBoolean("secure", true)) "TRUE" else "FALSE"
                    val expiry = obj.optDouble("expirationDate", 0.0).toLong().coerceAtLeast(0L)
                    appendLine("$domain\t$includeSub\t$path\t$secure\t$expiry\t$name\t$value")
                }
            }.trim()
        }.getOrDefault("")
    }

    fun sanitizeDomain(raw: String): String {
        var d = raw.trim().lowercase()
        d = d.removePrefix("https://").removePrefix("http://")
        d = d.substringBefore("/").substringBefore(":")
        return if (d.matches(Regex("^[.]?[a-z0-9.-]+\\.[a-z]{2,}$"))) d else ""
    }

    fun countCookies(netscapeText: String): Int {
        return netscapeText.lines().count { line ->
            val t = line.trim()
            t.isNotEmpty() && !t.startsWith("#") && t.split('\t').size >= 7
        }
    }
}

/**
 * Encrypts imported YouTube cookies using an Android Keystore AES-GCM key
 * and writes a temporary plaintext file only while yt-dlp executes.
 */
class CookieStore(private val context: Context) {

    private val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    fun saveRawCookies(rawInput: String): Int {
        val normalized = CookieParser.toNetscapeFormat(rawInput)
        val count = CookieParser.countCookies(normalized)
        if (count == 0) {
            throw IllegalArgumentException("No valid cookies detected. Use Netscape, JSON, or Cookie header format.")
        }
        val encrypted = encrypt(normalized)
        prefs.edit()
            .putString(KEY_ENC_COOKIES, encrypted)
            .putInt(KEY_COOKIE_COUNT, count)
            .putLong(KEY_UPDATED_AT, System.currentTimeMillis())
            .apply()
        return count
    }

    fun clear() {
        prefs.edit().clear().apply()
        runCatching { File(context.cacheDir, TEMP_COOKIE_FILE).delete() }
    }

    fun hasCookies(): Boolean = prefs.getInt(KEY_COOKIE_COUNT, 0) > 0

    fun getStatusJson(): JSONObject {
        return JSONObject().apply {
            put("connected", hasCookies())
            put("cookieCount", prefs.getInt(KEY_COOKIE_COUNT, 0))
            put("updatedAt", prefs.getLong(KEY_UPDATED_AT, 0L))
        }
    }

    /**
     * Runs [block] with an optional temporary Netscape cookies file path,
     * always deleting the plaintext copy immediately afterward.
     */
    fun <T> withTempCookieFile(block: (cookieFile: File?) -> T): T {
        val encrypted = prefs.getString(KEY_ENC_COOKIES, null)
        if (encrypted.isNullOrBlank()) return block(null)

        val tempFile = File(context.cacheDir, TEMP_COOKIE_FILE)
        return try {
            val plaintext = decrypt(encrypted)
            tempFile.writeText(plaintext)
            block(tempFile)
        } catch (_: Exception) {
            block(null)
        } finally {
            runCatching {
                if (tempFile.exists()) {
                    tempFile.writeText("")
                    tempFile.delete()
                }
            }
        }
    }

    private fun getOrCreateKey(): SecretKey {
        val ks = KeyStore.getInstance(KEYSTORE_PROVIDER).apply { load(null) }
        val existing = ks.getKey(KEY_ALIAS, null) as? SecretKey
        if (existing != null) return existing

        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, KEYSTORE_PROVIDER)
        val spec = KeyGenParameterSpec.Builder(
            KEY_ALIAS,
            KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
        )
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setKeySize(256)
            .build()
        generator.init(spec)
        return generator.generateKey()
    }

    private fun encrypt(plaintext: String): String {
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, getOrCreateKey())
        val iv = cipher.iv
        val cipherText = cipher.doFinal(plaintext.toByteArray(Charsets.UTF_8))
        return Base64.encodeToString(iv, Base64.NO_WRAP) + ":" +
            Base64.encodeToString(cipherText, Base64.NO_WRAP)
    }

    private fun decrypt(encoded: String): String {
        val parts = encoded.split(":", limit = 2)
        require(parts.size == 2) { "Invalid encrypted payload" }
        val iv = Base64.decode(parts[0], Base64.NO_WRAP)
        val cipherText = Base64.decode(parts[1], Base64.NO_WRAP)
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.DECRYPT_MODE, getOrCreateKey(), GCMParameterSpec(128, iv))
        return String(cipher.doFinal(cipherText), Charsets.UTF_8)
    }

    companion object {
        private const val PREFS_NAME = "tubeflow_cookies"
        private const val KEY_ENC_COOKIES = "enc_cookies"
        private const val KEY_COOKIE_COUNT = "cookie_count"
        private const val KEY_UPDATED_AT = "updated_at"
        private const val KEYSTORE_PROVIDER = "AndroidKeyStore"
        private const val KEY_ALIAS = "tubeflow_cookie_aes"
        private const val TRANSFORMATION = "AES/GCM/NoPadding"
        private const val TEMP_COOKIE_FILE = "yt_cookies_tmp.txt"
    }
}
