package com.jarves.mh.ui

import android.webkit.CookieManager
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.viewinterop.AndroidView
import com.jarves.mh.R
import com.jarves.mh.data.ApiKeyVault
import com.jarves.mh.runtime.CookieSessionGate
import kotlinx.coroutines.delay

/**
 * Full-screen WebView login for a cookie session gate. The provider's login
 * page loads in the WebView; the gate polls the cookie jar every second and
 * finishes automatically as soon as the session cookie appears. The "Done"
 * button is a manual fallback in case a provider's cookie name changes.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CookieLoginScreen(
    def: CookieSessionGate.ProviderDef,
    onFinished: () -> Unit,
) {
    val context = LocalContext.current
    val gate = remember { CookieSessionGate(ApiKeyVault(context)) }

    LaunchedEffect(def.id) {
        while (true) {
            delay(1000)
            if (gate.captureFromCookieJar(def) != null) {
                onFinished()
                break
            }
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.cookie_gate_login_title, def.displayName)) },
                navigationIcon = {
                    IconButton(onClick = onFinished) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = null)
                    }
                },
            )
        },
        bottomBar = {
            Button(
                onClick = onFinished,
                modifier = Modifier.fillMaxWidth().padding(horizontal = 18.dp, vertical = 10.dp),
            ) {
                Text(stringResource(R.string.cookie_gate_done))
            }
        },
    ) { padding ->
        Column(Modifier.fillMaxSize().padding(padding)) {
            AndroidView(
                modifier = Modifier.fillMaxSize().weight(1f),
                factory = { ctx ->
                    WebView(ctx).apply wv@{
                        webViewClient = WebViewClient()
                        settings.javaScriptEnabled = true
                        settings.domStorageEnabled = true
                        settings.loadWithOverviewMode = true
                        settings.useWideViewPort = true
                        CookieManager.getInstance().apply {
                            setAcceptCookie(true)
                            // Third-party cookies are scoped to the WebView instance.
                            setAcceptThirdPartyCookies(this@wv, true)
                        }
                        loadUrl(def.loginUrl)
                    }
                },
            )
        }
    }
}
