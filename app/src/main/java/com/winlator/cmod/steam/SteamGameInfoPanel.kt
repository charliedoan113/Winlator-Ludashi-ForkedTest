package com.winlator.cmod.steam

import com.winlator.cmod.ui.uiStr
import com.winlator.cmod.R
import android.widget.ImageView
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.graphics.Color
import androidx.compose.foundation.BorderStroke
import com.winlator.cmod.ui.theme.WinZShapes
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.text.style.TextOverflow
import com.bumptech.glide.Glide
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.text.DateFormat
import java.util.Date

/** Compact summary; detailed lists are lazy and only composed when requested. */
@Composable fun SteamGameInfoPanel(id: Int, landscape: Boolean = false, onArtwork: Boolean = false) {
    val context = LocalContext.current
    val state = observeSteam()
    val data = rememberSteamGameSnapshot(context, id)
    val achievements = data.achievements
    var showAchievements by remember(id) { mutableStateOf(false) }
    var showInfo by remember(id) { mutableStateOf(false) }
    var showDlc by remember(id) { mutableStateOf(false) }
    var profileRequested by remember(id) { mutableStateOf(false) }
    var achievementsRequested by remember(id) { mutableStateOf(false) }
    val profileBusy = SteamUserData.busy()
    val library = remember(state.library) { runCatching { JSONObject(state.library) }.getOrDefault(JSONObject()) }
    val gameInfo = data.info
    val dlcIds = remember(gameInfo) { SteamCatalog.dlcIds(gameInfo).sorted() }
    val dlcDepotApps = remember(gameInfo) { SteamCatalog.dlcDepotApps(gameInfo).values.toSet() }
    val ownedDlc = remember(library) { SteamCatalog.ownedAppIds(library) }
    var excludedDlc by remember(id) { mutableStateOf(SteamInstallOptions.excludedDlc(context, id)) }
    var steamInputEnabled by remember(id) { mutableStateOf(SteamInputOptions.enabled(context, id)) }
    val selectedDlc = remember(gameInfo, library, excludedDlc) {
        SteamCatalog.selectedDlc(gameInfo, library, excludedDlc)
    }
    val installedInfo by produceState(JSONObject(), id, SteamGames.version) {
        value = withContext(Dispatchers.IO) {
            if (java.io.File(context.filesDir, "steam-library/$id.json").isFile)
                runCatching { SteamGames.info(context, id) }.getOrDefault(JSONObject())
            else JSONObject()
        }
    }
    val installedGame = installedInfo.length() > 0
    val installedDlc = remember(installedInfo) { SteamCatalog.installedDlcIds(installedInfo) }
    val licensesReady = state.signedIn && SteamCatalog.packageMetadataReady(library)
    val dlcNames by produceState<Map<Int, String>>(emptyMap(), id, dlcIds.joinToString(","), state.signedIn) {
        value = if (!state.signedIn || dlcIds.isEmpty()) emptyMap() else withContext(Dispatchers.IO) {
            dlcIds.take(60).mapNotNull { dlcId ->
                val name = runCatching { SteamSession.info(dlcId).optJSONObject("common")?.optString("name") }
                    .getOrNull().orEmpty()
                if (name.isNotBlank()) dlcId to name else null
            }.toMap()
        }
    }
    val missingDlc = selectedDlc - installedDlc
    LaunchedEffect(id, state.signedIn, state.libraryLoading, profileBusy, data.ready) {
        if (data.ready && state.signedIn && !state.libraryLoading && !state.gameActive && !profileBusy) {
            if (!profileRequested && data.play == null) { profileRequested = true; SteamUserData.refreshProfile(context) }
            else if (!achievementsRequested) { achievementsRequested = true; SteamUserData.refreshAchievements(context, id) }
        }
    }
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        SteamInfoAction(Icons.Outlined.Info, uiStr(R.string.steam_ui_game_info), landscape, onArtwork, Modifier.weight(1f)) { showInfo = true }
        SteamInfoAction(
            Icons.Outlined.EmojiEvents,
            achievements?.let { "${it.count { a -> a.unlocked }} / ${it.size}" } ?: uiStr(R.string.steam_ui_achievements),
            landscape, onArtwork, Modifier.weight(1f)
        ) { showAchievements = true }
        SteamInfoAction(Icons.Outlined.Extension, uiStr(R.string.steam_store_dlc), landscape, onArtwork, Modifier.weight(1f)) { showDlc = true }
    }
    if (showInfo) AlertDialog(onDismissRequest = { showInfo = false }, title = { Text(uiStr(R.string.steam_ui_game_info)) }, text = {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            val info = data.info
            val associations = info.optJSONObject("common")?.optJSONObject("associations")
            for ((type, label) in listOf("developer" to uiStr(R.string.steam_ui_developer), "publisher" to uiStr(R.string.steam_ui_publisher))) {
                val names = associations?.keys()?.asSequence()?.mapNotNull { associations.optJSONObject(it) }
                    ?.filter { it.optString("type") == type }?.map { it.optString("name") }?.filter { it.isNotBlank() }?.toList().orEmpty()
                val value = names.joinToString(", ").ifBlank { info.optJSONObject("extended")?.optString(type).orEmpty() }
                if (value.isNotBlank()) Text("$label: $value")
            }
            val release = info.optJSONObject("common")?.optLong("steam_release_date") ?: 0L
            if (release > 0) Text(uiStr(R.string.steam_ui_release, DateFormat.getDateInstance().format(Date(release * 1000))))
            data.play?.let {
                Text(uiStr(R.string.steam_ui_playtime, "%.1f".format(it.optLong("playtimeForever") / 60.0)))
                val last = it.optLong("rtimeLastPlayed")
                if (last > 0) Text(uiStr(R.string.steam_ui_last_played, DateFormat.getDateInstance().format(Date(last * 1000))))
            }
        }
    }, confirmButton = { TextButton(onClick = { showInfo = false }) { Text(uiStr(R.string.ui_close)) } })
    if (showAchievements) Dialog(onDismissRequest = { showAchievements = false }) {
        Surface(shape = MaterialTheme.shapes.large) {
            Column(Modifier.fillMaxWidth().heightIn(max = (androidx.compose.ui.platform.LocalConfiguration.current.screenHeightDp * .8f).dp).padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(uiStr(R.string.steam_ui_achievements), Modifier.weight(1f), style = MaterialTheme.typography.titleLarge)
                    IconButton(enabled = state.signedIn && !state.gameActive && !SteamUserData.busy("achievements-$id"), onClick = { SteamUserData.refreshAchievements(context, id, true) }) { Icon(Icons.Outlined.Refresh, uiStr(R.string.steam_ui_refresh_info)) }
                }
                if (achievements == null) Text(if (SteamUserData.busy("achievements-$id")) uiStr(R.string.steam_ui_loading_achievements) else uiStr(R.string.steam_ui_connect_achievements))
                else {
                    Text(uiStr(R.string.steam_ui_ach_count, achievements.count { it.unlocked }, achievements.size))
                    LazyColumn(Modifier.weight(1f, fill = false), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                        items(achievements, key = { it.key }) { achievement ->
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                AndroidView(factory = { ImageView(it) }, update = { Glide.with(it).load(achievement.icon).into(it) }, onRelease = { Glide.with(it.context.applicationContext).clear(it) }, modifier = Modifier.size(40.dp))
                                Column(Modifier.weight(1f)) {
                                    Text(achievement.title, style = MaterialTheme.typography.labelLarge)
                                    Text(achievement.description, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                    if (achievement.unlockedAt > 0) Text(DateFormat.getDateInstance().format(Date(achievement.unlockedAt * 1000)), style = MaterialTheme.typography.labelSmall)
                                }
                                if (achievement.unlocked) Icon(Icons.Outlined.Check, null, Modifier.size(18.dp), tint = MaterialTheme.colorScheme.primary)
                            }
                        }
                    }
                }
                TextButton(onClick = { showAchievements = false }, modifier = Modifier.align(Alignment.End)) { Text(uiStr(R.string.ui_close)) }
            }
        }
    }
    if (showDlc) AlertDialog(
        onDismissRequest = { showDlc = false },
        title = { Text(uiStr(R.string.steam_store_dlc)) },
        text = {
            Column(
                Modifier.heightIn(max = 340.dp).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                if (dlcIds.isEmpty()) Text(uiStr(R.string.steam_dlc_no_entries))
                else {
                    if (!licensesReady) Text(uiStr(R.string.steam_dlc_wait_licenses), style = MaterialTheme.typography.bodySmall)
                    Text(
                        uiStr(
                            R.string.steam_dlc_owned_installed,
                            ownedDlc.intersect(dlcIds.toSet()).size,
                            installedDlc.intersect(dlcIds.toSet()).size
                        ),
                        style = MaterialTheme.typography.bodySmall
                    )
                    if (missingDlc.isNotEmpty()) {
                        Text(uiStr(R.string.steam_dlc_missing_count, missingDlc.size), color = MaterialTheme.colorScheme.error)
                    }
                    if (!installedGame) Text(uiStr(R.string.steam_dlc_install_game_first), color = MaterialTheme.colorScheme.onSurfaceVariant)
                    dlcIds.forEach { dlcId ->
                        val owned = dlcId in ownedDlc
                        val hasContent = dlcId in dlcDepotApps
                        val status = when {
                            dlcId in installedDlc -> uiStr(R.string.steam_dlc_installed_content)
                            !owned -> uiStr(R.string.steam_dlc_not_owned)
                            !hasContent -> uiStr(R.string.steam_dlc_no_separate_content)
                            else -> uiStr(R.string.steam_dlc_available)
                        }
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Checkbox(
                                checked = dlcId in selectedDlc,
                                enabled = licensesReady && owned && hasContent && !state.gameActive &&
                                    !state.downloading && SteamSession.installRequestId == 0,
                                onCheckedChange = { checked ->
                                    val next = if (checked) excludedDlc - dlcId else excludedDlc + dlcId
                                    SteamInstallOptions.setExcludedDlc(context, id, next)
                                    excludedDlc = next
                                }
                            )
                            Text(
                                "${dlcNames[dlcId].orEmpty().ifBlank { "DLC $dlcId" }}  $status",
                                style = MaterialTheme.typography.bodySmall,
                                modifier = Modifier.weight(1f)
                            )
                        }
                    }
                }
                HorizontalDivider()
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(uiStr(R.string.steam_input_title), style = MaterialTheme.typography.bodyMedium)
                        Text(uiStr(R.string.steam_input_description), style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    Switch(
                        checked = steamInputEnabled,
                        enabled = !state.gameActive && !state.downloading && SteamSession.installRequestId == 0,
                        onCheckedChange = { enabled ->
                            SteamInputOptions.setEnabled(context, id, enabled)
                            steamInputEnabled = enabled
                        }
                    )
                }
            }
        },
        confirmButton = {
            if (installedGame && missingDlc.isNotEmpty() && licensesReady && !state.gameActive && !state.downloading &&
                SteamSession.installRequestId == 0) {
                TextButton(onClick = { showDlc = false; SteamSession.installMissingDlc(id) }) {
                    Text(uiStr(R.string.steam_dlc_download_missing))
                }
            } else {
                TextButton(onClick = { showDlc = false }) { Text(uiStr(R.string.ui_close)) }
            }
        }
    )
}

