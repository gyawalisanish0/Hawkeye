package com.hawkeye.app

import android.app.Application
import android.content.Intent
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.hawkeye.app.ai.ModelManager
import com.hawkeye.app.utils.PermissionHelper
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update

class MainViewModel(private val app: Application) : AndroidViewModel(app) {

    private val modelManager = (app as HawkeyeApplication).modelManager

    val modelState: StateFlow<ModelManager.LoadState> = modelManager.state
        .stateIn(viewModelScope, SharingStarted.Eagerly, ModelManager.LoadState.Idle)

    private val _uiState = MutableStateFlow(UiState())
    val uiState: StateFlow<UiState> = _uiState

    init {
        modelManager.loadModels()
    }

    fun refreshPermissions() {
        _uiState.update {
            it.copy(
                hasAudio = PermissionHelper.hasAudio(app),
                hasOverlay = PermissionHelper.hasOverlay(app),
                hasAccessibility = PermissionHelper.hasAccessibility(app),
                hasNotification = PermissionHelper.hasNotification(app),
            )
        }
    }

    fun setMode(mode: CompanionMode) = _uiState.update { it.copy(mode = mode) }

    fun getHfToken(): String = modelManager.getHfToken()

    fun setHfToken(token: String) = modelManager.setHfToken(token)

    fun startCompanion(projectionCode: Int, projectionData: Intent) {
        if (CompanionService.isRunning) return
        app.startService(
            Intent(app, CompanionService::class.java).apply {
                putExtra(CompanionService.EXTRA_PROJECTION_CODE, projectionCode)
                putExtra(CompanionService.EXTRA_PROJECTION_DATA, projectionData)
            }
        )
        _uiState.update { it.copy(companionActive = true) }
    }

    fun stopCompanion() {
        app.startService(Intent(app, CompanionService::class.java).apply {
            action = CompanionService.ACTION_STOP
        })
        _uiState.update { it.copy(companionActive = false) }
    }

    fun addActivityEntry(entry: ActivityEntry) {
        _uiState.update { state ->
            state.copy(recentActivity = (listOf(entry) + state.recentActivity).take(20))
        }
    }

    data class UiState(
        val companionActive: Boolean = false,
        val mode: CompanionMode = CompanionMode.AUTO,
        val recentActivity: List<ActivityEntry> = emptyList(),
        val hasAudio: Boolean = false,
        val hasOverlay: Boolean = false,
        val hasAccessibility: Boolean = false,
        val hasNotification: Boolean = false,
    ) {
        val allPermissionsGranted get() = hasAudio && hasOverlay && hasAccessibility && hasNotification
    }

    data class ActivityEntry(val command: String, val result: String, val type: EntryType)

    enum class EntryType { ACTION, CODE_RESULT, SUGGESTION, ERROR }
    enum class CompanionMode { AUTO, SUGGEST, ACT }
}
