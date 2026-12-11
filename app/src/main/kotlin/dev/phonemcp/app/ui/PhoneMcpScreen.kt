@file:OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)

package dev.phonemcp.app.ui

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.StringRes
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Build
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.automirrored.filled.List
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.ElevatedCard
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedCard
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import dev.phonemcp.app.BuildConfig
import dev.phonemcp.app.R
import dev.phonemcp.app.server.ActivityEntry
import dev.phonemcp.app.server.ClientInfo
import dev.phonemcp.app.server.ServerState
import dev.phonemcp.app.settings.Settings
import kotlinx.coroutines.launch
import java.text.DateFormat
import java.util.Date
import android.provider.Settings as AndroidSettings

private const val PROJECT_URL = "https://github.com/kursatkaankara/phone_mcp"
private const val GUIDE_URL = "$PROJECT_URL#readme"

private enum class Tab(@StringRes val label: Int, val icon: ImageVector) {
    Server(R.string.tab_server, Icons.Filled.Home),
    Connectors(R.string.tab_connectors, Icons.Filled.Build),
    Activity(R.string.tab_activity, Icons.AutoMirrored.Filled.List),
    Preferences(R.string.tab_settings, Icons.Filled.Settings),
}

@Composable
fun PhoneMcpScreen(viewModel: MainViewModel = viewModel()) {
    val settings by viewModel.settings.collectAsStateWithLifecycle()
    val state by viewModel.serverState.collectAsStateWithLifecycle()
    val connectors by viewModel.connectors.collectAsStateWithLifecycle()
    val activity by viewModel.activity.collectAsStateWithLifecycle()
    val client by viewModel.lastClient.collectAsStateWithLifecycle()
    val device by viewModel.device.collectAsStateWithLifecycle()

    var tab by rememberSaveable { mutableStateOf(Tab.Server) }
    val snackbar = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()
    val clipboard = LocalClipboardManager.current
    val copiedText = stringResource(R.string.copied)
    val showMessage: (String) -> Unit = { message -> scope.launch { snackbar.showSnackbar(message) } }
    val copy: (String) -> Unit = { text ->
        clipboard.setText(AnnotatedString(text))
        showMessage(copiedText)
    }

    LifecycleResumeEffect(Unit) {
        viewModel.refresh()
        onPauseOrDispose { }
    }

    Scaffold(
        topBar = { TopAppBar(title = { Text(stringResource(R.string.app_name)) }) },
        bottomBar = {
            NavigationBar {
                Tab.entries.forEach { item ->
                    NavigationBarItem(
                        selected = tab == item,
                        onClick = { tab = item },
                        icon = { Icon(item.icon, contentDescription = null) },
                        label = { Text(stringResource(item.label)) },
                    )
                }
            }
        },
        snackbarHost = { SnackbarHost(snackbar) },
    ) { padding ->
        Box(
            Modifier
                .fillMaxSize()
                .padding(padding)
                .consumeWindowInsets(padding)
                .imePadding(),
        ) {
            when (tab) {
                Tab.Server -> ServerTab(viewModel, settings, state, client, device, copy)
                Tab.Connectors -> ConnectorsTab(viewModel, connectors)
                Tab.Activity -> ActivityTab(activity, onClear = viewModel::clearActivity)
                Tab.Preferences -> SettingsTab(viewModel, settings, device, showMessage)
            }
        }
    }
}

// ------------------------------------------------------------------------------------ server

