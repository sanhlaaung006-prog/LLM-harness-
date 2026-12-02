package com.jarves.mh.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import android.content.Intent
import androidx.core.net.toUri
import com.jarves.mh.R
import com.jarves.mh.data.ApiKeyVault
import com.jarves.mh.runtime.CookieSessionGate
import com.jarves.mh.runtime.QwenTokenGate
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.material3.Button
import com.jarves.mh.model.AgentKind
import com.jarves.mh.model.DEEPSEEK_HARNESS_PROVIDERS
import com.jarves.mh.model.ProviderKind
import com.jarves.mh.model.providersForAgent

/**
 * Unified API key manager: one place to save, activate, and remove provider
 * keys for every engine (DeepSeek Harness, Claude Code). Keys live in
 * [ApiKeyVault] (Android Keystore AES-GCM); the same pool feeds both engines,
 * so an OpenRouter key entered once serves either. DeepSeek account sign-in is
 * separate (Settings -> DeepSeek account) and does not appear here.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ApiKeysScreen(onBack: () -> Unit, onCookieLogin: (String) -> Unit = {}) {
    val context = LocalContext.current
    val vault = remember { ApiKeyVault(context) }
    var revision by remember { mutableIntStateOf(0) }
    var addingFor by remember { mutableStateOf<ProviderKind?>(null) }

    val claudeProviders = remember { providersForAgent(AgentKind.CLAUDE_CODE).toSet() }
    // CLAUDE is subscription login, not an API key; it has no vault pool.
    val providers = remember { ProviderKind.entries.filter { it != ProviderKind.CLAUDE } }

    addingFor?.let { kind ->
        AddKeyDialog(
            provider = kind,
            onDismiss = { addingFor = null },
            onSave = { name, secret ->
                vault.add(kind.name, name, secret)
                addingFor = null
                revision++
            },
        )
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.api_keys_title)) },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = null)
                    }
                },
            )
        },
    ) { padding ->
        LazyColumn(
            Modifier.fillMaxSize().padding(padding).imePadding(),
            contentPadding = PaddingValues(horizontal = 18.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            item {
                Text(
                    stringResource(R.string.api_keys_screen_hint),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            items(providers, key = { it.name }) { kind ->
                if (kind == ProviderKind.QWEN) {
                    QwenGateCard(
                        vault = vault,
                        revision = revision,
                        onChanged = { revision++ },
                    )
                } else {
                    ProviderKeyCard(
                        kind = kind,
                        vault = vault,
                        revision = revision,
                        engineLabel = engineLabelFor(kind, claudeProviders),
                        onChanged = { revision++ },
                        onAdd = { addingFor = kind },
                    )
                }
            }
            item {
                Text(
                    stringResource(R.string.cookie_gate_title),
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onSurface,
                )
            }
            item {
                Text(
                    stringResource(R.string.cookie_gate_subtitle),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            items(CookieSessionGate.PROVIDERS, key = { "cookie-" + it.id }) { def ->
                CookieGateCard(
                    def = def,
                    vault = vault,
                    revision = revision,
                    onSignIn = { onCookieLogin(def.id) },
                    onChanged = { revision++ },
                )
            }
        }
    }
}

@Composable
private fun engineLabelFor(kind: ProviderKind, claudeProviders: Set<ProviderKind>): String {
    val dsh = kind in DEEPSEEK_HARNESS_PROVIDERS
    val claude = kind in claudeProviders
    return when {
        dsh && claude -> stringResource(R.string.api_keys_engines_both)
        dsh -> stringResource(R.string.api_keys_engines_dsh)
        else -> stringResource(R.string.api_keys_engines_claude)
    }
}

@Composable
private fun ProviderKeyCard(
    kind: ProviderKind,
    vault: ApiKeyVault,
    revision: Int,
    engineLabel: String,
    onChanged: () -> Unit,
    onAdd: () -> Unit,
) {
    // revision is read so the list re-queries after every vault mutation.
    val keys = remember(revision, kind) { vault.list(kind.name) }
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(kind.localizedTitle(), style = MaterialTheme.typography.titleMedium)
            Text(
                engineLabel,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            if (keys.isEmpty()) {
                Text(
                    stringResource(R.string.api_keys_empty),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            keys.forEach { info ->
                Row(verticalAlignment = Alignment.CenterVertically) {
                    RadioButton(
                        selected = info.isActive,
                        onClick = {
                            vault.activate(kind.name, info.id)
                            onChanged()
                        },
                    )
                    Column(Modifier.weight(1f)) {
                        Text(info.name, style = MaterialTheme.typography.bodyMedium)
                        if (info.isActive) {
                            Text(
                                stringResource(R.string.api_keys_active),
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.primary,
                            )
                        }
                    }
                    IconButton(onClick = {
                        vault.remove(kind.name, info.id)
                        onChanged()
                    }) {
                        Icon(
                            Icons.Default.Delete,
                            contentDescription = stringResource(R.string.api_keys_delete),
                        )
                    }
                }
            }
            TextButton(onClick = onAdd) { Text(stringResource(R.string.api_keys_add)) }
        }
    }
}

/**
 * Token gate card: no key entry. One tap starts the Qwen OAuth device flow —
 * the browser opens on the confirmation page, the app polls until the grant
 * lands, and from then on the token refreshes automatically before each run.
 */
