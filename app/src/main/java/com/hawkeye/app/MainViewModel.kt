package com.hawkeye.app

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.hawkeye.app.ai.ModelManager
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update

class MainViewModel(app: Application) : AndroidViewModel(app) {

    private val modelManager = (app as HawkeyeApplication).modelManager

    val modelState: StateFlow<ModelManager.LoadState> = modelManager.state
        .stateIn(viewModelScope, SharingStarted.Eagerly, ModelManager.LoadState.Idle)

    private val _uiState = MutableStateFlow(UiState())
    val uiState: StateFlow<UiState> = _uiState

    init {
        modelManager.loadModels()
    }

    fun setCompanionActive(active: Boolean) {
        _uiState.update { it.copy(companionActive = active) }
    }

    fun setMode(mode: CompanionMode) {
        _uiState.update { it.copy(mode = mode) }
    }

    fun addActivityEntry(entry: ActivityEntry) {
        _uiState.update { state ->
            state.copy(
                recentActivity = (listOf(entry) + state.recentActivity).take(MAX_ACTIVITY)
            )
        }
    }

    data class UiState(
        val companionActive: Boolean = false,
        val mode: CompanionMode = CompanionMode.AUTO,
        val recentActivity: List<ActivityEntry> = emptyList()
    )

    data class ActivityEntry(
        val command: String,
        val result: String,
        val type: EntryType
    )

    enum class EntryType { ACTION, CODE_RESULT, SUGGESTION, ERROR }

    enum class CompanionMode { AUTO, SUGGEST, ACT }

    companion object {
        private const val MAX_ACTIVITY = 20
    }
}
