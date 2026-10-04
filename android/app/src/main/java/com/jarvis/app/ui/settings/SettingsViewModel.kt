package com.jarvis.app.ui.settings

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.jarvis.app.data.theme.ThemeChoice
import com.jarvis.app.data.theme.ThemePreferenceStore
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

/**
 * The Settings screen's state: the stored theme choice, and the one way to change it.
 *
 * The choice is read straight from the store rather than held here, so what the tiles show is
 * what is persisted — a write that failed leaves the old tile selected instead of a lie.
 */
class SettingsViewModel(private val themeStore: ThemePreferenceStore) : ViewModel() {

    /** `null` only until the store has answered, so no tile is drawn selected on a guess. */
    val theme: StateFlow<ThemeChoice?> =
        themeStore.choice.stateIn(viewModelScope, SharingStarted.Eagerly, null)

    fun selectTheme(choice: ThemeChoice) {
        viewModelScope.launch { themeStore.set(choice) }
    }

    companion object {
        fun factory(themeStore: ThemePreferenceStore) = viewModelFactory {
            initializer { SettingsViewModel(themeStore) }
        }
    }
}
