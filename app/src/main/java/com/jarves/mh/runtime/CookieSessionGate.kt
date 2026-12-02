package com.jarves.mh.runtime

import android.webkit.CookieManager
import com.jarves.mh.data.ApiKeyVault
import org.json.JSONObject

/**
 * Cookie session gate: a token gate that pulls **web session cookies** from
 * multiple providers automatically.
 *
 * Flow (fully automatic after one tap):
 * 1. The user taps "Sign in" on a provider card; [com.jarves.mh.ui.CookieLoginScreen]
 *    opens the provider's login page in a WebView.
 * 2. The gate polls the WebView cookie jar until the provider's session
 *    cookie appears — no copy/paste, no manual token entry.
 * 3. The cookie is stored encrypted in [ApiKeyVault] under
 *    `COOKIE_SESSION_<PROVIDER>`; the PRoot engine (which cannot see Android's
 *    cookie jar) reads the snapshot from the vault.
 * 4. On every use, [ensureFreshTokenBlocking] re-pulls the cookie from the
 *    WebView jar and refreshes the vault snapshot, so sessions stay current
 *    with zero user action. WebView cookies persist across app restarts, so
 *    re-login is only needed after an explicit sign-out or a provider-side
 *    session expiry.
 *
 * Each [ProviderDef] names the login page, the session cookie(s) to capture
 * (primary first), and the provider's web API base URL for future protocol
 * adapters. When [ProviderDef.enginePoolId] is set, captured tokens also
 * mirror into that vault pool so engine bridges pick them up unchanged.
 */
class CookieSessionGate(private val vault: ApiKeyVault) {

    data class ProviderDef(
        val id: String,
        val displayName: String,
        val loginUrl: String,
        /** Session cookie names to capture, primary first. */
        val cookieNames: List<String>,
        /** Web API base URL (for future protocol adapters). */
        val apiBaseUrl: String,
        /** When set, captured tokens also mirror into this vault pool id. */
        val enginePoolId: String? = null,
    )

    fun isSignedIn(def: ProviderDef): Boolean = vault.get(vaultId(def)) != null

    /** Vault snapshot of the session token (safe to call from any thread). */
    fun getSessionToken(def: ProviderDef): String? =
        vault.get(vaultId(def))?.let {
            runCatching { JSONObject(it).optString("access_token") }.getOrNull()
        }?.takeIf { it.isNotBlank() }

    /**
     * The automatic refresh: re-pull the session cookie from the WebView jar
     * and update the vault snapshot. Falls back to the snapshot when the jar
     * has no cookie (e.g. WebView not initialized yet). Blocking; call off
     * the main thread.
     */
    fun ensureFreshTokenBlocking(def: ProviderDef): String? =
        captureFromCookieJar(def) ?: getSessionToken(def)

    /**
     * Read the provider's session cookie(s) from the WebView cookie jar,
     * store the snapshot, and return the token. Returns null when the session
     * cookie is not present yet (login still in progress).
     */
    fun captureFromCookieJar(def: ProviderDef): String? {
        val header = runCatching {
            CookieManager.getInstance().getCookie(def.loginUrl)
        }.getOrNull() ?: return null
        val cookies = parseCookieHeader(header)
        val token = def.cookieNames.firstNotNullOfOrNull { cookies[it] } ?: return null
        store(def, token, cookies)
        return token
    }

    /** Clear the vault snapshot and expire the WebView session cookie(s). */
    fun signOut(def: ProviderDef) {
        vault.remove(vaultId(def))
        def.enginePoolId?.let { vault.remove(it) }
        val manager = runCatching { CookieManager.getInstance() }.getOrNull() ?: return
        for (name in def.cookieNames) {
            manager.setCookie(
                def.loginUrl,
                "$name=; Expires=Thu, 01 Jan 1970 00:00:00 GMT; Path=/; Secure",
            )
        }
        manager.flush()
    }

    private fun store(def: ProviderDef, token: String, cookies: Map<String, String>) {
        val record = JSONObject()
            .put("access_token", token)
            .put("cookie_name", def.cookieNames.firstOrNull { cookies.containsKey(it) })
            .put("captured_at", System.currentTimeMillis())
            .put("login_url", def.loginUrl)
        vault.put(vaultId(def), record.toString())
        def.enginePoolId?.let { vault.put(it, token) }
    }

    private fun vaultId(def: ProviderDef) = VAULT_PREFIX + def.id

    private fun parseCookieHeader(header: String): Map<String, String> {
        val out = LinkedHashMap<String, String>()
        for (part in header.split(';')) {
            val trimmed = part.trim()
            val eq = trimmed.indexOf('=')
            if (eq > 0) {
                out[trimmed.substring(0, eq).trim()] = trimmed.substring(eq + 1).trim()
            }
        }
        return out
    }

    companion object {
        const val VAULT_PREFIX = "COOKIE_SESSION_"

        val PROVIDERS: List<ProviderDef> = listOf(
            ProviderDef(
                id = "CLAUDE",
                displayName = "Claude",
                loginUrl = "https://claude.ai/login",
                cookieNames = listOf("sessionKey"),
                apiBaseUrl = "https://claude.ai/api",
            ),
            ProviderDef(
                id = "CHATGPT",
                displayName = "ChatGPT",
                loginUrl = "https://chatgpt.com/auth/login",
                cookieNames = listOf("__Secure-next-auth.session-token"),
                apiBaseUrl = "https://chatgpt.com/backend-api",
            ),
            ProviderDef(
                id = "GEMINI",
                displayName = "Gemini",
                loginUrl = "https://gemini.google.com/app",
                cookieNames = listOf("__Secure-1PSID", "__Secure-1PSIDTS"),
                apiBaseUrl = "https://gemini.google.com/_/BardChatUi",
            ),
            ProviderDef(
                id = "PERPLEXITY",
                displayName = "Perplexity",
                loginUrl = "https://www.perplexity.ai/login",
                cookieNames = listOf("__Secure-next-auth.session-token"),
                apiBaseUrl = "https://www.perplexity.ai/rest",
            ),
            ProviderDef(
                id = "KIMI",
                displayName = "Kimi",
                loginUrl = "https://chat.kimi.com/",
                cookieNames = listOf("kimi-auth"),
                apiBaseUrl = "https://chat.kimi.com/api",
            ),
            ProviderDef(
                id = "COPILOT",
                displayName = "Copilot",
                loginUrl = "https://copilot.microsoft.com/",
                cookieNames = listOf("_U"),
                apiBaseUrl = "https://copilot.microsoft.com",
            ),
        )

        fun provider(id: String): ProviderDef? = PROVIDERS.firstOrNull { it.id == id }
    }
}