/**
 * Cookie session gate card: no key entry. One tap opens the provider's login
 * page in a WebView; the gate pulls the session cookie automatically once
 * sign-in completes and keeps the vault snapshot fresh on every use.
 */
@Composable
private fun CookieGateCard(
    def: CookieSessionGate.ProviderDef,
    vault: ApiKeyVault,
    revision: Int,
    onSignIn: () -> Unit,
    onChanged: () -> Unit,
) {
    val gate = remember { CookieSessionGate(vault) }
    val signedIn = remember(revision) { gate.isSignedIn(def) }

    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(def.displayName, style = MaterialTheme.typography.titleMedium)
            Text(
                def.loginUrl,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            if (signedIn) {
                Text(
                    stringResource(R.string.cookie_gate_signed_in),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.primary,
                )
                TextButton(onClick = {
                    gate.signOut(def)
                    onChanged()
                }) { Text(stringResource(R.string.cookie_gate_signout)) }
            } else {
                Button(onClick = onSignIn) {
                    Text(stringResource(R.string.cookie_gate_signin))
                }
            }
        }
    }
}

@Composable
private fun QwenGateCard(
    vault: ApiKeyVault,
    revision: Int,
    onChanged: () -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val gate = remember { QwenTokenGate(vault) }
    val signedIn = remember(revision) { gate.isSignedIn() }
    var busyText by remember { mutableStateOf<String?>(null) }

    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(ProviderKind.QWEN.localizedTitle(), style = MaterialTheme.typography.titleMedium)
            Text(
                stringResource(R.string.qwen_gate_free_tier),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            when {
                busyText != null -> Text(
                    busyText.orEmpty(),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                signedIn -> {
                    Text(
                        stringResource(R.string.qwen_gate_signed_in),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.primary,
                    )
                    TextButton(onClick = {
                        gate.signOut()
                        onChanged()
                    }) { Text(stringResource(R.string.qwen_gate_signout)) }
                }
                else -> Button(onClick = {
                    scope.launch {
                        val waiting = AppStrings.get(context, R.string.qwen_gate_waiting)
                        val failed = AppStrings.get(context, R.string.qwen_gate_failed)
                        busyText = "…"
                        val outcome = withContext(Dispatchers.IO) {
                            runCatching {
                                val auth = gate.startDeviceFlow()
                                withContext(Dispatchers.Main) {
                                    busyText = String.format(waiting, auth.userCode)
                                    runCatching {
                                        context.startActivity(
                                            Intent(Intent.ACTION_VIEW, auth.verificationUriComplete.toUri())
                                                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                                        )
                                    }
                                }
                                val deadline = System.currentTimeMillis() + auth.expiresInSeconds * 1000L
                                var result: QwenTokenGate.Poll = QwenTokenGate.Poll.Pending
                                while (System.currentTimeMillis() < deadline) {
                                    delay(auth.pollIntervalSeconds * 1000L)
                                    result = gate.pollOnce(auth)
                                    if (result is QwenTokenGate.Poll.Success ||
                                        result is QwenTokenGate.Poll.Failed
                                    ) break
                                }
                                result
                            }.getOrElse { QwenTokenGate.Poll.Failed(it.message ?: "error") }
                        }
                        busyText = when (outcome) {
                            is QwenTokenGate.Poll.Success -> null
                            is QwenTokenGate.Poll.Failed -> String.format(failed, outcome.reason)
                            else -> String.format(failed, "timeout")
                        }
                        onChanged()
                    }
                }) { Text(stringResource(R.string.qwen_gate_signin)) }
            }
        }
    }
}

@Composable
private fun AddKeyDialog(
    provider: ProviderKind,
    onDismiss: () -> Unit,
    onSave: (name: String, secret: String) -> Unit,
) {
    var name by remember { mutableStateOf("") }
    var secret by remember { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(provider.localizedTitle()) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    label = { Text(stringResource(R.string.api_keys_name_hint)) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = secret,
                    onValueChange = { secret = it },
                    label = { Text(stringResource(R.string.api_keys_secret_hint)) },
                    singleLine = true,
                    visualTransformation = PasswordVisualTransformation(),
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        },
        confirmButton = {
            TextButton(
                enabled = secret.isNotBlank(),
                onClick = {
                    onSave(name.ifBlank { defaultKeyLabel(provider) }, secret.trim())
                },
            ) { Text(stringResource(R.string.api_keys_save)) }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.api_keys_cancel)) }
        },
    )
}

/** Default label when the user leaves the name blank. Not composable-scoped at call time. */
private fun defaultKeyLabel(provider: ProviderKind): String = provider.title