@Composable
private fun ServerTab(
    vm: MainViewModel,
    settings: Settings,
    state: ServerState,
    client: ClientInfo?,
    device: DeviceUi,
    copy: (String) -> Unit,
) {
    val context = LocalContext.current
    val uriHandler = LocalUriHandler.current
    val notificationPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
        vm.startServer()
    }
    var showToken by rememberSaveable { mutableStateOf(false) }
    var confirmRegenerate by remember { mutableStateOf(false) }
    var publicUrl by rememberSaveable { mutableStateOf(settings.publicUrl) }
    val running = state is ServerState.Running || state is ServerState.Starting

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item {
            StatusCard(
                state = state,
                client = client,
                running = running,
                onStart = {
                    val needsNotificationPermission = Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
                        ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) !=
                        PackageManager.PERMISSION_GRANTED
                    if (needsNotificationPermission) {
                        notificationPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
                    } else {
                        vm.startServer()
                    }
                },
                onStop = vm::stopServer,
            )
        }
        item {
            ElevatedCard(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text(stringResource(R.string.connection_title), style = MaterialTheme.typography.titleMedium)
                    LabeledValue(stringResource(R.string.endpoint_local), "http://127.0.0.1:${settings.port}/mcp", copy)
                    if (settings.allowLan) {
                        device.localAddresses.forEach { address ->
                            LabeledValue(stringResource(R.string.endpoint_lan), "http://$address:${settings.port}/mcp", copy)
                        }
                    }

                    HorizontalDivider()
                    Text(stringResource(R.string.token_title), style = MaterialTheme.typography.titleSmall)
                    Text(
                        text = if (showToken) settings.token else "•".repeat(16) + settings.token.takeLast(4),
                        fontFamily = FontFamily.Monospace,
                        style = MaterialTheme.typography.bodyMedium,
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        TextButton(onClick = { showToken = !showToken }) {
                            Text(stringResource(if (showToken) R.string.action_hide else R.string.action_show))
                        }
                        TextButton(onClick = { copy(settings.token) }) { Text(stringResource(R.string.action_copy)) }
                        TextButton(onClick = { confirmRegenerate = true }) { Text(stringResource(R.string.action_regenerate)) }
                    }
                    Text(
                        stringResource(R.string.token_hint),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )

                    HorizontalDivider()
                    Text(stringResource(R.string.public_url_title), style = MaterialTheme.typography.titleSmall)
                    OutlinedTextField(
                        value = publicUrl,
                        onValueChange = {
                            publicUrl = it
                            vm.setPublicUrl(it)
                        },
                        label = { Text(stringResource(R.string.public_url_label)) },
                        placeholder = { Text("https://xxxx.trycloudflare.com") },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Text(
                        stringResource(R.string.public_url_hint),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    vm.connectorUrl(settings)?.let { url ->
                        LabeledValue(stringResource(R.string.connector_url_title), url, copy)
                        Text(
                            stringResource(R.string.connector_url_hint),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
        }
        item {
            OutlinedCard(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(stringResource(R.string.howto_title), style = MaterialTheme.typography.titleMedium)
                    Text(stringResource(R.string.howto_body), style = MaterialTheme.typography.bodyMedium)
                    TextButton(onClick = { uriHandler.openUri(GUIDE_URL) }) {
                        Text(stringResource(R.string.action_open_guide))
                    }
                }
            }
        }
    }

    if (confirmRegenerate) {
        AlertDialog(
            onDismissRequest = { confirmRegenerate = false },
            title = { Text(stringResource(R.string.regenerate_title)) },
            text = { Text(stringResource(R.string.regenerate_message)) },
            confirmButton = {
                TextButton(onClick = {
                    vm.regenerateToken()
                    confirmRegenerate = false
                }) { Text(stringResource(R.string.action_regenerate)) }
            },
            dismissButton = {
                TextButton(onClick = { confirmRegenerate = false }) { Text(stringResource(R.string.action_cancel)) }
            },
        )
    }
}

@Composable
private fun StatusCard(
    state: ServerState,
    client: ClientInfo?,
    running: Boolean,
    onStart: () -> Unit,
    onStop: () -> Unit,
) {
    val (label, color) = when (state) {
        is ServerState.Running -> stringResource(R.string.status_running) to Color(0xFF2E7D32)
        ServerState.Starting -> stringResource(R.string.status_starting) to Color(0xFFF9A825)
        is ServerState.Failed -> stringResource(R.string.status_failed) to MaterialTheme.colorScheme.error
        ServerState.Stopped -> stringResource(R.string.status_stopped) to MaterialTheme.colorScheme.outline
    }
    ElevatedCard(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    Modifier
                        .size(12.dp)
                        .clip(CircleShape)
                        .background(color),
                )
                Spacer(Modifier.width(10.dp))
                Text(label, style = MaterialTheme.typography.titleLarge)
            }
            when (state) {
                is ServerState.Running -> Text(
                    stringResource(R.string.server_listening, state.host, state.port),
                    style = MaterialTheme.typography.bodyMedium,
                )
                is ServerState.Failed -> Text(state.message, color = MaterialTheme.colorScheme.error)
                else -> Unit
            }
            if (client != null) {
                Text(
                    stringResource(R.string.last_client, client.name, formatTime(client.atMillis)),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            if (running) {
                FilledTonalButton(onClick = onStop, modifier = Modifier.fillMaxWidth()) {
                    Text(stringResource(R.string.action_stop))
                }
            } else {
                Button(onClick = onStart, modifier = Modifier.fillMaxWidth()) {
                    Text(stringResource(R.string.action_start))
                }
            }
        }
    }
}

@Composable
private fun LabeledValue(label: String, value: String, onCopy: (String) -> Unit) {
    Column {
        Text(label, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Row(verticalAlignment = Alignment.CenterVertically) {
            SelectionContainer(Modifier.weight(1f)) {
                Text(value, fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.bodyMedium)
            }
            TextButton(onClick = { onCopy(value) }) { Text(stringResource(R.string.action_copy)) }
        }
    }
}

// -------------------------------------------------------------------------------- connectors

@Composable
private fun ConnectorsTab(vm: MainViewModel, connectors: List<ConnectorUi>) {
    val context = LocalContext.current
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        vm.refresh()
    }
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item {
            Text(
                stringResource(R.string.connectors_intro),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        items(connectors, key = { it.id }) { connector ->
            ConnectorCard(
                connector = connector,
                onToggle = { vm.setConnectorEnabled(connector.id, it) },
                onGrant = { permissions -> launcher.launch(permissions.toTypedArray()) },
                onOpenSettings = { openAppSettings(context) },
                onToolToggle = vm::setToolEnabled,
            )
        }
    }
}

@Composable
private fun ConnectorCard(
    connector: ConnectorUi,
    onToggle: (Boolean) -> Unit,
    onGrant: (List<String>) -> Unit,
    onOpenSettings: () -> Unit,
    onToolToggle: (String, Boolean) -> Unit,
) {
    ElevatedCard(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(connector.name, style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
                Switch(checked = connector.enabled, onCheckedChange = onToggle)
            }
            Text(connector.description, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)

            HorizontalDivider()
            Text(stringResource(R.string.connectors_permissions), style = MaterialTheme.typography.titleSmall)
            connector.permissions.forEach { permission ->
                PermissionRow(permission, onGrant = { onGrant(listOf(permission.permission)) })
            }
            val missing = connector.permissions.filter { !it.granted }.map { it.permission }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (missing.size > 1) {
                    OutlinedButton(onClick = { onGrant(missing) }) { Text(stringResource(R.string.action_grant_all)) }
                }
                TextButton(onClick = onOpenSettings) { Text(stringResource(R.string.action_app_settings)) }
            }

            HorizontalDivider()
            Text(stringResource(R.string.connectors_tools), style = MaterialTheme.typography.titleSmall)
            connector.tools.forEach { tool ->
                ToolRow(tool, connectorEnabled = connector.enabled, onToggle = { onToolToggle(tool.name, it) })
            }
        }
    }
}

