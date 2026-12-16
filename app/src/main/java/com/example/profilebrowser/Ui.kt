package com.example.profilebrowser

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.Checkbox
import androidx.compose.material3.FilterChip
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.compose.collectAsStateWithLifecycle

@Composable
fun AppUi(
    viewModel: AppViewModel,
    session: BrowserSession?,
    profilesSupported: Boolean,
    onOpen: (BrowserProfile) -> Unit,
    onClose: () -> Unit,
    onUnlock: () -> Unit,
    onToggleLock: (Boolean) -> Unit,
    onExportBackup: (CharArray, Boolean) -> Unit,
    onImportBackup: (CharArray) -> Unit,
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val snackbar = remember { SnackbarHostState() }
    var editing by remember { mutableStateOf<BrowserProfile?>(null) }

    LaunchedEffect(state.message) {
        state.message?.let {
            snackbar.showSnackbar(it)
            viewModel.show(null)
        }
    }

    MaterialTheme(if (isSystemInDarkTheme()) darkColorScheme() else lightColorScheme()) {
        Scaffold(snackbarHost = { SnackbarHost(snackbar) }) { insets ->
            Box(Modifier.fillMaxSize().padding(insets).consumeWindowInsets(insets).imePadding()) {
                val data = state.data
                val draft = editing
                when {
                    data == null -> Unit
                    !state.unlocked -> LockScreen(onUnlock)
                    !profilesSupported -> Text(
                        "This app needs a newer Android System WebView. Update it in the Play Store, then reopen the app.",
                        Modifier.padding(24.dp),
                    )
                    session != null -> key(session) { BrowserScreen(session, onClose, viewModel::save) }
                    draft != null -> key(draft.id) {
                        EditScreen(
                            initial = draft,
                            isNew = data.profiles.none { it.id == draft.id },
                            onSave = { viewModel.save(it); editing = null },
                            onReset = { viewModel.reset(draft.id); editing = null },
                            onDelete = { viewModel.delete(draft.id); editing = null },
                            onCancel = { editing = null },
                        )
                    }
                    else -> ProfileList(
                        data = data,
                        onOpen = onOpen,
                        onEdit = { editing = it },
                        onDuplicate = { viewModel.duplicate(it.id) },
                        onCreateIncognito = viewModel::createIncognito,
                        onToggleLock = onToggleLock,
                        onExportBackup = onExportBackup,
                        onImportBackup = onImportBackup,
                        checking = state.checkingUpdate,
                        onCheckUpdate = { viewModel.checkForUpdate(manual = true) },
                    )
                }
                // Waits until you're back on the list, so it never interrupts a test.
                val update = state.update
                if (update != null && data != null && state.unlocked && session == null && draft == null) {
                    AlertDialog(
                        onDismissRequest = viewModel::dismissUpdate,
                        title = { Text("Update ready") },
                        text = { Text("Version 1.0.${update.versionCode} has been downloaded.") },
                        confirmButton = {
                            TextButton(onClick = viewModel::installUpdate) { Text("Install") }
                        },
                        dismissButton = {
                            TextButton(onClick = viewModel::dismissUpdate) { Text("Later") }
                        },
                    )
                }
            }
        }
    }
}

@Composable
private fun PermissionSwitch(label: String, enabled: Boolean, onChange: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(label, Modifier.weight(1f))
        Switch(checked = enabled, onCheckedChange = onChange)
    }
}

