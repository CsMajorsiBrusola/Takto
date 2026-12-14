package com.takto.app.library

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

internal data class LibraryState(
    val tracks: List<Track> = emptyList(),
    val hasPermission: Boolean = false,
    val isLoading: Boolean = false,
    val hasError: Boolean = false,
)

internal class LibraryViewModel(application: Application) : AndroidViewModel(application) {
    private val library = LocalAudioLibrary(application.contentResolver)
    private val mutableState = MutableStateFlow(LibraryState())
    val state = mutableState.asStateFlow()

    fun refresh(hasPermission: Boolean) {
        val previous = state.value
        if (previous.isLoading) return
        if (!hasPermission) {
            mutableState.value = LibraryState()
            return
        }

        mutableState.value = previous.copy(hasPermission = true, isLoading = true, hasError = false)
        viewModelScope.launch {
            mutableState.value = try {
                LibraryState(tracks = library.load(), hasPermission = true)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: SecurityException) {
                LibraryState()
            } catch (_: RuntimeException) {
                previous.copy(hasPermission = true, hasError = true)
            }
        }
    }
}