@Composable
private fun PermissionRow(permission: PermissionUi, onGrant: () -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Icon(
            imageVector = if (permission.granted) Icons.Filled.CheckCircle else Icons.Filled.Warning,
            contentDescription = null,
            tint = when {
                permission.granted -> MaterialTheme.colorScheme.primary
                permission.optional -> MaterialTheme.colorScheme.outline
                else -> MaterialTheme.colorScheme.error
            },
        )
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            val suffix = if (permission.optional) " · " + stringResource(R.string.permission_optional) else ""
            Text(permission.label + suffix, style = MaterialTheme.typography.bodyMedium)
            Text(permission.rationale, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        if (!permission.granted) {
            TextButton(onClick = onGrant) { Text(stringResource(R.string.action_grant)) }
        }
    }
}

@Composable
private fun ToolRow(tool: ToolUi, connectorEnabled: Boolean, onToggle: (Boolean) -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(tool.name, fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.bodyMedium)
            Text(tool.summary, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Text(
                stringResource(if (tool.readOnly) R.string.tool_read_only else R.string.tool_acts),
                style = MaterialTheme.typography.labelSmall,
                color = if (tool.readOnly) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.tertiary,
            )
            if (tool.missingPermissions.isNotEmpty()) {
                Text(
                    stringResource(R.string.tool_needs, tool.missingPermissions.joinToString()),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.error,
                )
            }
        }
        Spacer(Modifier.width(8.dp))
        Switch(checked = tool.enabled, onCheckedChange = onToggle, enabled = connectorEnabled)
    }
}

// ---------------------------------------------------------------------------------- activity

@Composable
private fun ActivityTab(entries: List<ActivityEntry>, onClear: () -> Unit) {
    if (entries.isEmpty()) {
        Box(
            Modifier
                .fillMaxSize()
                .padding(32.dp),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                stringResource(R.string.activity_empty),
                textAlign = TextAlign.Center,
                style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        return
    }
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        item {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(stringResource(R.string.activity_title), style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
                TextButton(onClick = onClear) { Text(stringResource(R.string.action_clear)) }
            }
        }
        items(entries, key = { it.id }) { entry -> ActivityRow(entry) }
    }
}