@Composable
private fun ProfileBackupDialog(
    title: String,
    confirmLabel: String,
    includeHistoryOption: Boolean,
    onDismiss: () -> Unit,
    onConfirm: (String, Boolean) -> Unit,
) {
    var password by remember { mutableStateOf("") }
    var includeHistory by remember { mutableStateOf(false) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("Your backup is encrypted with this password. Keep it safe; it cannot be recovered.")
                OutlinedTextField(
                    value = password,
                    onValueChange = { password = it },
                    label = { Text("Backup password (8+ characters)") },
                    singleLine = true,
                    visualTransformation = PasswordVisualTransformation(),
                )
                if (includeHistoryOption) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(checked = includeHistory, onCheckedChange = { includeHistory = it })
                        Text("Include browsing history")
                    }
                }
                Text(
                    "Bookmarks and profile settings are included. Android WebView does not allow exporting cookies or website sign-in storage.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        },
        confirmButton = {
            TextButton(
                onClick = { onConfirm(password, includeHistory) },
                enabled = password.length >= 8,
            ) { Text(confirmLabel) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

@Composable
private fun LockScreen(onUnlock: () -> Unit) {
    LaunchedEffect(Unit) { onUnlock() }
    Column(
        Modifier.fillMaxSize(),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text("Profile Browser is locked", style = MaterialTheme.typography.titleLarge)
        Button(onClick = onUnlock, modifier = Modifier.padding(top = 16.dp)) { Text("Unlock") }
    }
}

@Composable
private fun ProfileList(
    data: AppData,
    onOpen: (BrowserProfile) -> Unit,
    onEdit: (BrowserProfile) -> Unit,
    onDuplicate: (BrowserProfile) -> Unit,
    onCreateIncognito: () -> Unit,
    onToggleLock: (Boolean) -> Unit,
    onExportBackup: (CharArray, Boolean) -> Unit,
    onImportBackup: (CharArray) -> Unit,
    checking: Boolean,
    onCheckUpdate: () -> Unit,
) {
    var showFingerprintComparison by remember { mutableStateOf(false) }
    var backupDialog by remember { mutableStateOf(false) }
    var restoreDialog by remember { mutableStateOf(false) }
    var selectedGroup by remember(data.profiles.map { it.profileGroup }.distinct()) { mutableStateOf("All") }
    var compareAId by remember(data.profiles.map { it.id }) {
        mutableStateOf(data.profiles.firstOrNull()?.id.orEmpty())
    }
    var compareBId by remember(data.profiles.map { it.id }) {
        mutableStateOf(data.profiles.getOrNull(1)?.id.orEmpty())
    }
    LazyColumn(
        Modifier.fillMaxSize().padding(horizontal = 16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item {
            Column(Modifier.fillMaxWidth().padding(top = 16.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Profiles", Modifier.weight(1f), style = MaterialTheme.typography.headlineMedium)
                    Button(onClick = { onEdit(BrowserProfile(name = "")) }) { Text("New profile") }
                }
                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    TextButton(onClick = onCreateIncognito) { Text("Incognito") }
                    TextButton(onClick = { backupDialog = true }) { Text("Backup") }
                    TextButton(onClick = { restoreDialog = true }) { Text("Restore") }
                    if (data.profiles.size >= 2) {
                        TextButton(onClick = { showFingerprintComparison = true }) { Text("Compare") }
                    }
                }
            }
        }
        if (data.profiles.isNotEmpty()) {
            item {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("Groups", style = MaterialTheme.typography.titleSmall)
                    Row(
                        Modifier.horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        (listOf("All") + data.profiles.map { it.profileGroup.ifBlank { "General" } }.distinct().sorted()).forEach { group ->
                            FilterChip(
                                selected = selectedGroup == group,
                                onClick = { selectedGroup = group },
                                label = { Text(group) },
                            )
                        }
                    }
                }
            }
        }
        if (data.profiles.isEmpty()) {
            item { Text("Each profile keeps its own cookies, logins and site data. Create one to start.") }
        }
        val visibleProfiles = data.profiles.filter {
            selectedGroup == "All" || it.profileGroup.ifBlank { "General" } == selectedGroup
        }
        items(visibleProfiles, key = { it.id }) { profile ->
            Card(Modifier.fillMaxWidth().clickable(onClickLabel = "Open") { onOpen(profile) }) {
                Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(
                            profile.name + if (profile.incognito) " · TEMPORARY" else "",
                            style = MaterialTheme.typography.titleMedium,
                        )
                        Text(
                            profile.profileGroup.ifBlank { "General" },
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.primary,
                        )
                        Text(
                            profile.device.title + " · " +
                                (profile.proxy?.let { "${it.type.label} ${it.host}:${it.port}" } ?: "No proxy"),
                            style = MaterialTheme.typography.bodyMedium,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    TextButton(onClick = { onDuplicate(profile) }) { Text("Duplicate") }
                    TextButton(onClick = { onEdit(profile) }) { Text("Edit") }
                }
            }
        }
        item {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Lock app", Modifier.weight(1f))
                Switch(checked = data.lockEnabled, onCheckedChange = onToggleLock)
            }
            Row(Modifier.padding(bottom = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                Text("Version ${BuildConfig.VERSION_NAME}", Modifier.weight(1f))
                TextButton(onClick = onCheckUpdate, enabled = !checking) {
                    Text(if (checking) "Checking…" else "Check for updates")
                }
            }
        }
    }
    if (showFingerprintComparison && data.profiles.size >= 2) {
        FingerprintComparisonDialog(
            profiles = data.profiles,
            profileAId = compareAId,
            profileBId = compareBId,
            onProfileAChange = { compareAId = it },
            onProfileBChange = { compareBId = it },
            onDismiss = { showFingerprintComparison = false },
        )
    }
    if (backupDialog) {
        ProfileBackupDialog(
            title = "Create encrypted backup",
            confirmLabel = "Save backup",
            includeHistoryOption = true,
            onDismiss = { backupDialog = false },
            onConfirm = { password, includeHistory ->
                backupDialog = false
                onExportBackup(password.toCharArray(), includeHistory)
            },
        )
    }
    if (restoreDialog) {
        ProfileBackupDialog(
            title = "Restore encrypted backup",
            confirmLabel = "Choose backup file",
            includeHistoryOption = false,
            onDismiss = { restoreDialog = false },
            onConfirm = { password, _ ->
                restoreDialog = false
                onImportBackup(password.toCharArray())
            },
        )
    }
}

@Composable
private fun FingerprintComparisonDialog(
    profiles: List<BrowserProfile>,
    profileAId: String,
    profileBId: String,
    onProfileAChange: (String) -> Unit,
    onProfileBChange: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    val profileA = profiles.firstOrNull { it.id == profileAId } ?: profiles.first()
    val profileB = profiles.firstOrNull { it.id == profileBId } ?: profiles.getOrElse(1) { profiles.first() }
    val valuesA = profileA.fingerprintSnapshot.associate { it.label to it.value }
    val valuesB = profileB.fingerprintSnapshot.associate { it.label to it.value }
    val labels = (profileA.fingerprintSnapshot.map { it.label } + profileB.fingerprintSnapshot.map { it.label })
        .distinct()
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Fingerprint comparison") },
        text = {
            Column(
                Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                ChoiceField(
                    "Profile A",
                    "${profileA.name} · ${profileA.device.label}",
                    profiles.map { "${it.name} · ${it.device.label}" to it.id },
                    onProfileAChange,
                )
                ChoiceField(
                    "Profile B",
                    "${profileB.name} · ${profileB.device.label}",
                    profiles.map { "${it.name} · ${it.device.label}" to it.id },
                    onProfileBChange,
                )
                if (profileA.id == profileB.id) {
                    Text("Choose two different profiles to compare.")
                } else if (labels.isEmpty()) {
                    Text("Run a fingerprint check in both profiles first. Each result is saved to that profile.")
                } else {
                    Text(
                        "A matching value means both profiles exposed the same reading to their tested pages. It does not mean their full browser fingerprints are identical.",
                        style = MaterialTheme.typography.bodySmall,
                    )
                    Text(
                        "Profile A checked: " + if (profileA.fingerprintSnapshotAt > 0) {
                            java.text.DateFormat.getDateTimeInstance().format(java.util.Date(profileA.fingerprintSnapshotAt))
                        } else "Not checked",
                        style = MaterialTheme.typography.bodySmall,
                    )
                    Text(
                        "Profile B checked: " + if (profileB.fingerprintSnapshotAt > 0) {
                            java.text.DateFormat.getDateTimeInstance().format(java.util.Date(profileB.fingerprintSnapshotAt))
                        } else "Not checked",
                        style = MaterialTheme.typography.bodySmall,
                    )
                    labels.forEach { label ->
                        val valueA = valuesA[label] ?: "Not checked"
                        val valueB = valuesB[label] ?: "Not checked"
                        val same = valueA == valueB && valueA != "Not checked"
                        Card(Modifier.fillMaxWidth()) {
                            Column(Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Text(label, Modifier.weight(1f), style = MaterialTheme.typography.titleSmall)
                                    Text(
                                        when {
                                            valueA == "Not checked" || valueB == "Not checked" -> "Incomplete"
                                            same -> "Match"
                                            else -> "Different"
                                        },
                                        color = when {
                                            valueA == "Not checked" || valueB == "Not checked" -> MaterialTheme.colorScheme.onSurfaceVariant
                                            same -> MaterialTheme.colorScheme.error
                                            else -> MaterialTheme.colorScheme.primary
                                        },
                                        style = MaterialTheme.typography.labelMedium,
                                    )
                                }
                                Text("A: $valueA", style = MaterialTheme.typography.bodySmall)
                                Text("B: $valueB", style = MaterialTheme.typography.bodySmall)
                            }
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Close") } },
    )
}

@Composable
private fun EditScreen(
    initial: BrowserProfile,
    isNew: Boolean,
    onSave: (BrowserProfile) -> Unit,
    onReset: () -> Unit,
    onDelete: () -> Unit,
    onCancel: () -> Unit,
) {
    var name by remember { mutableStateOf(initial.name) }
    var profileGroup by remember { mutableStateOf(initial.profileGroup.ifBlank { "General" }) }
    var assignedDomains by remember { mutableStateOf(initial.assignedDomains.joinToString(", ")) }
    var customBlockedDomains by remember { mutableStateOf(initial.customBlockedDomains.joinToString(", ")) }
    var customAllowedDomains by remember { mutableStateOf(initial.customAllowedDomains.joinToString(", ")) }
    var startUrl by remember { mutableStateOf(initial.startUrl) }
    var device by remember { mutableStateOf(initial.device) }
    var choosingDevice by remember { mutableStateOf(false) }
    var quickSetupMenu by remember { mutableStateOf(false) }
    var selectedQuickSetup by remember { mutableStateOf("Choose a ready-made setup") }
    var customUserAgent by remember { mutableStateOf(initial.fingerprint.customUserAgent) }
    var languageTag by remember { mutableStateOf(initial.fingerprint.languageTag) }
    var timeZoneId by remember { mutableStateOf(initial.fingerprint.timeZoneId) }
    var hardwareConcurrency by remember { mutableStateOf(initial.fingerprint.hardwareConcurrency.takeIf { it > 0 }?.toString().orEmpty()) }
    var deviceMemoryGb by remember { mutableStateOf(initial.fingerprint.deviceMemoryGb.takeIf { it > 0 }?.toString().orEmpty()) }
    var useProxy by remember { mutableStateOf(initial.proxy != null) }
    var type by remember { mutableStateOf(initial.proxy?.type ?: ProxyType.HTTP) }
    var host by remember { mutableStateOf(initial.proxy?.host.orEmpty()) }
    var port by remember { mutableStateOf(initial.proxy?.port?.toString().orEmpty()) }
    var username by remember { mutableStateOf(initial.proxy?.username.orEmpty()) }
    var password by remember { mutableStateOf(initial.proxy?.password.orEmpty()) }
    var permissions by remember { mutableStateOf(initial.permissions) }
    var error by remember { mutableStateOf<String?>(null) }
    var confirm by remember { mutableStateOf<Confirm?>(null) }

    BackHandler(onBack = onCancel)

    fun submit() {
        val proxy = if (useProxy) {
            ProxySettings(type, host.trim(), port.toIntOrNull() ?: 0, username.trim(), password)
        } else {
            null
        }
        val fingerprint = FingerprintConfig(
            customUserAgent = customUserAgent.trim(),
            languageTag = languageTag.trim(),
            timeZoneId = timeZoneId.trim(),
            hardwareConcurrency = hardwareConcurrency.toIntOrNull() ?: 0,
            deviceMemoryGb = deviceMemoryGb.toIntOrNull() ?: 0,
        )
        val parsedDomains = DomainRouting.parseAssignments(assignedDomains)
        val parsedBlocked = DomainRouting.parseAssignments(customBlockedDomains)
        val parsedAllowed = DomainRouting.parseAssignments(customAllowedDomains)
        error = when {
            name.isBlank() -> "Enter a name"
            parsedDomains == null -> "Enter valid assigned domains separated by commas"
            parsedBlocked == null || parsedAllowed == null -> "Enter valid tracker domains separated by commas"
            else -> proxy?.validationError() ?: fingerprint.validationError()
        }
        if (error == null) {
            onSave(initial.copy(
                name = name.trim(), profileGroup = profileGroup.trim().ifBlank { "General" },
                startUrl = startUrl.trim(), proxy = proxy,
                device = device, fingerprint = fingerprint, permissions = permissions,
                assignedDomains = parsedDomains.orEmpty(),
                customBlockedDomains = parsedBlocked.orEmpty(),
                customAllowedDomains = parsedAllowed.orEmpty(),
            ))
        }
    }

    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text(
            if (isNew) "New profile" else "Edit profile",
            style = MaterialTheme.typography.headlineMedium,
        )
        Field("Name", name, { name = it })
        Field("Group (e.g. Work, Personal, Shopping)", profileGroup, { profileGroup = it })
        Text("Profiles in the same group still have completely separate cookies, logins, proxy settings and browsing data.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Field("Start page (optional)", startUrl, { startUrl = it }, KeyboardType.Uri)
        Field("Automatically open these domains in this profile (comma separated)", assignedDomains, { assignedDomains = it })
        Text("Example: work.example.com, docs.example.com. Subdomains are included. When a matching website is opened, the browser switches to this profile so its cookies and storage remain separate.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text("Custom tracker rules", style = MaterialTheme.typography.titleMedium)
        Field("Block these domains (comma separated)", customBlockedDomains, { customBlockedDomains = it })
        Field("Always allow these domains (comma separated)", customAllowedDomains, { customAllowedDomains = it })
        Text("Allow rules override both your custom block list and the built-in tracker list. Rules apply only when tracker protection is enabled.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("Test as ${device.label}")
                Text(device.detail, style = MaterialTheme.typography.bodySmall)
            }
            TextButton(onClick = { choosingDevice = true }) { Text("Change device") }
        }
        Text("Easy fingerprint setup", style = MaterialTheme.typography.titleMedium)
        Text(
            "Choose a ready-made setup below. It fills in the device and common settings for you. You can leave everything on Automatic if you are unsure.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Box(Modifier.fillMaxWidth()) {
            Button(onClick = { quickSetupMenu = true }, modifier = Modifier.fillMaxWidth()) {
                Text(selectedQuickSetup)
            }
            DropdownMenu(expanded = quickSetupMenu, onDismissRequest = { quickSetupMenu = false }) {
                quickSetups.forEach { preset ->
                    DropdownMenuItem(
                        text = { Text(preset.label) },
                        onClick = {
                            device = preset.device
                            languageTag = preset.language
                            timeZoneId = preset.timeZone
                            hardwareConcurrency = preset.cores
                            deviceMemoryGb = preset.memory
                            customUserAgent = ""
                            selectedQuickSetup = preset.label
                            quickSetupMenu = false
                        },
                    )
                }
            }
        }
        Text(
            "These are best-effort WebView settings, not complete iPhone, Windows or Mac browser emulation.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Text("Fine-tune settings (optional)", style = MaterialTheme.typography.titleMedium)
        ChoiceField("Language", languageTag.ifBlank { "Automatic (use phone)" }, listOf(
            "Automatic (use phone)" to "", "English (Australia)" to "en-AU",
            "English (United States)" to "en-US", "English (United Kingdom)" to "en-GB",
            "English (Canada)" to "en-CA", "Arabic" to "ar", "French" to "fr-FR",
            "German" to "de-DE", "Spanish" to "es-ES",
        )) { languageTag = it }
        ChoiceField("Time zone", timeZoneId.ifBlank { "Automatic (use phone)" }, listOf(
            "Automatic (use phone)" to "", "Melbourne / Sydney" to "Australia/Melbourne",
            "Brisbane" to "Australia/Brisbane", "Perth" to "Australia/Perth",
            "Auckland" to "Pacific/Auckland", "London" to "Europe/London",
            "New York" to "America/New_York", "Los Angeles" to "America/Los_Angeles",
            "Dubai" to "Asia/Dubai", "Singapore" to "Asia/Singapore", "Tokyo" to "Asia/Tokyo",
        )) { timeZoneId = it }
        ChoiceField("Hardware threads", hardwareConcurrency.ifBlank { "Automatic (use phone)" }, listOf(
            "Automatic (use phone)" to "", "2 threads" to "2", "4 threads" to "4",
            "6 threads" to "6", "8 threads" to "8", "12 threads" to "12", "16 threads" to "16",
        )) { hardwareConcurrency = it }
        ChoiceField("Device memory", deviceMemoryGb.ifBlank { "Automatic (use phone)" }, listOf(
            "Automatic (use phone)" to "", "2 GB" to "2", "4 GB" to "4",
            "6 GB" to "6", "8 GB" to "8", "12 GB" to "12", "16 GB" to "16",
        )) { deviceMemoryGb = it }
        Field("Custom User-Agent (advanced; leave blank normally)", customUserAgent, { customUserAgent = it })
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Use a proxy", Modifier.weight(1f))
            Switch(checked = useProxy, onCheckedChange = { useProxy = it })
        }
        if (useProxy) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                ProxyType.entries.forEach { option ->
                    FilterChip(
                        selected = type == option,
                        onClick = { type = option },
                        label = { Text(option.label) },
                    )
                }
            }
            Field("Host", host, { host = it }, KeyboardType.Uri)
            Field("Port", port, { port = it }, KeyboardType.Number)
            if (type != ProxyType.SOCKS5 || username.isNotEmpty() || password.isNotEmpty()) {
                Field("Username (optional)", username, { username = it })
                Field("Password (optional)", password, { password = it }, KeyboardType.Password)
            }
        }
        Text("Website permissions · this profile", style = MaterialTheme.typography.titleMedium)
        Text(
            "These defaults are separate for each profile. Camera, microphone and location are only granted when both the profile and Android allow them. WebView does not expose full per-site controls for notifications or clipboard.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        PermissionSwitch("Camera", permissions.camera) { permissions = permissions.copy(camera = it) }
        PermissionSwitch("Microphone", permissions.microphone) { permissions = permissions.copy(microphone = it) }
        PermissionSwitch("Location", permissions.location) { permissions = permissions.copy(location = it) }
        PermissionSwitch("Notifications (WebView support limited)", permissions.notifications) { permissions = permissions.copy(notifications = it) }
        PermissionSwitch("Clipboard (WebView support limited)", permissions.clipboard) { permissions = permissions.copy(clipboard = it) }
        PermissionSwitch("Downloads", permissions.downloads) { permissions = permissions.copy(downloads = it) }
        error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(onClick = ::submit) { Text("Save") }
            TextButton(onClick = onCancel) { Text("Cancel") }
        }
        if (!isNew) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                TextButton(onClick = { confirm = Confirm.RESET }) { Text("Reset site data") }
                TextButton(onClick = { confirm = Confirm.DELETE }) {
                    Text("Delete profile", color = MaterialTheme.colorScheme.error)
                }
            }
        }
    }

    if (choosingDevice) {
        DevicePicker(
            selected = device,
            onSelect = { device = it; choosingDevice = false },
            onDismiss = { choosingDevice = false },
        )
    }

    confirm?.let { action ->
        AlertDialog(
            onDismissRequest = { confirm = null },
            title = { Text(action.title) },
            text = { Text(action.body) },
            confirmButton = {
                TextButton(onClick = {
                    confirm = null
                    if (action == Confirm.RESET) onReset() else onDelete()
                }) { Text(action.button) }
            },
            dismissButton = { TextButton(onClick = { confirm = null }) { Text("Cancel") } },
        )
    }
}



private data class QuickSetup(
    val label: String,
    val device: DevicePreset,
    val language: String,
    val timeZone: String,
    val cores: String,
    val memory: String,
)

private val quickSetups = listOf(
    QuickSetup("Recommended · Use this phone", DevicePreset.THIS_PHONE, "", "", "", ""),
    QuickSetup("Android · Pixel 8 / Chrome", DevicePreset.PIXEL_8, "en-AU", "Australia/Melbourne", "8", "8"),
    QuickSetup("Android · Galaxy S24 / Chrome", DevicePreset.GALAXY_S24, "en-AU", "Australia/Melbourne", "8", "8"),
    QuickSetup("Android · Budget phone / Chrome", DevicePreset.ANDROID_BUDGET, "en-AU", "Australia/Melbourne", "4", "4"),
    QuickSetup("Apple · iPhone 16 / Safari-style", DevicePreset.IPHONE, "en-AU", "Australia/Melbourne", "6", "6"),
    QuickSetup("Apple · iPhone 16 Pro Max", DevicePreset.IPHONE_PRO_MAX, "en-AU", "Australia/Melbourne", "6", "6"),
    QuickSetup("Apple · iPad", DevicePreset.IPAD, "en-AU", "Australia/Melbourne", "8", "8"),
    QuickSetup("Apple · iPad Pro", DevicePreset.IPAD_PRO, "en-AU", "Australia/Melbourne", "8", "8"),
    QuickSetup("Computer · Windows / Chrome", DevicePreset.WINDOWS_CHROME, "en-US", "America/New_York", "8", "8"),
    QuickSetup("Computer · Windows / Edge-style", DevicePreset.WINDOWS_EDGE, "en-US", "America/New_York", "8", "8"),
    QuickSetup("Computer · Mac / Safari-style", DevicePreset.MAC_SAFARI, "en-US", "America/Los_Angeles", "8", "8"),
    QuickSetup("Computer · Linux / Chrome", DevicePreset.LINUX_CHROME, "en-US", "America/Los_Angeles", "8", "8"),
    QuickSetup("Computer · Chromebook", DevicePreset.CHROMEBOOK, "en-US", "America/Los_Angeles", "4", "4"),
)

@Composable
private fun ChoiceField(
    label: String,
    selectedLabel: String,
    options: List<Pair<String, String>>,
    onSelected: (String) -> Unit,
) {
    var expanded by remember { mutableStateOf(false) }
    Column {
        Text(label, style = MaterialTheme.typography.labelLarge)
        Box(Modifier.fillMaxWidth()) {
            TextButton(onClick = { expanded = true }, modifier = Modifier.fillMaxWidth()) {
                Text(selectedLabel, modifier = Modifier.fillMaxWidth())
            }
            DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
                options.forEach { (title, value) ->
                    DropdownMenuItem(
                        text = { Text(title) },
                        onClick = { onSelected(value); expanded = false },
                    )
                }
            }
        }
    }
}

