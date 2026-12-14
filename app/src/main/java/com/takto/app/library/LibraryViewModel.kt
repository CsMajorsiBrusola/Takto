package com.takto.app.library

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.takto.app.TaktoApplication
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

internal data class LibraryState(
    val tracks: List<Track> = emptyList(),
    val hasPermission: Boolean = false,
    val isLoading: Boolean = false,
    val hasError: Boolean = false,
)

internal class LibraryViewModel(application: Application) : AndroidViewModel(application) {
    private val library = (application as TaktoApplication).libraryRepository
    private val mutableState = MutableStateFlow(LibraryState())
    val state = mutableState.asStateFlow()
    private var observation: Job? = null
    private var refreshJob: Job? = null

    fun refresh(hasPermission: Boolean, force: Boolean = true) {
        if (!hasPermission) {
            observation?.cancel()
            refreshJob?.cancel()
            mutableState.value = LibraryState()
            return
        }
        if (refreshJob?.isActive == true) return

        mutableState.update { it.copy(hasPermission = true, isLoading = true, hasError = false) }
        if (observation?.isActive != true) {
            observation = viewModelScope.launch {
                library.tracks
                    .catch { mutableState.update { it.copy(hasError = true) } }
                    .collect { tracks -> mutableState.update { it.copy(tracks = tracks) } }
            }
        }
        refreshJob = viewModelScope.launch {
            try {
                library.refresh(force)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: RuntimeException) {
                mutableState.update { it.copy(hasError = true) }
            } finally {
                if (isActive) mutableState.update { it.copy(isLoading = false) }
            }
        }
    }
}
