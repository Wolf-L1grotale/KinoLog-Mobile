package com.kinolog.app.ui

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ExitToApp
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import com.kinolog.app.MainActivity
import com.kinolog.app.config.AppConfig
import com.kinolog.app.data.Database
import com.kinolog.app.model.SyncProvider
import com.kinolog.app.model.ProviderSyncState
import com.kinolog.app.model.SyncResult
import com.kinolog.app.model.SyncStatus
import com.kinolog.app.sync.DropboxAuth
import com.kinolog.app.sync.DropboxSync
import com.kinolog.app.util.Util
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import android.os.Handler
import android.os.Looper
import java.time.format.DateTimeFormatter

private val ProviderBlue = Color(0xFF0061FF)
private val ProviderPurple = Color(0xFF7C4DFF)
private val ProviderTeal = Color(0xFF00897B)
private val ProviderOrange = Color(0xFFFB8C00)
private val SyncGreen = Color(0xFF4CAF50)
private val SyncAmber = Color(0xFFFFB300)
private val SyncRed = Color(0xFFEF5350)
private val SyncMuted = Color(0xFF9E9E9E)
private val Divider = Color(0xFF3C3C3C)

@Composable
@OptIn(ExperimentalFoundationApi::class)
fun SettingsScreen(
    config: AppConfig,
    db: Database,
    sync: DropboxSync,
    activity: MainActivity,
    syncMessage: (String) -> Unit
) {
    var omdbKey by remember { mutableStateOf(config.omdbKey) }
    var kpToken by remember { mutableStateOf(config.kinopoiskToken) }
    var plexUrl by remember { mutableStateOf(config.plexUrl) }
    var plexToken by remember { mutableStateOf(config.plexToken) }
    var dbxKey by remember { mutableStateOf(config.dropboxKey) }
    var dbxRedirect by remember { mutableStateOf(config.dropboxRedirect) }
    var webdavUrl by remember { mutableStateOf(config.webdavUrl) }
    var webdavUser by remember { mutableStateOf(config.webdavUsername) }
    var webdavPass by remember { mutableStateOf(config.webdavPassword) }
    var folderUri by remember { mutableStateOf(config.folderUri) }
    var showSecrets by remember { mutableStateOf(false) }

    var selected by remember { mutableStateOf(sync.activeProvider()) }
    var status by remember { mutableStateOf(SyncStatus(null, null, "never", "")) }
    var providerState by remember(selected) {
        mutableStateOf(ProviderSyncState(provider = selected.id, vaultId = "", lastSyncTime = null))
    }
    var busy by remember { mutableStateOf(false) }
    var dropboxConnected by remember { mutableStateOf(false) }
    var refreshTick by remember { mutableStateOf(0) }

    var showAuth by remember { mutableStateOf(false) }
    var showOptions by remember { mutableStateOf(false) }
    var showOverwriteConfirm by remember { mutableStateOf(false) }
    var showDisconnect by remember { mutableStateOf(false) }
    var showVaultInfo by remember { mutableStateOf(false) }
    var showResolve by remember { mutableStateOf(false) }
    var deleteCloud by remember { mutableStateOf(false) }
    var advancedOpen by remember { mutableStateOf(false) }
    var secretMenu by remember { mutableStateOf(false) }

    val ctx = LocalContext.current
    val folderPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri: Uri? ->
        if (uri != null) {
            try {
                val flags = Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
                ctx.contentResolver.takePersistableUriPermission(uri, flags)
            } catch (_: Exception) { }
            folderUri = uri.toString()
            config.folderUri = folderUri
            config.syncProvider = SyncProvider.FOLDER.id
            config.save()
            selected = SyncProvider.FOLDER
            sync.setActiveProvider(SyncProvider.FOLDER)
            providerState = sync.state(SyncProvider.FOLDER)
            status = db.getSyncStatus()
            syncMessage("Папка выбрана")
        }
    }

    fun refresh() { refreshTick++ }

    fun runSync(label: String, provider: SyncProvider = selected, action: () -> SyncResult) {
        busy = true
        syncMessage("$label…")
        CoroutineScope(Dispatchers.IO).launch {
            try {
                val res = action()
                syncMessage(res.message)
            } catch (e: Exception) {
                syncMessage("Ошибка синхронизации: ${e.message}")
            } finally {
                refresh()
                busy = false
            }
        }
    }

    fun saveConfig() {
        config.omdbKey = omdbKey
        config.kinopoiskToken = kpToken
        config.plexUrl = plexUrl.trim().trimEnd('/')
        config.plexToken = plexToken.trim()
        config.dropboxKey = dbxKey
        config.dropboxRedirect = dbxRedirect
        config.webdavUrl = webdavUrl.trim()
        config.webdavUsername = webdavUser.trim()
        config.webdavPassword = webdavPass
        config.folderUri = folderUri
        config.save()
        syncMessage("Настройки сохранены")
        refresh()
    }

    fun selectProvider(p: SyncProvider) {
        selected = p
        providerState = ProviderSyncState(provider = p.id, vaultId = "", lastSyncTime = null)
        CoroutineScope(Dispatchers.IO).launch {
            try {
                sync.setActiveProvider(p)
                val st = db.getSyncStatus()
                val ps = sync.state(p)
                val dc = sync.backendFor(SyncProvider.DROPBOX)?.isConnected() == true
                CoroutineScope(Dispatchers.Main).launch {
                    status = st
                    providerState = ps
                    dropboxConnected = dc
                }
            } catch (_: Exception) { }
        }
    }

    LaunchedEffect(selected, refreshTick) {
        val p = selected
        val snapshot = withContext(Dispatchers.IO) {
            val st = try { db.getSyncStatus() } catch (_: Exception) { SyncStatus(null, null, "never", "") }
            val ps = try { sync.state(p) } catch (_: Exception) { ProviderSyncState(provider = p.id, vaultId = "", lastSyncTime = null) }
            val dc = try { sync.backendFor(SyncProvider.DROPBOX)?.isConnected() == true } catch (_: Exception) { false }
            Triple(st, ps, dc)
        }
        status = snapshot.first
        providerState = snapshot.second
        dropboxConnected = snapshot.third
    }

    // dropboxConnected is state refreshed off the main thread in LaunchedEffect
    val providerConnected = when (selected) {
        SyncProvider.DROPBOX -> dropboxConnected
        SyncProvider.WEBDAV -> config.webdavConfigured()
        SyncProvider.FOLDER -> config.folderConfigured()
        SyncProvider.WIFI -> false
    }
    val failed = providerConnected && (status.status == "error" || status.status == "conflict")

    val statusText = when {
        !providerConnected -> "Не подключено"
        busy -> "Синхронизация…"
        status.status == "error" -> "Ошибка"
        status.status == "conflict" -> "Конфликт"
        status.status == "never" || providerState.lastSyncTime == null -> "Ожидает"
        else -> "Синхронизировано"
    }
    val statusColor = when {
        !providerConnected -> SyncMuted
        busy -> MaterialTheme.colorScheme.secondary
        status.status == "error" || status.status == "conflict" -> SyncRed
        status.status == "never" || providerState.lastSyncTime == null -> SyncAmber
        else -> SyncGreen
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState())
            .padding(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 24.dp)
    ) {
        Text("Синхронизация", fontSize = 22.sp, fontWeight = FontWeight.Bold)
        Text(
            "Как в Enpass: выберите место хранения копии. Коллекция синхронизируется между устройствами через выбранный сервис.",
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            fontSize = 13.sp,
            modifier = Modifier.padding(top = 4.dp)
        )

        Text("Способ синхронизации", fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(top = 16.dp, bottom = 8.dp))

        ProviderRow(SyncProvider.DROPBOX, selected == SyncProvider.DROPBOX, dropboxConnected, providerState.let { if (selected == SyncProvider.DROPBOX) (it.accountName ?: "Облачное хранилище") else "Облачное хранилище" }, ProviderBlue) { selectProvider(SyncProvider.DROPBOX) }
        ProviderRow(SyncProvider.WEBDAV, selected == SyncProvider.WEBDAV, config.webdavConfigured(), config.webdavUrl.ifBlank { "Собственный сервер / Nextcloud" }, ProviderPurple) { selectProvider(SyncProvider.WEBDAV) }
        ProviderRow(SyncProvider.FOLDER, selected == SyncProvider.FOLDER, config.folderConfigured(), if (config.folderUri.isBlank()) "Локальная папка или сетевой диск" else (Uri.parse(config.folderUri).lastPathSegment ?: config.folderUri), ProviderTeal) { selectProvider(SyncProvider.FOLDER) }
        ProviderRow(SyncProvider.WIFI, selected == SyncProvider.WIFI, false, "Синхронизация по локальной сети (скоро)", ProviderOrange) { selectProvider(SyncProvider.WIFI) }

        Card(
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
            modifier = Modifier.fillMaxWidth().padding(top = 14.dp)
        ) {
            Column(modifier = Modifier.padding(16.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(
                        modifier = Modifier.size(44.dp).clip(CircleShape).background(providerColor(selected).copy(alpha = if (providerConnected) 1f else 0.35f)),
                        contentAlignment = Alignment.Center
                    ) { Text(providerBadge(selected), color = Color.White, fontWeight = FontWeight.Bold, fontSize = 14.sp) }
                    Spacer(Modifier.width(12.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Text(selected.title, fontWeight = FontWeight.SemiBold, fontSize = 17.sp)
                        Text(
                            when (selected) {
                                SyncProvider.DROPBOX -> providerState.accountName ?: "Облачное хранилище"
                                SyncProvider.WEBDAV -> config.webdavUrl.ifBlank { "Собственный сервер / Nextcloud" }
                                SyncProvider.FOLDER -> if (config.folderUri.isBlank()) "Локальная папка или сетевой диск" else (Uri.parse(config.folderUri).lastPathSegment ?: config.folderUri)
                                SyncProvider.WIFI -> "Локальная сеть"
                            },
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            fontSize = 12.sp,
                            maxLines = 1
                        )
                    }
                    StatusChip(statusText, statusColor)
                }

                HorizontalDivider(modifier = Modifier.padding(vertical = 12.dp), color = Divider)

                if (selected == SyncProvider.WIFI) {
                    Text(
                        "Wi-Fi Sync (как в Enpass) требует локальный сервер синхронизации в сети. На Android-клиенте пока не реализовано — используйте Dropbox, WebDAV или папку.",
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        fontSize = 13.sp
                    )
                } else if (providerConnected) {
                    InfoRow("Последняя синхронизация", syncTimeLine(providerState.lastSyncTime))
                    InfoRow("Ревизия / версия", providerState.remoteRev ?: "—", mono = true)
                    if (failed || status.status == "never") {
                        InfoRow("Последняя попытка", syncTimeLine(status.syncTime))
                    }
                } else {
                    Text(providerSetupHint(selected), color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 13.sp)
                }

                if (failed && selected != SyncProvider.WIFI) {
                    Surface(
                        color = MaterialTheme.colorScheme.errorContainer,
                        shape = RoundedCornerShape(8.dp),
                        modifier = Modifier.fillMaxWidth().padding(top = 10.dp)
                    ) {
                        Column(modifier = Modifier.padding(12.dp)) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Icon(Icons.Filled.Warning, contentDescription = null, tint = MaterialTheme.colorScheme.onErrorContainer, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(6.dp))
                                Text("Ошибка синхронизации", fontWeight = FontWeight.SemiBold, fontSize = 13.sp, color = MaterialTheme.colorScheme.onErrorContainer)
                            }
                            Text(status.message.ifBlank { "Не удалось обменяться данными." }, fontSize = 12.sp, color = MaterialTheme.colorScheme.onErrorContainer, modifier = Modifier.padding(top = 4.dp))
                            TextButton(onClick = { showResolve = true }, contentPadding = PaddingValues(0.dp)) { Text("Устранить сейчас") }
                        }
                    }
                } else if (providerConnected && status.message.isNotBlank() && status.status != "never") {
                    Text(status.message, color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 12.sp, modifier = Modifier.padding(top = 4.dp))
                }

                when (selected) {
                    SyncProvider.DROPBOX -> DropboxConfigBlock(
                        connected = dropboxConnected,
                        busy = busy,
                        onConnect = {
                            if (!config.dropboxConfigured()) {
                                advancedOpen = true
                                syncMessage("Укажите DROPBOX_APP_KEY в разделе \"Дополнительно\" (секрет не нужен, используется PKCE).")
                            } else {
                                config.save(); showAuth = true
                            }
                        },
                        onSync = { runSync("Синхронизация") { sync.forceSync(SyncProvider.DROPBOX) } },
                        onOptions = { showOptions = true },
                        optionsMenu = {
                            ProviderOptionsMenu(
                                expanded = showOptions,
                                onDismiss = { showOptions = false },
                                onReauth = { showOptions = false; showAuth = true },
                                onInfo = { showOptions = false; providerState = sync.state(selected); showVaultInfo = true },
                                onOverwrite = { showOptions = false; showOverwriteConfirm = true },
                                onDisconnect = { showOptions = false; deleteCloud = false; showDisconnect = true }
                            )
                        }
                    )

                    SyncProvider.WEBDAV -> WebDavConfigBlock(
                        url = webdavUrl, onUrl = { webdavUrl = it },
                        user = webdavUser, onUser = { webdavUser = it },
                        pass = webdavPass, onPass = { webdavPass = it },
                        showSecrets = showSecrets,
                        connected = providerConnected,
                        busy = busy,
                        onSaveAndSync = {
                            config.webdavUrl = webdavUrl.trim()
                            config.webdavUsername = webdavUser.trim()
                            config.webdavPassword = webdavPass
                            config.syncProvider = SyncProvider.WEBDAV.id
                            config.save()
                            selectProvider(SyncProvider.WEBDAV)
                            runSync("Синхронизация WebDAV") { sync.forceSync(SyncProvider.WEBDAV) }
                        },
                        onSync = { runSync("Синхронизация WebDAV") { sync.forceSync(SyncProvider.WEBDAV) } },
                        onOptions = { showOptions = true },
                        optionsMenu = {
                            ProviderOptionsMenu(
                                expanded = showOptions,
                                onDismiss = { showOptions = false },
                                onReauth = { showOptions = false; syncMessage("Измените адрес/логин/пароль и нажмите «Сохранить и синхр.»") },
                                reauthLabel = "Изменить настройки",
                                onInfo = { showOptions = false; providerState = sync.state(selected); showVaultInfo = true },
                                onOverwrite = { showOptions = false; showOverwriteConfirm = true },
                                onDisconnect = { showOptions = false; deleteCloud = false; showDisconnect = true }
                            )
                        }
                    )

                    SyncProvider.FOLDER -> FolderConfigBlock(
                        folderUri = folderUri,
                        connected = providerConnected,
                        busy = busy,
                        onPick = { folderPicker.launch(null) },
                        onSync = { runSync("Синхронизация папки") { sync.forceSync(SyncProvider.FOLDER) } },
                        onOptions = { showOptions = true },
                        optionsMenu = {
                            ProviderOptionsMenu(
                                expanded = showOptions,
                                onDismiss = { showOptions = false },
                                onReauth = { showOptions = false; folderPicker.launch(null) },
                                reauthLabel = "Выбрать другую папку",
                                onInfo = { showOptions = false; providerState = sync.state(selected); showVaultInfo = true },
                                onOverwrite = { showOptions = false; showOverwriteConfirm = true },
                                onDisconnect = { showOptions = false; deleteCloud = false; showDisconnect = true }
                            )
                        }
                    )

                    SyncProvider.WIFI -> { /* info only */ }
                }
            }
        }

        Card(
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
            modifier = Modifier.fillMaxWidth().padding(top = 16.dp)
        ) {
            Column(modifier = Modifier.padding(16.dp)) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier
                        .fillMaxWidth()
                        .combinedClickable(
                            onClick = { advancedOpen = !advancedOpen },
                            onLongClick = { secretMenu = !secretMenu; advancedOpen = true }
                        )
                ) {
                    Text("Дополнительно", fontWeight = FontWeight.SemiBold, fontSize = 15.sp, modifier = Modifier.weight(1f))
                    Text("Дополнительно", fontWeight = FontWeight.SemiBold, fontSize = 15.sp, modifier = Modifier.weight(1f))
                }
                if (advancedOpen) {
                    Text("Настройки API и параметры подключения. Хранятся только на этом устройстве.", color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 12.sp, modifier = Modifier.padding(top = 4.dp))
                    Text("Метаданные и оценки", fontWeight = FontWeight.Medium, fontSize = 13.sp, modifier = Modifier.padding(top = 12.dp))
                    OutlinedTextField(value = omdbKey, onValueChange = { omdbKey = it }, label = { Text("OMDB_API_KEY (опционально)") }, singleLine = true, modifier = Modifier.fillMaxWidth().padding(top = 6.dp))
                    OutlinedTextField(value = kpToken, onValueChange = { kpToken = it }, label = { Text("KINOPOISK_API_TOKEN (опционально)") }, singleLine = true, modifier = Modifier.fillMaxWidth().padding(top = 6.dp))
                    Text("Plex (поиск по вашей медиатеке)", fontWeight = FontWeight.Medium, fontSize = 13.sp, modifier = Modifier.padding(top = 12.dp))
                    OutlinedTextField(value = plexUrl, onValueChange = { plexUrl = it }, label = { Text("Plex URL (например http://192.168.1.10:32400)") }, singleLine = true, modifier = Modifier.fillMaxWidth().padding(top = 6.dp))
                    OutlinedTextField(value = plexToken, onValueChange = { plexToken = it }, label = { Text("X-Plex-Token") }, singleLine = true, visualTransformation = if (showSecrets) VisualTransformation.None else PasswordVisualTransformation(), modifier = Modifier.fillMaxWidth().padding(top = 6.dp))
                    Text("Приложение Dropbox (PKCE, без секрета)", fontWeight = FontWeight.Medium, fontSize = 13.sp, modifier = Modifier.padding(top = 12.dp))
                    Text("App key задан по умолчанию.", color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 12.sp, modifier = Modifier.padding(top = 4.dp))
                    if (secretMenu) {
                        OutlinedTextField(value = dbxKey, onValueChange = { dbxKey = it }, label = { Text("DROPBOX_APP_KEY (секретное меню)") }, singleLine = true, modifier = Modifier.fillMaxWidth().padding(top = 6.dp))
                    }
                    OutlinedTextField(value = dbxRedirect, onValueChange = { dbxRedirect = it }, label = { Text("Redirect URI") }, singleLine = true, modifier = Modifier.fillMaxWidth().padding(top = 6.dp))
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                        TextButton(onClick = { showSecrets = !showSecrets }) { Text(if (showSecrets) "Скрыть секреты" else "Показать секреты") }
                        Button(onClick = { saveConfig() }) { Text("Сохранить") }
                    }
                }
            }
        }

        Text(
            "Удаления распространяются только явными отметками: если фильма нет в облачной копии, это не означает, что он удалён.",
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            fontSize = 11.sp,
            modifier = Modifier.padding(top = 14.dp, start = 2.dp, end = 2.dp)
        )
    }

    if (showAuth) {
        DropboxAuthDialog(
            config = config, db = db, syncMessage = syncMessage,
            onConnected = {
                showAuth = false
                config.syncProvider = SyncProvider.DROPBOX.id
                config.save()
                selectProvider(SyncProvider.DROPBOX)
                runSync("Синхронизация") { sync.forceSync(SyncProvider.DROPBOX) }
            },
            onClose = { showAuth = false; refresh() }
        )
    }

    if (showOverwriteConfirm) {
        KinoDialog(onDismiss = { showOverwriteConfirm = false }) {
            Text("Перезаписать облачную копию?", fontWeight = FontWeight.Bold)
            Text(
                "Локальные данные будут загружены в выбранное хранилище и заменят облачную копию. " +
                "Изменения с других устройств, ещё не полученные сюда, будут потеряны.",
                fontSize = 13.sp,
                modifier = Modifier.padding(top = 8.dp)
            )
            Row(modifier = Modifier.padding(top = 12.dp)) {
                TextButton(onClick = { showOverwriteConfirm = false }) { Text("Отмена") }
                Button(onClick = {
                    showOverwriteConfirm = false
                    runSync("Перезапись облака") { sync.forceUpload(selected) }
                }, colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error, contentColor = MaterialTheme.colorScheme.onError)) { Text("Перезаписать") }
            }
        }
    }

    if (showDisconnect) {
        KinoDialog(onDismiss = { showDisconnect = false }) {
            Text("Отключить ${selected.title}?", fontWeight = FontWeight.Bold)
            Text(
                "KinoLog больше не будет синхронизировать данные с этим хранилищем. " +
                "Данные в хранилище останутся без изменений.",
                fontSize = 13.sp,
                modifier = Modifier.padding(top = 8.dp)
            )
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.fillMaxWidth().padding(top = 8.dp).clickable { deleteCloud = !deleteCloud }
            ) {
                Checkbox(checked = deleteCloud, onCheckedChange = { deleteCloud = it })
                Text("Также удалить облачную копию", fontSize = 13.sp)
            }
            if (deleteCloud) {
                Text("Файл ${DropboxSync.SYNC_FILE_NAME} будет удалён из хранилища.", color = SyncRed, fontSize = 12.sp)
            }
            Row(modifier = Modifier.padding(top = 12.dp)) {
                TextButton(onClick = { showDisconnect = false }) { Text("Отмена") }
                Button(onClick = {
                    showDisconnect = false
                    val alsoDelete = deleteCloud
                    val p = selected
                    deleteCloud = false
                    busy = true
                    CoroutineScope(Dispatchers.IO).launch {
                        val deleted = if (alsoDelete) sync.deleteCloudCopy(p) else true
                        sync.disconnect(p)
                        refresh()
                        busy = false
                        syncMessage(
                            when {
                                !alsoDelete -> "${p.title} отключён"
                                deleted -> "${p.title} отключён, облачная копия удалена"
                                else -> "${p.title} отключён, но удалить облачную копию не удалось"
                            }
                        )
                    }
                }, colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error, contentColor = MaterialTheme.colorScheme.onError)) { Text("Отключить") }
            }
        }
    }

    if (showVaultInfo) {
        KinoDialog(onDismiss = { showVaultInfo = false }) {
            Text("Сведения о хранилище", fontWeight = FontWeight.Bold)
            Text("Идентификаторы и ревизия облачной копии (поля sync_info, как в Enpass).", color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 12.sp, modifier = Modifier.padding(top = 4.dp))
            Spacer(Modifier.height(8.dp))
            InfoRow("Провайдер", selected.title)
            InfoRow("Хранилище (vault id)", providerState.vaultId, mono = true)
            InfoRow("Хранилище в облаке", providerState.remoteId ?: "—", mono = true)
            InfoRow("Ревизия / версия", providerState.remoteRev ?: "—", mono = true)
            InfoRow("Хеш облачной копии", providerState.remoteHash ?: "—", mono = true)
            InfoRow("Локальная контрольная сумма", providerState.localFingerprint ?: "—", mono = true)
            InfoRow("Изменено в облаке", providerState.remoteModified ?: "—")
            Text("Совпадение контрольных сумм означает, что копии идентичны и повторная загрузка не требуется.", color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 11.sp, modifier = Modifier.padding(top = 8.dp))
            Row(modifier = Modifier.padding(top = 12.dp)) { TextButton(onClick = { showVaultInfo = false }) { Text("Закрыть") } }
        }
    }

    if (showResolve) {
        KinoDialog(onDismiss = { showResolve = false }) {
            Text("Устранение ошибки", fontWeight = FontWeight.Bold)
            Text(status.message.ifBlank { "Не удалось обменяться данными с облаком." }, fontSize = 13.sp, modifier = Modifier.padding(top = 8.dp))
            InfoRow("Последняя попытка", syncTimeLine(status.syncTime))
            Text("Проверьте подключение/доступ. Для Dropbox можно переавторизоваться; для WebDAV — адрес и учётные данные; для папки — доступ к папке.", color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 12.sp, modifier = Modifier.padding(top = 8.dp))
            Row(modifier = Modifier.padding(top = 12.dp)) {
                TextButton(onClick = { showResolve = false }) { Text("Закрыть") }
                if (selected == SyncProvider.DROPBOX) {
                    TextButton(onClick = { showResolve = false; showAuth = true }) { Text("Переавторизоваться") }
                }
                Button(onClick = { showResolve = false; runSync("Синхронизация") { sync.forceSync(selected) } }) { Text("Повторить") }
            }
        }
    }
}

