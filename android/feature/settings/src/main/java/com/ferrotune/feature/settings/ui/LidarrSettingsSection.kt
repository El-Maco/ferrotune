package com.ferrotune.feature.settings.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Radio
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.ferrotune.core.actions.LocalServerUrl
import com.ferrotune.core.designsystem.components.SectionCard

/**
 * Web Settings → Lidarr card. The state is local so typing doesn't refetch
 * profiles; the ViewModel owns network calls and messages.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun LidarrSettingsSection(
    viewModel: LidarrSettingsViewModel = hiltViewModel(),
) {
    val status by viewModel.status.collectAsStateWithLifecycle()
    val profiles by viewModel.profiles.collectAsStateWithLifecycle()
    val busy by viewModel.busy.collectAsStateWithLifecycle()
    val testResult by viewModel.testResult.collectAsStateWithLifecycle()
    val mappingResult by viewModel.mappingResult.collectAsStateWithLifecycle()

    var hydrated by remember { mutableStateOf(false) }
    var enabled by remember { mutableStateOf(false) }
    var url by remember { mutableStateOf("") }
    var apiKey by remember { mutableStateOf("") }
    var clearKey by remember { mutableStateOf(false) }
    var pathLidarrPrefix by remember { mutableStateOf("") }
    var pathFerrotunePrefix by remember { mutableStateOf("") }
    var rootFolder by remember { mutableStateOf("") }
    var qualityProfileId by remember { mutableStateOf(0L) }
    var metadataProfileId by remember { mutableStateOf(0L) }
    var monitorNewItems by remember { mutableStateOf("none") }
    var addImportListExclusion by remember { mutableStateOf(false) }

    LaunchedEffect(status) {
        val current = status ?: return@LaunchedEffect
        if (hydrated) return@LaunchedEffect
        hydrated = true
        enabled = current.enabled
        url = current.url
        pathLidarrPrefix = current.pathLidarrPrefix
        pathFerrotunePrefix = current.pathFerrotunePrefix
        rootFolder = current.rootFolder
        qualityProfileId = current.qualityProfileId
        metadataProfileId = current.metadataProfileId
        monitorNewItems = current.monitorNewItems.ifBlank { "none" }
        addImportListExclusion = current.addImportListExclusion
    }

    SectionCard(
        icon = Icons.Filled.Radio,
        title = "Lidarr",
        description = "Optional: search for music you don't own, request releases, and manage monitoring.",
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text("Enable Lidarr integration", style = MaterialTheme.typography.bodyMedium)
                Text(
                    "Adds an admin-only Lidarr tab to search and Lidarr actions to menus.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Switch(checked = enabled, onCheckedChange = { enabled = it })
        }

        OutlinedTextField(
            value = url,
            onValueChange = { url = it },
            label = { Text("Lidarr URL") },
            placeholder = { Text("http://lidarr:8686") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
        )
        OutlinedTextField(
            value = apiKey,
            onValueChange = {
                apiKey = it
                clearKey = false
            },
            label = { Text("API key") },
            placeholder = {
                Text(if (status?.hasApiKey == true) "Stored key (leave blank to keep)" else "Lidarr API key")
            },
            singleLine = true,
            visualTransformation = PasswordVisualTransformation(),
            modifier = Modifier.fillMaxWidth(),
        )
        if (status?.hasApiKey == true) {
            TextButton(onClick = {
                clearKey = true
                apiKey = ""
            }) {
                Text(if (clearKey) "Stored key will be cleared on save" else "Clear stored key")
            }
        }

        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(
                enabled = !busy && url.isNotBlank() && (apiKey.isNotBlank() || status?.hasApiKey == true),
                onClick = { viewModel.test(url, apiKey) },
            ) { Text("Test connection") }
            status?.let { current ->
                if (current.connected) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        androidx.compose.material3.Icon(
                            Icons.Filled.CheckCircle,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                        )
                        Text("Connected${current.version?.let { " · Lidarr $it" } ?: ""}", style = MaterialTheme.typography.bodySmall)
                    }
                }
            }
        }
        testResult?.let {
            Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        status?.error?.let {
            Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
        }

        HorizontalDivider()

        Text("Defaults for new artists", style = MaterialTheme.typography.titleSmall)
        val quality = profiles?.qualityProfiles.orEmpty()
        val metadata = profiles?.metadataProfiles.orEmpty()
        val roots = profiles?.rootFolders.orEmpty()

        Text("Root folder", style = MaterialTheme.typography.labelMedium)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            roots.forEach { folder ->
                FilterChip(
                    selected = rootFolder == folder.path,
                    onClick = { rootFolder = folder.path },
                    label = { Text(folder.path) },
                )
            }
            if (roots.isEmpty()) {
                Text("Save URL/API key to load root folders.", style = MaterialTheme.typography.bodySmall)
            }
        }

        Text("Quality profile", style = MaterialTheme.typography.labelMedium)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            quality.forEach { profile ->
                FilterChip(
                    selected = qualityProfileId == profile.id,
                    onClick = { qualityProfileId = profile.id },
                    label = { Text(profile.name) },
                )
            }
        }
        Text("Metadata profile", style = MaterialTheme.typography.labelMedium)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            metadata.forEach { profile ->
                FilterChip(
                    selected = metadataProfileId == profile.id,
                    onClick = { metadataProfileId = profile.id },
                    label = { Text(profile.name) },
                )
            }
        }
        Text("Future releases", style = MaterialTheme.typography.labelMedium)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            listOf("none" to "Do not monitor", "all" to "Monitor all", "new" to "New albums only").forEach { (value, label) ->
                FilterChip(
                    selected = monitorNewItems == value,
                    onClick = { monitorNewItems = value },
                    label = { Text(label) },
                )
            }
        }
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text("Add removed artists to import list exclusions", style = MaterialTheme.typography.bodyMedium)
                Text(
                    "Prevents import lists from adding an artist back.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Switch(
                checked = addImportListExclusion,
                onCheckedChange = { addImportListExclusion = it },
            )
        }

        HorizontalDivider()

        Text("Path mapping", style = MaterialTheme.typography.titleSmall)
        Text(
            "Lidarr and Ferrotune may see the same files under different container paths.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        OutlinedTextField(
            value = pathLidarrPrefix,
            onValueChange = { pathLidarrPrefix = it },
            label = { Text("Lidarr path prefix") },
            placeholder = { Text("/data/media/music") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
        )
        OutlinedTextField(
            value = pathFerrotunePrefix,
            onValueChange = { pathFerrotunePrefix = it },
            label = { Text("Ferrotune path prefix") },
            placeholder = { Text("/data") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
        )
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            OutlinedButton(
                enabled = !busy && status?.configured == true,
                onClick = { viewModel.testMapping(pathLidarrPrefix, pathFerrotunePrefix) },
            ) { Text("Test mapping") }
            mappingResult?.let {
                Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }

        Button(
            enabled = !busy,
            onClick = {
                viewModel.save(
                    enabled = enabled,
                    url = url,
                    apiKey = when {
                        clearKey -> ""
                        apiKey.isBlank() -> null
                        else -> apiKey
                    },
                    pathLidarrPrefix = pathLidarrPrefix,
                    pathFerrotunePrefix = pathFerrotunePrefix,
                    rootFolder = rootFolder,
                    qualityProfileId = qualityProfileId,
                    metadataProfileId = metadataProfileId,
                    monitorNewItems = monitorNewItems,
                    addImportListExclusion = addImportListExclusion,
                )
                apiKey = ""
                clearKey = false
            },
        ) { Text(if (busy) "Saving…" else "Save Lidarr settings") }

        Text(
            "Lidarr imports are picked up by the library watcher when the destination folder is watched; otherwise run a scan after an import.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Text(
            "Server: ${LocalServerUrl.current.orEmpty()}",
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}