@Composable
private fun ActivityRow(entry: ActivityEntry) {
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    imageVector = if (entry.success) Icons.Filled.CheckCircle else Icons.Filled.Warning,
                    contentDescription = null,
                    tint = if (entry.success) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error,
                    modifier = Modifier.size(18.dp),
                )
                Spacer(Modifier.width(8.dp))
                Text(entry.tool, fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
                Text(
                    "${formatTime(entry.atMillis)} · ${entry.durationMillis} ms",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            if (entry.arguments != "{}") {
                Text(
                    entry.arguments,
                    fontFamily = FontFamily.Monospace,
                    style = MaterialTheme.typography.bodySmall,
                    maxLines = 3,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            entry.message?.let {
                Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
            }
        }
    }
}

// ---------------------------------------------------------------------------------- settings

@Composable
private fun SettingsTab(vm: MainViewModel, settings: Settings, device: DeviceUi, showMessage: (String) -> Unit) {
    val context = LocalContext.current
    val uriHandler = LocalUriHandler.current
    var portText by rememberSaveable(settings.port) { mutableStateOf(settings.port.toString()) }
    var allowLan by rememberSaveable(settings.allowLan) { mutableStateOf(settings.allowLan) }
    val appliedText = stringResource(R.string.settings_applied)
    val invalidPortText = stringResource(R.string.settings_port_invalid)

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item {
            ElevatedCard(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(stringResource(R.string.settings_network), style = MaterialTheme.typography.titleMedium)
                    OutlinedTextField(
                        value = portText,
                        onValueChange = { value -> portText = value.filter { it.isDigit() }.take(5) },
                        label = { Text(stringResource(R.string.settings_port)) },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        modifier = Modifier.fillMaxWidth(),
                    )
                    SwitchRow(
                        title = stringResource(R.string.settings_allow_lan),
                        description = stringResource(R.string.settings_allow_lan_desc),
                        checked = allowLan,
                        onChange = { allowLan = it },
                    )
                    val dirty = portText != settings.port.toString() || allowLan != settings.allowLan
                    Button(
                        enabled = dirty,
                        onClick = {
                            val ok = vm.applyNetwork(portText.toIntOrNull() ?: -1, allowLan)
                            showMessage(if (ok) appliedText else invalidPortText)
                        },
                    ) { Text(stringResource(R.string.action_apply)) }
                }
            }
        }
        item {
            ElevatedCard(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(stringResource(R.string.settings_running), style = MaterialTheme.typography.titleMedium)
                    SwitchRow(
                        title = stringResource(R.string.settings_auto_start),
                        description = stringResource(R.string.settings_auto_start_desc),
                        checked = settings.autoStart,
                        onChange = vm::setAutoStart,
                    )
                    SwitchRow(
                        title = stringResource(R.string.settings_keep_awake),
                        description = stringResource(R.string.settings_keep_awake_desc),
                        checked = settings.keepAwake,
                        onChange = vm::setKeepAwake,
                    )
                    HorizontalDivider()
                    if (device.ignoringBatteryOptimizations) {
                        Text(stringResource(R.string.settings_battery_ok), style = MaterialTheme.typography.bodyMedium)
                    } else {
                        Text(stringResource(R.string.settings_battery), style = MaterialTheme.typography.bodyMedium)
                        OutlinedButton(onClick = { requestIgnoreBatteryOptimizations(context) }) {
                            Text(stringResource(R.string.settings_battery_action))
                        }
                    }
                }
            }
        }
        item {
            OutlinedCard(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(stringResource(R.string.settings_restricted_title), style = MaterialTheme.typography.titleMedium)
                    Text(stringResource(R.string.settings_restricted_body), style = MaterialTheme.typography.bodyMedium)
                    TextButton(onClick = { openAppSettings(context) }) { Text(stringResource(R.string.action_app_settings)) }
                }
            }
        }
        item {
            OutlinedCard(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(stringResource(R.string.settings_about), style = MaterialTheme.typography.titleMedium)
                    Text(stringResource(R.string.settings_version, BuildConfig.VERSION_NAME), style = MaterialTheme.typography.bodyMedium)
                    TextButton(onClick = { uriHandler.openUri(PROJECT_URL) }) { Text(stringResource(R.string.settings_source)) }
                }
            }
        }
    }
}

@Composable
private fun SwitchRow(title: String, description: String?, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable { onChange(!checked) }
            .padding(vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyLarge)
            if (description != null) {
                Text(description, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        Spacer(Modifier.width(12.dp))
        Switch(checked = checked, onCheckedChange = onChange)
    }
}

// ----------------------------------------------------------------------------------- helpers

private fun formatTime(millis: Long): String = DateFormat.getTimeInstance(DateFormat.MEDIUM).format(Date(millis))

private fun openAppSettings(context: Context) {
    runCatching {
        context.startActivity(
            Intent(AndroidSettings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", context.packageName, null))
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
        )
    }
}

@SuppressLint("BatteryLife")
private fun requestIgnoreBatteryOptimizations(context: Context) {
    runCatching {
        context.startActivity(
            Intent(AndroidSettings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:${context.packageName}"))
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
        )
    }.onFailure {
        runCatching {
            context.startActivity(
                Intent(AndroidSettings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            )
        }
    }
}
