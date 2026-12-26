package com.yet1other.bit.feature.tab.settings.page.about

import com.arkivanov.decompose.DefaultComponentContext
import com.arkivanov.essenty.lifecycle.LifecycleRegistry
import com.yet1other.bit.domain.settings.AboutInfo
import com.yet1other.bit.domain.settings.LiveHistory
import com.yet1other.bit.domain.settings.SettingsRepository
import com.yet1other.bit.domain.settings.ThemeMode
import kotlinx.coroutines.flow.MutableStateFlow
import kotlin.test.Test
import kotlin.test.assertEquals

class AboutComponentTest {

    private val settings = object : SettingsRepository {
        override val theme = MutableStateFlow(ThemeMode.System)
        override suspend fun setTheme(mode: ThemeMode) = Unit
        override val readReceipts = MutableStateFlow(true)
        override suspend fun setReadReceipts(on: Boolean) = Unit
        override val typingIndicator = MutableStateFlow(true)
        override suspend fun setTypingIndicator(on: Boolean) = Unit
        override val liveHistory = MutableStateFlow(LiveHistory.ClearOnLeave)
        override suspend fun setLiveHistory(history: LiveHistory) = Unit
        override val meshOn = MutableStateFlow(true)
        override suspend fun setMeshOn(on: Boolean) {
            meshOn.value = on
        }
        override val backgroundMesh = MutableStateFlow(true)
        override suspend fun setBackgroundMesh(on: Boolean) {
            backgroundMesh.value = on
        }
        override val about = AboutInfo("1.2.3", 4)
    }

    private val outputs = mutableListOf<AboutComponent.Output>()

    private fun about(): AboutComponent =
        DefaultAboutComponentFactory(settings)(DefaultComponentContext(LifecycleRegistry())) { outputs += it }

    @Test
    fun showsTheVersionsThePrivacyPolicyAndThePublicRepository() {
        val model = about().model.value

        assertEquals("1.2.3", model.version)
        assertEquals(4, model.protocolVersion)
        assertEquals("https://github.com/bitMessages/bitMessages/blob/main/PRIVACY.md", model.privacyPolicyUrl)
        assertEquals("https://github.com/bitMessages/bitMessages", model.sourceCodeUrl)
    }

    @Test
    fun theLicensesRowOpensTheLicensesAndBackLeaves() {
        val about = about()
        assertEquals(true, about.model.value.hasLicenses)

        about.onLicensesClicked()
        about.onBackClicked()

        assertEquals(listOf(AboutComponent.Output.OpenLicenses, AboutComponent.Output.Back), outputs)
    }
}