@Composable
private fun ProviderRow(provider: SyncProvider, selected: Boolean, connected: Boolean, detail: String, color: Color, onClick: () -> Unit) {
    val border = if (selected) MaterialTheme.colorScheme.primary else Divider
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 4.dp)
            .border(width = if (selected) 2.dp else 1.dp, color = border, shape = RoundedCornerShape(12.dp))
            .clip(RoundedCornerShape(12.dp))
            .clickable(onClick = onClick)
            .padding(12.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            modifier = Modifier.size(36.dp).clip(CircleShape).background(color.copy(alpha = if (connected || selected) 1f else 0.35f)),
            contentAlignment = Alignment.Center
        ) { Text(providerBadge(provider), color = Color.White, fontWeight = FontWeight.Bold, fontSize = 12.sp) }
        Spacer(Modifier.width(12.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(provider.title, fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal)
            Text(detail, color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 12.sp, maxLines = 1)
        }
        if (connected) {
            Text("●", color = SyncGreen, fontSize = 12.sp)
        } else if (!provider.available) {
            Text("скоро", color = SyncMuted, fontSize = 11.sp)
        }
    }
}

@Composable
private fun DropboxConfigBlock(
    connected: Boolean,
    busy: Boolean,
    onConnect: () -> Unit,
    onSync: () -> Unit,
    onOptions: () -> Unit,
    optionsMenu: @Composable () -> Unit
) {
    Row(modifier = Modifier.fillMaxWidth().padding(top = 14.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        if (connected) {
            Button(onClick = onSync, enabled = !busy, modifier = Modifier.weight(1f)) {
                if (busy) CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp, color = MaterialTheme.colorScheme.onPrimary)
                else Icon(Icons.Filled.Refresh, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(8.dp)); Text(if (busy) "Синхронизация…" else "Синхронизировать")
            }
            Box {
                OutlinedButton(onClick = onOptions, enabled = !busy) {
                    Icon(Icons.Filled.MoreVert, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(4.dp)); Text("Опции")
                }
                optionsMenu()
            }
        } else {
            Button(onClick = onConnect, enabled = !busy, modifier = Modifier.weight(1f)) { Text("Подключить Dropbox") }
        }
    }
}