@Composable
private fun DevicePicker(
    selected: DevicePreset,
    onSelect: (DevicePreset) -> Unit,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Test as device") },
        text = {
            LazyColumn(Modifier.selectableGroup()) {
                DevicePreset.Group.entries.forEach { group ->
                    item {
                        Text(
                            group.label,
                            Modifier.padding(top = 12.dp, bottom = 4.dp),
                            style = MaterialTheme.typography.titleSmall,
                        )
                    }
                    items(DevicePreset.entries.filter { it.group == group }) { option ->
                        Row(
                            Modifier.fillMaxWidth()
                                .selectable(selected == option, role = Role.RadioButton) { onSelect(option) }
                                .padding(vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            RadioButton(selected = selected == option, onClick = null)
                            Column(Modifier.padding(start = 12.dp)) {
                                Text(option.label)
                                Text(option.detail, style = MaterialTheme.typography.bodySmall)
                            }
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

private enum class Confirm(val title: String, val body: String, val button: String) {
    RESET(
        "Reset site data?",
        "The profile starts fresh, signed out everywhere. Its name and proxy stay. Unsaved edits are lost.",
        "Reset",
    ),
    DELETE("Delete this profile?", "Its settings, logins and site data will be removed.", "Delete"),
}

@Composable
private fun Field(
    label: String,
    value: String,
    onChange: (String) -> Unit,
    keyboard: KeyboardType = KeyboardType.Text,
) {
    val hidden = keyboard == KeyboardType.Password
    OutlinedTextField(
        value = value,
        onValueChange = onChange,
        label = { Text(label) },
        singleLine = true,
        modifier = Modifier.fillMaxWidth(),
        keyboardOptions = KeyboardOptions(keyboardType = keyboard),
        visualTransformation = if (hidden) {
            PasswordVisualTransformation()
        } else {
            VisualTransformation.None
        },
    )
}

@Composable
private fun BrowserScreen(
    session: BrowserSession,
    onClose: () -> Unit,
    onSaveProfile: (BrowserProfile) -> Unit,
) {
    val focus = LocalFocusManager.current
    var address by remember { mutableStateOf("") }
    var showPrivacy by remember { mutableStateOf(false) }
    var showBookmarks by remember { mutableStateOf(false) }
    var showHistory by remember { mutableStateOf(false) }
    var showDownloads by remember { mutableStateOf(false) }
    var showSuggestions by remember { mutableStateOf(false) }
    var showTabs by remember { mutableStateOf(false) }
    var saveSessionDialog by remember { mutableStateOf(false) }
    var sessionName by remember { mutableStateOf("My session") }
    var confirmClearData by remember { mutableStateOf(false) }
    var savedProfile by remember(session) { mutableStateOf(session.profile) }
    var bookmarks by remember(session) { mutableStateOf(session.profile.bookmarks) }
    var history by remember(session) { mutableStateOf(session.profile.history) }
    var recordedBlockedCount by remember(session) { mutableStateOf(0) }
    LaunchedEffect(session.blockedRequestCount, session.blockedHosts) {
        val newBlocks = (session.blockedRequestCount - recordedBlockedCount).coerceAtLeast(0)
        val newHosts = session.blockedHosts.filterNot { it in savedProfile.blockedTrackerHosts }
        if (newBlocks > 0 || newHosts.isNotEmpty()) {
            val updated = savedProfile.recordTrackerBlocks(newBlocks, newHosts)
            savedProfile = updated
            onSaveProfile(updated)
        }
        recordedBlockedCount = session.blockedRequestCount
    }
    LaunchedEffect(session.fingerprintDiagnostics) {
        if (session.fingerprintDiagnostics.isNotEmpty()) {
            val snapshot = session.fingerprintDiagnostics.map { FingerprintValue(it.label, it.value) }
            val updated = savedProfile.copy(
                fingerprintSnapshot = snapshot,
                fingerprintSnapshotAt = System.currentTimeMillis(),
            )
            savedProfile = updated
            onSaveProfile(updated)
        }
    }
    LaunchedEffect(session.activeTabId, session.url) {
        val currentUrl = session.url
        if (currentUrl.startsWith("https://") || currentUrl.startsWith("http://")) {
            val updated = (listOf(HistoryEntry(currentUrl, System.currentTimeMillis())) +
                history.filterNot { it.url == currentUrl }).take(100)
            history = updated
            savedProfile = savedProfile.copy(history = updated)
            onSaveProfile(savedProfile)
        }
    }
    LaunchedEffect(session.activeTabId, session.url) {
        address = session.url.takeUnless { it == "about:blank" }.orEmpty()
    }
    BackHandler {
        when {
            showPrivacy -> showPrivacy = false
            showBookmarks -> showBookmarks = false
            showHistory -> showHistory = false
            showDownloads -> showDownloads = false
            showTabs -> showTabs = false
            session.canGoBack -> session.webView.goBack()
            session.tabs.size > 1 -> session.closeActiveTab(onClose)
            else -> onClose()
        }
    }

    Column(Modifier.fillMaxSize()) {
        Row(Modifier.padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(
                session.profile.name,
                Modifier.weight(1f).padding(start = 8.dp),
                style = MaterialTheme.typography.titleMedium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            TextButton(onClick = { showPrivacy = !showPrivacy }) {
                Text(if (showPrivacy) "Back to page" else "Privacy")
            }
            if (!showPrivacy) {
                TextButton(
                    onClick = {
                        val currentUrl = session.url
                        if (currentUrl.isNotBlank() && currentUrl != "about:blank") {
                            val title = session.webView.title?.takeIf { it.isNotBlank() } ?: currentUrl
                            val item = Bookmark(title, currentUrl)
                            bookmarks = (listOf(item) + bookmarks.filterNot { it.url == currentUrl }).take(100)
                            savedProfile = savedProfile.copy(bookmarks = bookmarks)
                            onSaveProfile(savedProfile)
                        }
                    },
                    enabled = session.url.isNotBlank() && session.url != "about:blank",
                ) { Text("☆ Save") }
                Box {
                    TextButton(onClick = { showBookmarks = true }) { Text("Saved ${bookmarks.size}") }
                    DropdownMenu(expanded = showBookmarks, onDismissRequest = { showBookmarks = false }) {
                        if (bookmarks.isEmpty()) {
                            DropdownMenuItem(text = { Text("No saved pages yet") }, onClick = { showBookmarks = false }, enabled = false)
                        } else {
                            bookmarks.forEach { bookmark ->
                                DropdownMenuItem(
                                    text = {
                                        Column {
                                            Text(bookmark.title, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                            Text(bookmark.url, style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                        }
                                    },
                                    onClick = { showBookmarks = false; session.load(bookmark.url) },
                                )
                            }
                        }
                    }
                }
                Box {
                    TextButton(onClick = { showHistory = true }) { Text("History ${history.size}") }
                    DropdownMenu(expanded = showHistory, onDismissRequest = { showHistory = false }) {
                        if (history.isEmpty()) {
                            DropdownMenuItem(text = { Text("No history yet") }, onClick = { showHistory = false }, enabled = false)
                        } else {
                            history.forEach { entry ->
                                DropdownMenuItem(
                                    text = { Text(entry.url, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                                    onClick = { showHistory = false; session.load(entry.url) },
                                )
                            }
                            DropdownMenuItem(
                                text = { Text("Clear history") },
                                onClick = {
                                    history = emptyList()
                                    savedProfile = savedProfile.copy(history = emptyList())
                                    onSaveProfile(savedProfile)
                                    showHistory = false
                                },
                            )
                        }
                    }
                }
                TextButton(onClick = { showDownloads = true }) {
                    Text("Downloads ${session.downloads.size}")
                }
                Box {
                    TextButton(onClick = { showTabs = true }) { Text("Tabs ${session.tabs.size}") }
                    DropdownMenu(expanded = showTabs, onDismissRequest = { showTabs = false }) {
                        session.tabs.forEachIndexed { index, tab ->
                            DropdownMenuItem(
                                text = {
                                    Text(
                                        "Tab ${index + 1}: ${tab.url.ifBlank { "New tab" }}",
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                },
                                onClick = { showTabs = false; session.selectTab(tab.id) },
                            )
                        }
                        DropdownMenuItem(
                            text = { Text("New tab") },
                            onClick = { showTabs = false; session.newTab() },
                        )
                        DropdownMenuItem(
                            text = { Text("Close current tab") },
                            onClick = { showTabs = false; session.closeActiveTab(onClose) },
                        )
                        DropdownMenuItem(
                            text = { Text("Save current tabs…") },
                            onClick = {
                                showTabs = false
                                sessionName = "Session ${savedProfile.savedSessions.size + 1}"
                                saveSessionDialog = true
                            },
                        )
                        if (savedProfile.savedSessions.isEmpty()) {
                            DropdownMenuItem(
                                text = { Text("No saved sessions yet") },
                                onClick = { showTabs = false },
                                enabled = false,
                            )
                        } else {
                            savedProfile.savedSessions.sortedByDescending { it.savedAt }.forEach { saved ->
                                DropdownMenuItem(
                                    text = {
                                        Column {
                                            Text(saved.name, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                            Text("${saved.tabs.size} tabs", style = MaterialTheme.typography.bodySmall)
                                        }
                                    },
                                    onClick = {
                                        showTabs = false
                                        session.restoreTabs(saved)
                                    },
                                )
                                DropdownMenuItem(
                                    text = { Text("Delete ${saved.name}") },
                                    onClick = {
                                        savedProfile = savedProfile.copy(
                                            savedSessions = savedProfile.savedSessions.filterNot { it.id == saved.id },
                                        )
                                        onSaveProfile(savedProfile)
                                        showTabs = false
                                    },
                                )
                            }
                        }
                    }
                }
                TextButton(
                    onClick = { session.webView.goBack() },
                    enabled = session.canGoBack,
                ) { Text("Back") }
                TextButton(
                    onClick = { session.webView.goForward() },
                    enabled = session.canGoForward,
                ) { Text("Forward") }
                TextButton(onClick = { session.webView.reload() }) { Text("Refresh") }
            }
            TextButton(onClick = onClose) { Text("Close") }
        }

        if (showDownloads) {
            DownloadsPanel(
                downloads = session.downloads,
                onBack = { showDownloads = false },
                onPause = session::pauseDownload,
                onResume = session::resumeDownload,
                onCancel = session::cancelDownload,
            )
        } else if (showPrivacy) {
            PrivacyDashboard(
                session = session,
                profile = savedProfile,
                onPrivacyChange = { blockTrackers, blockCookies ->
                    session.updatePrivacySettings(blockTrackers, blockCookies)
                    savedProfile = savedProfile.copy(
                        blockTrackers = blockTrackers,
                        blockThirdPartyCookies = blockCookies,
                    )
                    onSaveProfile(savedProfile)
                },
                onSitePermissionsChange = { rules ->
                    session.updateSitePermissionRules(rules)
                    savedProfile = savedProfile.copy(sitePermissions = rules)
                    onSaveProfile(savedProfile)
                },
                onClearData = { confirmClearData = true },
            )
        } else {
            val suggestions = (history.map { it.url } + bookmarks.map { it.url })
                .distinct()
                .filter { address.isBlank() || it.contains(address, ignoreCase = true) }
                .take(6)
            Box(Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 4.dp)) {
                OutlinedTextField(
                    value = address,
                    onValueChange = { address = it; showSuggestions = true },
                    placeholder = { Text("Search or enter address") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri, imeAction = ImeAction.Go),
                    keyboardActions = KeyboardActions(onGo = {
                        focus.clearFocus()
                        showSuggestions = false
                        session.load(address)
                    }),
                )
                DropdownMenu(
                    expanded = showSuggestions && suggestions.isNotEmpty(),
                    onDismissRequest = { showSuggestions = false },
                ) {
                    suggestions.forEach { suggestion ->
                        DropdownMenuItem(
                            text = { Text(suggestion, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                            onClick = {
                                address = suggestion
                                showSuggestions = false
                                focus.clearFocus()
                                session.load(suggestion)
                            },
                        )
                    }
                }
            }
            if (session.progress < 100) {
                LinearProgressIndicator(
                    progress = { session.progress / 100f },
                    modifier = Modifier.fillMaxWidth(),
                )
            }
            key(session.activeTabId) {
                AndroidView(
                    factory = {
                        session.detach()
                        session.webView
                    },
                    modifier = Modifier.fillMaxWidth().weight(1f),
                )
            }
        }
    }

    session.authRequest?.let { request -> key(request) { AuthDialog(session, request) } }
    if (saveSessionDialog) {
        AlertDialog(
            onDismissRequest = { saveSessionDialog = false },
            title = { Text("Save browsing session") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Save the URLs and order of your open tabs. Website login sessions remain in this profile's existing WebView storage.")
                    OutlinedTextField(
                        value = sessionName,
                        onValueChange = { sessionName = it },
                        label = { Text("Session name") },
                        singleLine = true,
                    )
                    Text("${session.tabs.size} open tabs", style = MaterialTheme.typography.bodySmall)
                }
            },
            confirmButton = {
                TextButton(
                    enabled = sessionName.isNotBlank(),
                    onClick = {
                        val safeTabPairs = session.tabs.withIndex()
                            .filter { (_, tab) ->
                                tab.url.isBlank() || tab.url.startsWith("https://", true) || tab.url.startsWith("http://", true)
                            }
                            .take(30)
                        val savedTabs = safeTabPairs.map { (_, tab) ->
                            SavedBrowserTab(
                                title = tab.webView.title?.takeIf { it.isNotBlank() } ?: tab.url.ifBlank { "New tab" },
                                url = tab.url,
                            )
                        }
                        val saved = SavedBrowserSession(
                            name = sessionName.trim(),
                            tabs = savedTabs,
                            activeTabIndex = safeTabPairs.indexOfFirst { it.value.id == session.activeTabId }.coerceAtLeast(0),
                        )
                        savedProfile = savedProfile.copy(
                            savedSessions = (listOf(saved) + savedProfile.savedSessions).take(30),
                        )
                        onSaveProfile(savedProfile)
                        saveSessionDialog = false
                    },
                ) { Text("Save") }
            },
            dismissButton = {
                TextButton(onClick = { saveSessionDialog = false }) { Text("Cancel") }
            },
        )
    }
    if (confirmClearData) {
        AlertDialog(
            onDismissRequest = { confirmClearData = false },
            title = { Text("Clear profile browsing data?") },
            text = {
                Text(
                    "This removes cookies, website storage, cached data and browsing history for ${session.profile.name}. Open tabs will be cleared. Saved bookmarks and proxy settings will remain."
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    confirmClearData = false
                    session.clearBrowsingData {
                        history = emptyList()
                        savedProfile = savedProfile.copy(history = emptyList())
                        onSaveProfile(savedProfile)
                    }
                }) { Text("Clear data") }
            },
            dismissButton = {
                TextButton(onClick = { confirmClearData = false }) { Text("Cancel") }
            },
        )
    }
}

@Composable
private fun DownloadsPanel(
    downloads: List<ProfileDownload>,
    onBack: () -> Unit,
    onPause: (String) -> Unit,
    onResume: (String) -> Unit,
    onCancel: (String) -> Unit,
) {
    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Downloads", Modifier.weight(1f), style = MaterialTheme.typography.headlineMedium)
            TextButton(onClick = onBack) { Text("Back to page") }
        }
        Text(
            "Downloads use this profile's proxy when configured. Files are saved in Profile Browser's app-specific Downloads folder.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        if (downloads.isEmpty()) {
            Text("No downloads yet.")
        } else {
            downloads.forEach { item ->
                Card(Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(item.fileName, style = MaterialTheme.typography.titleMedium)
                        Text(item.status, style = MaterialTheme.typography.labelMedium)
                        if (item.totalBytes > 0) {
                            LinearProgressIndicator(
                                progress = { item.progress / 100f },
                                modifier = Modifier.fillMaxWidth(),
                            )
                            Text(
                                "${android.text.format.Formatter.formatShortFileSize(androidx.compose.ui.platform.LocalContext.current, item.downloadedBytes)} / ${android.text.format.Formatter.formatShortFileSize(androidx.compose.ui.platform.LocalContext.current, item.totalBytes)}",
                                style = MaterialTheme.typography.bodySmall,
                            )
                        } else if (item.status == "Downloading") {
                            LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                            Text(
                                android.text.format.Formatter.formatShortFileSize(androidx.compose.ui.platform.LocalContext.current, item.downloadedBytes),
                                style = MaterialTheme.typography.bodySmall,
                            )
                        }
                        item.error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                        Text(item.url, style = MaterialTheme.typography.bodySmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            if (item.status == "Downloading") {
                                TextButton(onClick = { onPause(item.id) }) { Text("Pause") }
                            }
                            if (item.status in setOf("Paused", "Interrupted", "Failed")) {
                                TextButton(onClick = { onResume(item.id) }) { Text("Resume") }
                            }
                            if (item.status !in setOf("Completed", "Cancelled")) {
                                TextButton(onClick = { onCancel(item.id) }) { Text("Cancel") }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun PrivacyDashboard(
    session: BrowserSession,
    profile: BrowserProfile,
    onPrivacyChange: (Boolean, Boolean) -> Unit,
    onSitePermissionsChange: (List<SitePermissionRule>) -> Unit,
    onClearData: () -> Unit,
) {
    var cookieNames by remember(session, session.url) { mutableStateOf(session.currentSiteCookies()) }
    var cookieStatus by remember(session) { mutableStateOf("") }
    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Text("Privacy dashboard", style = MaterialTheme.typography.headlineMedium)
        Text(
            "Protection activity for ${session.profile.name}",
            style = MaterialTheme.typography.bodyMedium,
        )
        Card(Modifier.fillMaxWidth()) {
            Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text("Blocked tracker requests", style = MaterialTheme.typography.titleMedium)
                Text(
                    session.blockedRequestCount.toString(),
                    style = MaterialTheme.typography.headlineLarge,
                )
                Text(
                    "Requests blocked during this browsing session",
                    style = MaterialTheme.typography.bodySmall,
                )
            }
        }
        Card(Modifier.fillMaxWidth()) {
            Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text("Lifetime protection report", style = MaterialTheme.typography.titleMedium)
                Text(
                    profile.blockedTrackerRequests.toString(),
                    style = MaterialTheme.typography.headlineLarge,
                )
                Text(
                    "Known tracker requests blocked across all sessions for this profile",
                    style = MaterialTheme.typography.bodySmall,
                )
                Text(
                    "${profile.blockedTrackerHosts.size} unique tracker domains recorded",
                    style = MaterialTheme.typography.bodySmall,
                )
            }
        }
        Card(Modifier.fillMaxWidth()) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text("Profile protections", style = MaterialTheme.typography.titleMedium)
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("Block known trackers")
                        Text(
                            "Blocks requests to the browser's built-in advertising and analytics host list.",
                            style = MaterialTheme.typography.bodySmall,
                        )
                    }
                    Switch(
                        checked = session.blockTrackers,
                        onCheckedChange = {
                            onPrivacyChange(it, session.blockThirdPartyCookies)
                        },
                    )
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("Block third-party cookies")
                        Text(
                            "Prevents this WebView profile from accepting third-party cookies.",
                            style = MaterialTheme.typography.bodySmall,
                        )
                    }
                    Switch(
                        checked = session.blockThirdPartyCookies,
                        onCheckedChange = {
                            onPrivacyChange(session.blockTrackers, it)
                        },
                    )
                }
            }
        }
        Card(Modifier.fillMaxWidth()) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(
                    Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text("Website cookies", style = MaterialTheme.typography.titleMedium)
                    TextButton(onClick = {
                        cookieNames = session.currentSiteCookies()
                        cookieStatus = "Cookie list refreshed"
                    }) { Text("Refresh") }
                }
                Text(
                    session.currentOrigin ?: "Open an HTTP or HTTPS website to inspect its cookies.",
                    style = MaterialTheme.typography.bodySmall,
                )
                if (cookieNames.isEmpty()) {
                    Text("No readable cookies were found for this website.")
                } else {
                    cookieNames.forEach { cookie ->
                        Row(
                            Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            Text(cookie.name, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
                            TextButton(onClick = {
                                session.removeCurrentSiteCookie(cookie.name) { removed ->
                                    cookieNames = session.currentSiteCookies()
                                    cookieStatus = if (removed) {
                                        "Removal requested for ${cookie.name}"
                                    } else {
                                        "Could not remove ${cookie.name}"
                                    }
                                }
                            }) { Text("Remove") }
                        }
                    }
                }
                if (cookieStatus.isNotBlank()) {
                    Text(cookieStatus, style = MaterialTheme.typography.bodySmall)
                }
                Text(
                    "WebView hides HttpOnly cookies and does not expose cookie path details. Individual removal is best-effort for the default path; it may not remove every cookie with that name. Clear profile data removes cookies and site storage across this profile.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        Card(Modifier.fillMaxWidth()) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("Permissions for this website", style = MaterialTheme.typography.titleMedium)
                val origin = session.currentOrigin
                if (origin == null) {
                    Text("Open a website to configure its camera, microphone and location access.")
                } else {
                    Text(origin, style = MaterialTheme.typography.bodySmall)
                    val currentRule = session.sitePermissionRules.firstOrNull {
                        SitePermissionRule.normaliseOrigin(it.origin) == origin
                    } ?: SitePermissionRule(origin)
                    Text(
                        "Access is allowed only when both the profile-wide permission and this website's rule are enabled. New websites are denied by default.",
                        style = MaterialTheme.typography.bodySmall,
                    )
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text("Camera")
                            Text("Allow this exact website origin to request the camera.", style = MaterialTheme.typography.bodySmall)
                        }
                        Switch(
                            checked = currentRule.camera,
                            enabled = profile.permissions.camera,
                            onCheckedChange = { allowed ->
                                val updated = session.sitePermissionRules.filterNot { SitePermissionRule.normaliseOrigin(it.origin) == origin } +
                                    currentRule.copy(camera = allowed)
                                onSitePermissionsChange(updated)
                            },
                        )
                    }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text("Microphone")
                            Text("Allow this exact website origin to request the microphone.", style = MaterialTheme.typography.bodySmall)
                        }
                        Switch(
                            checked = currentRule.microphone,
                            enabled = profile.permissions.microphone,
                            onCheckedChange = { allowed ->
                                val updated = session.sitePermissionRules.filterNot { SitePermissionRule.normaliseOrigin(it.origin) == origin } +
                                    currentRule.copy(microphone = allowed)
                                onSitePermissionsChange(updated)
                            },
                        )
                    }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text("Location")
                            Text("Allow this exact website origin to request location.", style = MaterialTheme.typography.bodySmall)
                        }
                        Switch(
                            checked = currentRule.location,
                            enabled = profile.permissions.location,
                            onCheckedChange = { allowed ->
                                val updated = session.sitePermissionRules.filterNot { SitePermissionRule.normaliseOrigin(it.origin) == origin } +
                                    currentRule.copy(location = allowed)
                                onSitePermissionsChange(updated)
                            },
                        )
                    }
                    Text(
                        "Profile-wide permission switches remain the master controls. Turning one off blocks that capability on every website.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
        Card(Modifier.fillMaxWidth()) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Fingerprint diagnostics", style = MaterialTheme.typography.titleMedium)
                Text(
                    "Read the browser and device signals visible to the current page in this profile.",
                    style = MaterialTheme.typography.bodySmall,
                )
                Button(onClick = session::runFingerprintDiagnostics, modifier = Modifier.fillMaxWidth()) {
                    Text("Run fingerprint check")
                }
                if (session.fingerprintDiagnostics.isNotEmpty()) {
                    session.fingerprintDiagnostics.forEach { item ->
                        Row(
                            Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.Top,
                        ) {
                            Text(item.label, Modifier.weight(0.8f), style = MaterialTheme.typography.bodySmall)
                            Text(
                                item.value,
                                Modifier.weight(1.2f),
                                style = MaterialTheme.typography.bodySmall,
                                textAlign = androidx.compose.ui.text.style.TextAlign.End,
                            )
                        }
                    }
                }
                Text(
                    "These are the values exposed to this page, not proof of complete fingerprint protection or another operating system's identity.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        Card(Modifier.fillMaxWidth()) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Blocked tracker domains", style = MaterialTheme.typography.titleMedium)
                val recordedHosts = (profile.blockedTrackerHosts + session.blockedHosts)
                    .distinct().takeLast(20)
                if (recordedHosts.isEmpty()) {
                    Text(
                        "No tracker domains have been recorded for this profile yet.",
                        style = MaterialTheme.typography.bodyMedium,
                    )
                } else {
                    recordedHosts.forEach { host ->
                        Text(host, style = MaterialTheme.typography.bodyMedium)
                    }
                }
            }
        }
        Card(Modifier.fillMaxWidth()) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Clear browsing data", style = MaterialTheme.typography.titleMedium)
                Text(
                    "Remove cookies, website storage, cache and browsing history from this profile. Saved bookmarks stay available.",
                    style = MaterialTheme.typography.bodySmall,
                )
                Button(onClick = onClearData, modifier = Modifier.fillMaxWidth()) {
                    Text("Clear profile data")
                }
            }
        }
        Text(
            "These controls reduce some tracking. Android WebView does not provide complete fingerprint isolation or anonymity.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}
@Composable
private fun AuthDialog(session: BrowserSession, request: BrowserSession.AuthRequest) {
    var username by remember { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = session::cancelAuth,
        title = { Text("Sign in to ${request.host}") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (request.realm.isNotBlank()) Text(request.realm)
                Field("Username", username, { username = it })
                Field("Password", password, { password = it }, KeyboardType.Password)
            }
        },
        confirmButton = {
            TextButton(onClick = { session.answerAuth(username, password) }) { Text("Sign in") }
        },
        dismissButton = { TextButton(onClick = session::cancelAuth) { Text("Cancel") } },
    )
}