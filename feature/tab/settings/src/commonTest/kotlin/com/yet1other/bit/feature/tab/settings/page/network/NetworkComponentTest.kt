package com.yet1other.bit.feature.tab.settings.page.network

import com.arkivanov.decompose.DefaultComponentContext
import com.arkivanov.essenty.lifecycle.LifecycleRegistry
import com.arkivanov.essenty.lifecycle.resume
import com.arkivanov.mvikotlin.core.utils.isAssertOnMainThreadEnabled
import com.arkivanov.mvikotlin.main.store.DefaultStoreFactory
import com.yet1other.bit.feature.tab.settings.page.appearance.FakeAppearanceSettings
import com.yet1other.bit.feature.tab.settings.page.network.store.NetworkStoreFactory
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

@OptIn(ExperimentalCoroutinesApi::class)
class NetworkComponentTest {
    private val settings = FakeAppearanceSettings()
    private val outputs = mutableListOf<NetworkComponent.Output>()

    private fun network(): NetworkComponent =
        DefaultNetworkComponentFactory(NetworkStoreFactory(DefaultStoreFactory(), settings))(
            DefaultComponentContext(LifecycleRegistry().apply { resume() }),
        ) { outputs += it }

    @BeforeTest
    fun setUp() {
        isAssertOnMainThreadEnabled = false
        Dispatchers.setMain(UnconfinedTestDispatcher())
    }

    @AfterTest
    fun tearDown() {
        Dispatchers.resetMain()
        isAssertOnMainThreadEnabled = true
    }

    @Test
    fun thePageHasWorkInTheBackgroundAlone() {
        val model = network().model.value

        assertEquals(
            NetworkComponent.Model(bluetoothMesh = null, background = true, fastTransfer = null, battery = null, paired = emptyList()),
            model,
        )
    }

    @Test
    fun theSwitchWritesTheSettingAndFollowsTheNotification() {
        val network = network()

        network.onBackgroundToggled()
        assertFalse(settings.backgroundMesh.value)
        assertFalse(network.model.value.background)
        network.onBackgroundToggled()
        assertTrue(settings.backgroundMesh.value)

        // "Turn off in background" of the mesh notification.
        settings.backgroundMesh.value = false
        assertFalse(network.model.value.background)
    }

    @Test
    fun aChoiceThePhoneCannotStoreGoesBackAndSaysNotSaved() {
        settings.full = true
        val network = network()
        var told = 0
        network.notSaved.onEach { told++ }.launchIn(TestScope(UnconfinedTestDispatcher()))

        network.onBackgroundToggled()

        assertEquals(1, told)
        assertTrue(network.model.value.background)
    }

    @Test
    fun backLeaves() {
        network().onBackClicked()

        assertEquals(listOf<NetworkComponent.Output>(NetworkComponent.Output.Back), outputs)
    }
}