@Composable
private fun SteamInfoAction(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    label: String,
    landscape: Boolean,
    onArtwork: Boolean,
    modifier: Modifier,
    onClick: () -> Unit
) {
    Surface(
        onClick = onClick,
        modifier = modifier.heightIn(min = if (landscape) 60.dp else 48.dp),
        shape = WinZShapes.Medium,
        color = if (onArtwork) Color.Black.copy(alpha = .58f) else if (landscape) Color.White.copy(alpha = .10f) else MaterialTheme.colorScheme.surfaceVariant,
        contentColor = if (landscape || onArtwork) Color.White else MaterialTheme.colorScheme.onSurface,
        border = BorderStroke(1.dp, if (landscape || onArtwork) Color.White.copy(alpha = .16f) else MaterialTheme.colorScheme.outlineVariant)
    ) {
        if (landscape) {
            Column(Modifier.padding(horizontal = 3.dp, vertical = 6.dp), horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(5.dp)) {
                Icon(icon, null, Modifier.size(20.dp))
                Text(label, style = MaterialTheme.typography.labelSmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
        } else {
            Row(Modifier.padding(horizontal = 12.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                Icon(icon, null, Modifier.size(20.dp))
                Spacer(Modifier.width(8.dp))
                Text(label, style = MaterialTheme.typography.labelMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}
