package com.jarves.mh.runtime

import android.util.Base64
import android.util.Log
import com.jarves.mh.data.ApiKeyVault
import com.jarves.mh.model.ProviderKind
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.security.MessageDigest
import java.security.SecureRandom
import org.json.JSONObject

/**
 * Token gate for Qwen: signs the user in with the free Qwen OAuth 2.0
 * **device flow** (RFC 8628 + PKCE) — the same flow Qwen Code uses — and then
 * keeps the access token fresh automatically. No API key, no payment method.
 *
 * Endpoints, client id, and scope mirror the official Qwen Code CLI
 * (QwenLM/qwen-code, Apache-2.0). The resulting token is an OpenAI-compatible
 * bearer for the account's `resource_url` (default `portal.qwen.ai`).
 *
 * Storage: the full credential record (access + refresh token, expiry,
 * resource URL) is encrypted in [ApiKeyVault] under [STATE_ID]; the current
 * access token is mirrored to the provider pool id `ProviderKind.QWEN.name`
 * so the existing `secretFor` plumbing of both engines picks it up unchanged.
 * [ensureFreshTokenBlocking] is the automatic part: call it before launching
 * an engine and it refreshes transparently when the token is near expiry.
 */
class QwenTokenGate(private val vault: ApiKeyVault) {

    data class DeviceAuth(
        val deviceCode: String,
        val userCode: String,
        val verificationUri: String,
        val verificationUriComplete: String,
        val expiresInSeconds: Int,
        val codeVerifier: String,
        /** Server-requested poll interval; grows on slow_down responses. */
        var pollIntervalSeconds: Int = 5,
    )

    sealed interface Poll {
        data object Pending : Poll
        data object SlowDown : Poll
        data class Success(val resourceUrl: String?) : Poll
        data class Failed(val reason: String) : Poll
    }

    fun isSignedIn(): Boolean = readState()?.optString("refresh_token").isNullOrBlank().not()

    fun signOut() {
        vault.remove(STATE_ID)
        vault.remove(ProviderKind.QWEN.name)
    }

    /** Resource endpoint for API calls, e.g. https://portal.qwen.ai/v1 */
    fun resourceBaseUrl(): String {
        val host = readState()?.optString("resource_url").orEmpty().ifBlank { "portal.qwen.ai" }
        val trimmed = host.removePrefix("https://").removePrefix("http://").trimEnd('/')
        return "https://$trimmed/v1"
    }

    /** Step 1: request a device + user code pair. Blocking; call on Dispatchers.IO. */
    fun startDeviceFlow(): DeviceAuth {
        val verifier = randomUrlSafe(32)
        val challenge = sha256UrlSafe(verifier)
        val body = form(
            "client_id" to CLIENT_ID,
            "scope" to SCOPE,
            "code_challenge" to challenge,
            "code_challenge_method" to "S256",
        )
        val json = post(DEVICE_CODE_ENDPOINT, body)
        val device = json.optString("device_code")
        require(device.isNotBlank()) {
            "Qwen device authorization failed: " + json.optString("error_description", json.toString())
        }
        return DeviceAuth(
            deviceCode = device,
            userCode = json.optString("user_code"),
            verificationUri = json.optString("verification_uri"),
            verificationUriComplete = json.optString("verification_uri_complete"),
            expiresInSeconds = json.optInt("expires_in", 600),
            codeVerifier = verifier,
        )
    }

    /** Step 2: poll once for the token. Blocking; call on Dispatchers.IO in a loop. */
    fun pollOnce(auth: DeviceAuth): Poll {
        val body = form(
            "grant_type" to GRANT_TYPE,
            "client_id" to CLIENT_ID,
            "device_code" to auth.deviceCode,
            "code_verifier" to auth.codeVerifier,
        )
        val json = runCatching { post(TOKEN_ENDPOINT, body) }.getOrElse {
            return Poll.Failed(it.message ?: "network error")
        }
        val error = json.optString("error")
        return when {
            json.optString("access_token").isNotBlank() -> {
                storeCredentials(json)
                Poll.Success(json.optString("resource_url").takeIf { it.isNotBlank() })
            }
            error == "authorization_pending" -> Poll.Pending
            error == "slow_down" -> { auth.pollIntervalSeconds += 5; Poll.SlowDown }
            error.isNotBlank() -> Poll.Failed(json.optString("error_description", error))
            else -> Poll.Pending
        }
    }