@Composable
private fun WebDavConfigBlock(
    url: String, onUrl: (String) -> Unit,
    user: String, onUser: (String) -> Unit,
    pass: String, onPass: (String) -> Unit,
    showSecrets: Boolean,
    connected: Boolean,
    busy: Boolean,
    onSaveAndSync: () -> Unit,
    onSync: () -> Unit,
    onOptions: () -> Unit,
    optionsMenu: @Composable () -> Unit
) {
    OutlinedTextField(value = url, onValueChange = onUrl, label = { Text("Адрес WebDAV (папка или .zip)") }, singleLine = true, modifier = Modifier.fillMaxWidth().padding(top = 10.dp), placeholder = { Text("https://nextcloud.example.com/remote.php/dav/files/user/KinoLog") })
    OutlinedTextField(value = user, onValueChange = onUser, label = { Text("Имя пользователя") }, singleLine = true, modifier = Modifier.fillMaxWidth().padding(top = 6.dp))
    OutlinedTextField(value = pass, onValueChange = onPass, label = { Text("Пароль / пароль приложения") }, singleLine = true, visualTransformation = if (showSecrets) VisualTransformation.None else PasswordVisualTransformation(), modifier = Modifier.fillMaxWidth().padding(top = 6.dp))
    Row(modifier = Modifier.fillMaxWidth().padding(top = 10.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Button(onClick = onSaveAndSync, enabled = !busy && url.isNotBlank(), modifier = Modifier.weight(1f)) { Text(if (connected) "Сохранить и синхр." else "Подключить") }
        if (connected) {
            OutlinedButton(onClick = onSync, enabled = !busy) { Icon(Icons.Filled.Refresh, contentDescription = null) }
            Box { OutlinedButton(onClick = onOptions, enabled = !busy) { Icon(Icons.Filled.MoreVert, contentDescription = null) }; optionsMenu() }
        }
    }
}

@Composable
private fun FolderConfigBlock(
    folderUri: String,
    connected: Boolean,
    busy: Boolean,
    onPick: () -> Unit,
    onSync: () -> Unit,
    onOptions: () -> Unit,
    optionsMenu: @Composable () -> Unit
) {
    Text(
        if (folderUri.isBlank()) "Папка не выбрана" else folderUri,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        fontSize = 12.sp,
        modifier = Modifier.padding(top = 10.dp)
    )
    Row(modifier = Modifier.fillMaxWidth().padding(top = 10.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Button(onClick = onPick, enabled = !busy, modifier = Modifier.weight(1f)) { Text(if (connected) "Сменить папку" else "Выбрать папку") }
        if (connected) {
            OutlinedButton(onClick = onSync, enabled = !busy) { Icon(Icons.Filled.Refresh, contentDescription = null); Spacer(Modifier.width(4.dp)); Text("Синхр.") }
            Box { OutlinedButton(onClick = onOptions, enabled = !busy) { Icon(Icons.Filled.MoreVert, contentDescription = null) }; optionsMenu() }
        }
    }
}

@Composable
private fun ProviderOptionsMenu(
    expanded: Boolean,
    onDismiss: () -> Unit,
    onReauth: () -> Unit,
    reauthLabel: String = "Переавторизоваться / изменить",
    onInfo: () -> Unit,
    onOverwrite: () -> Unit,
    onDisconnect: () -> Unit
) {
    DropdownMenu(expanded = expanded, onDismissRequest = onDismiss) {
        DropdownMenuItem(text = { Text(reauthLabel) }, leadingIcon = { Icon(Icons.Filled.Refresh, contentDescription = null) }, onClick = onReauth)
        DropdownMenuItem(text = { Text("Сведения о хранилище") }, leadingIcon = { Icon(Icons.Filled.Info, contentDescription = null) }, onClick = onInfo)
        DropdownMenuItem(text = { Text("Перезаписать облако") }, onClick = onOverwrite)
        HorizontalDivider(color = Divider)
        DropdownMenuItem(text = { Text("Отключить", color = SyncRed) }, leadingIcon = { Icon(Icons.Filled.ExitToApp, contentDescription = null, tint = SyncRed) }, onClick = onDisconnect)
    }
}

@Composable
private fun StatusChip(text: String, color: Color) {
    Surface(shape = RoundedCornerShape(50), color = color.copy(alpha = 0.16f)) {
        Text(text, color = color, fontSize = 11.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp))
    }
}

@Composable
private fun InfoRow(label: String, value: String, mono: Boolean = false) {
    Column(modifier = Modifier.padding(vertical = 3.dp)) {
        Text(label, color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 11.sp)
        Text(value, fontSize = 13.sp, fontFamily = if (mono) FontFamily.Monospace else FontFamily.Default)
    }
}

private fun providerBadge(p: SyncProvider): String = when (p) {
    SyncProvider.DROPBOX -> "Db"
    SyncProvider.WEBDAV -> "W"
    SyncProvider.FOLDER -> "F"
    SyncProvider.WIFI -> "Wi"
}

private fun providerColor(p: SyncProvider): Color = when (p) {
    SyncProvider.DROPBOX -> ProviderBlue
    SyncProvider.WEBDAV -> ProviderPurple
    SyncProvider.FOLDER -> ProviderTeal
    SyncProvider.WIFI -> ProviderOrange
}

private fun providerDetail(p: SyncProvider, sync: DropboxSync, config: AppConfig): String = when (p) {
    SyncProvider.DROPBOX -> sync.accountLabel(p) ?: "Облачное хранилище"
    SyncProvider.WEBDAV -> config.webdavUrl.ifBlank { "Собственный сервер / Nextcloud" }
    SyncProvider.FOLDER -> sync.accountLabel(p) ?: "Локальная папка или сетевой диск"
    SyncProvider.WIFI -> "Локальная сеть"
}

private fun providerSetupHint(p: SyncProvider): String = when (p) {
    SyncProvider.DROPBOX -> "Подключите Dropbox — KinoLog загрузит коллекцию в облако и будет обмениваться изменениями."
    SyncProvider.WEBDAV -> "Укажите адрес WebDAV-папки (Nextcloud/ownCloud/любой WebDAV) и учётные данные."
    SyncProvider.FOLDER -> "Выберите папку (на устройстве, SD-карте или сетевом диске через проводник). В неё будет записываться kinolog_sync.zip."
    SyncProvider.WIFI -> "Wi-Fi Sync пока недоступен на Android."
}

private fun syncTimeLine(iso: String?): String {
    if (iso.isNullOrBlank()) return "ещё не выполнялась"
    val ts = Util.parseTs(iso) ?: return iso
    val absolute = ts.format(DateTimeFormatter.ofPattern("dd.MM.yyyy, HH:mm"))
    val rel = Util.relTime(iso)
    return if (rel.isNotEmpty()) "$absolute · $rel" else absolute
}

@Composable
private fun DropboxAuthDialog(
    config: AppConfig,
    db: Database,
    syncMessage: (String) -> Unit,
    onConnected: () -> Unit,
    onClose: () -> Unit
) {
    var pastedUrl by remember { mutableStateOf("") }
    var authStatus by remember { mutableStateOf("") }
    val authRequest = remember { DropboxAuth(config).createAuthRequest() }
    val authUrl = authRequest.url
    val appContext = LocalContext.current

    fun connectWithCode(code: String) {
        authStatus = "Код получен, запрашиваю токен..."
        CoroutineScope(Dispatchers.IO).launch {
            try {
                val auth = DropboxAuth(config)
                val token = auth.exchangeCode(code, authRequest.codeVerifier)
                val expires = if (token.expiresIn > 0)
                    System.currentTimeMillis() / 1000.0 + token.expiresIn
                else null
                val name = auth.getAccountName(token.accessToken)
                db.saveDropboxTokens(token.accessToken, token.refreshToken ?: "", expires, name)
                authStatus = "Dropbox подключён: $name"
                syncMessage("Dropbox подключён: $name")
                onConnected()
            } catch (e: Exception) {
                authStatus = "Ошибка: ${e.message}"
                syncMessage("Ошибка подключения Dropbox: ${e.message}")
            }
        }
    }

    KinoDialog(onDismiss = onClose) {
        Text("Подключить Dropbox", fontWeight = FontWeight.Bold)
        Text(
            "Способ 1: «Открыть в браузере» → войти в Dropbox → после входа скопируйте адрес страницы (там есть code=...) и вставьте ниже. Способ 2: войти прямо в окне ниже.",
            fontSize = 12.sp,
            modifier = Modifier.padding(top = 4.dp)
        )
        if (authStatus.isNotEmpty()) {
            Surface(
                color = MaterialTheme.colorScheme.secondaryContainer,
                modifier = Modifier.padding(top = 8.dp)
            ) {
                Text(authStatus, modifier = Modifier.padding(8.dp), fontSize = 12.sp)
            }
        }
        OutlinedTextField(
            value = pastedUrl,
            onValueChange = { pastedUrl = it },
            label = { Text("Ссылка после входа (полная)") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth().padding(top = 8.dp)
        )
        Row(
            modifier = Modifier.padding(top = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Button(onClick = {
                try {
                    appContext.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(authUrl)))
                    authStatus = "Браузер открыт. После входа скопируйте адрес с code=... и вставьте сюда."
                } catch (_: Exception) {
                    authStatus = "Не удалось открыть браузер"
                }
            }) { Text("Открыть в браузере") }
            Button(onClick = {
                val code = Regex("code=([^&]+)").find(pastedUrl)?.groupValues?.get(1)
                if (code == null) {
                    authStatus = "В вставленной ссылке нет code=..."
                } else {
                    connectWithCode(code)
                }
            }) { Text("Подключить") }
        }
        AndroidView(
            modifier = Modifier
                .fillMaxWidth()
                .height(320.dp)
                .padding(top = 8.dp),
            factory = { c ->
                buildDropboxWebView(c, authUrl, { msg -> Handler(Looper.getMainLooper()).post { authStatus = msg } }) { code ->
                    Handler(Looper.getMainLooper()).post { connectWithCode(code) }
                }
            }
        )
        Row(modifier = Modifier.padding(top = 12.dp)) {
            TextButton(onClick = onClose) { Text("Закрыть") }
        }
    }
}

private fun buildDropboxWebView(
    ctx: Context,
    authUrl: String,
    authStatusRef: (String) -> Unit,
    onCode: (String) -> Unit
): WebView {
    var exchanged = false

    fun tryCapture(url: String): Boolean {
        if (exchanged || !url.contains("code=")) return false
        val code = Regex("[?&]code=([^&]+)").find(url)?.groupValues?.get(1) ?: return false
        exchanged = true
        onCode(code)
        return true
    }

    val webView = WebView(ctx)
    webView.setBackgroundColor(android.graphics.Color.WHITE)
    webView.settings.javaScriptEnabled = true
    webView.settings.domStorageEnabled = true
    webView.settings.userAgentString =
        "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/124.0.0.0 Safari/537.36"
    webView.webViewClient = object : WebViewClient() {
        override fun shouldOverrideUrlLoading(view: WebView, url: String): Boolean {
            if (tryCapture(url)) {
                view.loadData(
                    "<html><body style='font-family:sans-serif;padding:16px'>" +
                        "<h2>Код авторизации получен ✓</h2>" +
                        "<p>Приложение обменивается с Dropbox. Можно закрыть окно.</p>" +
                        "</body></html>",
                    "text/html",
                    "utf-8"
                )
                return true
            }
            return false
        }

        override fun onPageStarted(view: WebView, url: String, favicon: android.graphics.Bitmap?) {
            if (tryCapture(url)) {
                view.loadData(
                    "<html><body style='font-family:sans-serif;padding:16px'>" +
                        "<h2>Код авторизации получен ✓</h2>" +
                        "<p>Приложение обменивается с Dropbox. Можно закрыть окно.</p>" +
                        "</body></html>",
                    "text/html",
                    "utf-8"
                )
            }
        }
    }
    webView.loadUrl(authUrl)
    CoroutineScope(Dispatchers.Main).launch {
        kotlinx.coroutines.delay(12000)
        val url = webView.url
        if (!exchanged && (url == null || url.isEmpty() || url.startsWith("about:blank"))) {
            authStatusRef("Страница Dropbox не загрузилась. Нажмите «Открыть в браузере», войдите и вставьте итоговую ссылку сюда.")
        }
    }
    return webView
}

