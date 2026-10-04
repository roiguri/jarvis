package com.jarvis.app.ui.settings

import com.jarvis.app.data.theme.ThemeChoice
import com.jarvis.app.data.theme.ThemePreferenceStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class SettingsViewModelTest {

    @Before
    fun setUp() = Dispatchers.setMain(UnconfinedTestDispatcher())

    @After
    fun tearDown() = Dispatchers.resetMain()

    private class FakeThemeStore(initial: ThemeChoice) : ThemePreferenceStore {
        private val state = MutableStateFlow(initial)
        override val choice: Flow<ThemeChoice> = state
        override suspend fun set(choice: ThemeChoice) {
            state.value = choice
        }
    }

    @Test
    fun `shows the stored choice`() = runTest {
        val vm = SettingsViewModel(FakeThemeStore(ThemeChoice.Dark))

        assertEquals(ThemeChoice.Dark, vm.theme.value)
    }

    @Test
    fun `each of the three choices is stored and then shown`() = runTest {
        val store = FakeThemeStore(ThemeChoice.System)
        val vm = SettingsViewModel(store)

        ThemeChoice.entries.reversed().forEach { choice ->
            vm.selectTheme(choice)

            assertEquals(choice, vm.theme.value)
        }
    }

    @Test
    fun `no tile is selected before the store has answered`() = runTest {
        val never = object : ThemePreferenceStore {
            override val choice: Flow<ThemeChoice> = kotlinx.coroutines.flow.emptyFlow()
            override suspend fun set(choice: ThemeChoice) = Unit
        }

        assertNull(SettingsViewModel(never).theme.value)
    }
}