    /**
     * The automatic gate: returns a valid access token, refreshing it first
     * when it expires within [EXPIRY_MARGIN_MS]. Returns null when signed out
     * or when a refresh fails terminally (the stored grant is then cleared,
     * matching Qwen Code's 400-means-reauthenticate behavior).
     * Blocking; call off the main thread.
     */
    fun ensureFreshTokenBlocking(): String? {
        val state = readState() ?: return null
        val access = state.optString("access_token")
        val expiry = state.optLong("expiry_date", 0L)
        if (access.isNotBlank() && System.currentTimeMillis() < expiry - EXPIRY_MARGIN_MS) return access
        val refresh = state.optString("refresh_token")
        if (refresh.isBlank()) return access.takeIf { it.isNotBlank() }
        val json = runCatching {
            post(TOKEN_ENDPOINT, form(
                "grant_type" to "refresh_token",
                "client_id" to CLIENT_ID,
                "refresh_token" to refresh,
            ))
        }.getOrElse {
            Log.w(TAG, "Qwen token refresh failed transiently", it)
            return access.takeIf { it.isNotBlank() } // network blip: try the old token
        }
        if (json.optString("access_token").isBlank()) {
            Log.w(TAG, "Qwen refresh grant rejected; sign-in required again")
            signOut()
            return null
        }
        // Keep previous refresh_token/resource_url when the server omits them.
        if (json.optString("refresh_token").isBlank()) json.put("refresh_token", refresh)
        if (json.optString("resource_url").isBlank()) {
            json.put("resource_url", state.optString("resource_url"))
        }
        storeCredentials(json)
        return json.optString("access_token")
    }

    private fun storeCredentials(json: JSONObject) {
        val expiresIn = json.optLong("expires_in", 3600)
        val record = JSONObject()
            .put("access_token", json.optString("access_token"))
            .put("refresh_token", json.optString("refresh_token"))
            .put("token_type", json.optString("token_type", "Bearer"))
            .put("resource_url", json.optString("resource_url"))
            .put("expiry_date", System.currentTimeMillis() + expiresIn * 1000)
        vault.put(STATE_ID, record.toString())
        vault.put(ProviderKind.QWEN.name, json.optString("access_token"))
    }

    private fun readState(): JSONObject? =
        vault.get(STATE_ID)?.let { runCatching { JSONObject(it) }.getOrNull() }

    private fun post(endpoint: String, body: String): JSONObject {
        val connection = (URL(endpoint).openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            connectTimeout = 15_000
            readTimeout = 30_000
            doOutput = true
            setRequestProperty("Content-Type", "application/x-www-form-urlencoded")
            setRequestProperty("Accept", "application/json")
        }
        return try {
            connection.outputStream.use { it.write(body.toByteArray()) }
            val stream = if (connection.responseCode in 200..299) {
                connection.inputStream
            } else {
                connection.errorStream ?: connection.inputStream
            }
            val text = stream.bufferedReader().use { it.readText() }
            runCatching { JSONObject(text) }.getOrElse {
                JSONObject().put("error", "http_${connection.responseCode}")
                    .put("error_description", text.take(300))
            }
        } finally {
            connection.disconnect()
        }
    }

    private fun form(vararg pairs: Pair<String, String>): String =
        pairs.joinToString("&") { (k, v) ->
            URLEncoder.encode(k, "UTF-8") + "=" + URLEncoder.encode(v, "UTF-8")
        }

    private fun randomUrlSafe(bytes: Int): String {
        val raw = ByteArray(bytes).also { SecureRandom().nextBytes(it) }
        return Base64.encodeToString(raw, Base64.URL_SAFE or Base64.NO_PADDING or Base64.NO_WRAP)
    }

    private fun sha256UrlSafe(value: String): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(value.toByteArray())
        return Base64.encodeToString(digest, Base64.URL_SAFE or Base64.NO_PADDING or Base64.NO_WRAP)
    }

    companion object {
        private const val TAG = "QwenTokenGate"
        internal const val STATE_ID = "QWEN_OAUTH_STATE"
        private const val BASE = "https://chat.qwen.ai"
        private const val DEVICE_CODE_ENDPOINT = "$BASE/api/v1/oauth2/device/code"
        private const val TOKEN_ENDPOINT = "$BASE/api/v1/oauth2/token"
        // Public client id + scope of the official Qwen Code CLI device flow.
        private const val CLIENT_ID = "f0304373b74a44d2b584a3fb70ca9e56"
        private const val SCOPE = "openid profile email model.completion"
        private const val GRANT_TYPE = "urn:ietf:params:oauth:grant-type:device_code"
        private const val EXPIRY_MARGIN_MS = 5 * 60 * 1000L
    }
}
