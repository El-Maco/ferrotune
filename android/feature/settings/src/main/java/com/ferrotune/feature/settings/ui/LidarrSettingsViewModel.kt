package com.ferrotune.feature.settings.ui

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.ferrotune.core.actions.LidarrRepository
import com.ferrotune.core.actions.UserMessages
import com.ferrotune.core.network.generated.LidarrProfilesResponse
import com.ferrotune.core.network.generated.LidarrStatusResponse
import com.ferrotune.core.network.generated.LidarrTestMappingRequest
import com.ferrotune.core.network.generated.LidarrTestMappingResponse
import com.ferrotune.core.network.generated.LidarrTestRequest
import com.ferrotune.core.network.generated.LidarrTestResponse
import com.ferrotune.core.network.generated.UpdateLidarrConfigRequest
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

@HiltViewModel
class LidarrSettingsViewModel @Inject constructor(
    private val repository: LidarrRepository,
    private val messages: UserMessages,
) : ViewModel() {

    private val _status = MutableStateFlow<LidarrStatusResponse?>(null)
    val status: StateFlow<LidarrStatusResponse?> = _status.asStateFlow()

    private val _profiles = MutableStateFlow<LidarrProfilesResponse?>(null)
    val profiles: StateFlow<LidarrProfilesResponse?> = _profiles.asStateFlow()

    private val _busy = MutableStateFlow(false)
    val busy: StateFlow<Boolean> = _busy.asStateFlow()

    private val _testResult = MutableStateFlow<String?>(null)
    val testResult: StateFlow<String?> = _testResult.asStateFlow()

    private val _mappingResult = MutableStateFlow<String?>(null)
    val mappingResult: StateFlow<String?> = _mappingResult.asStateFlow()

    init {
        refresh()
    }

    fun refresh() {
        viewModelScope.launch {
            _busy.value = true
            val status = runCatching { repository.status(force = true) }.getOrNull()
            _status.value = status
            if (status?.configured == true) {
                _profiles.value = runCatching { repository.profiles() }.getOrNull()
            }
            _busy.value = false
        }
    }

    fun save(
        enabled: Boolean,
        url: String,
        apiKey: String?,
        pathLidarrPrefix: String,
        pathFerrotunePrefix: String,
        rootFolder: String,
        qualityProfileId: Long,
        metadataProfileId: Long,
        monitorNewItems: String,
        addImportListExclusion: Boolean,
    ) {
        viewModelScope.launch {
            _busy.value = true
            runCatching {
                repository.updateConfig(
                    UpdateLidarrConfigRequest(
                        enabled = enabled,
                        url = url.trim(),
                        apiKey = apiKey?.trim(),
                        pathLidarrPrefix = pathLidarrPrefix.trim(),
                        pathFerrotunePrefix = pathFerrotunePrefix.trim(),
                        rootFolder = rootFolder.trim(),
                        qualityProfileId = qualityProfileId,
                        metadataProfileId = metadataProfileId,
                        monitorNewItems = monitorNewItems,
                        addImportListExclusion = addImportListExclusion,
                    ),
                )
            }.onSuccess { status ->
                _status.value = status
                messages.show("Lidarr settings saved")
                if (status.configured) {
                    _profiles.value = runCatching { repository.profiles() }.getOrNull()
                }
            }.onFailure { messages.failure("Couldn't save Lidarr settings", it) }
            _busy.value = false
        }
    }

    fun test(url: String, apiKey: String) {
        viewModelScope.launch {
            _busy.value = true
            _testResult.value = runCatching {
                repository.test(
                    LidarrTestRequest(
                        url = url.trim(),
                        apiKey = apiKey.trim().ifEmpty { null },
                    ),
                )
            }.fold(
                onSuccess = { result: LidarrTestResponse ->
                    if (result.ok) {
                        "Connected to Lidarr ${result.version.orEmpty()}".trim()
                    } else {
                        result.error ?: "Could not reach Lidarr"
                    }
                },
                onFailure = { it.message ?: "Could not reach Lidarr" },
            )
            _busy.value = false
        }
    }

    fun testMapping(pathLidarrPrefix: String, pathFerrotunePrefix: String) {
        viewModelScope.launch {
            _busy.value = true
            _mappingResult.value = runCatching {
                repository.testMapping(
                    LidarrTestMappingRequest(
                        pathLidarrPrefix = pathLidarrPrefix.trim(),
                        pathFerrotunePrefix = pathFerrotunePrefix.trim(),
                    ),
                )
            }.fold(
                onSuccess = { result: LidarrTestMappingResponse ->
                    if (result.sampled == 0L) {
                        "No Lidarr track files to sample yet."
                    } else {
                        "${result.matched} of ${result.sampled} sampled Lidarr files match songs in your library."
                    }
                },
                onFailure = { it.message ?: "Could not test path mapping" },
            )
            _busy.value = false
        }
    }
}
