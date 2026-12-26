package com.yet1other.bit.feature.tab.main.tab

import com.arkivanov.decompose.ComponentContext
import com.arkivanov.decompose.router.panels.ChildPanelsMode
import com.arkivanov.decompose.router.stack.ChildStack
import com.arkivanov.decompose.router.stack.StackNavigation
import com.arkivanov.decompose.router.stack.childStack
import com.arkivanov.decompose.value.Value
import com.arkivanov.decompose.value.operator.map
import com.arkivanov.mvikotlin.core.instancekeeper.getStore
import com.yet1other.bit.common.decompose.asValue
import com.yet1other.bit.domain.chat.ChatId
import com.yet1other.bit.feature.tab.main.panel.chats.ChatsPanelComponent
import com.yet1other.bit.feature.tab.main.panel.people.PeoplePanelComponent
import com.yet1other.bit.feature.tab.main.panel.settings.SettingsPanelComponent
import com.yet1other.bit.feature.tab.main.search.SearchComponent
import com.yet1other.bit.feature.tab.main.tab.TabComponent.MainChild
import com.yet1other.bit.feature.tab.main.tab.store.TabStoreFactory
import com.yet1other.bit.feature.tab.outbox.OutboxComponent
import dev.zacsweers.metro.Inject
import kotlinx.serialization.Serializable

internal class DefaultTabComponent(
    componentContext: ComponentContext,
    startChat: ChatId?,
    storeFactory: TabStoreFactory,
    private val factories: TabFactories,
    private val onOutput: (TabComponent.Output) -> Unit,
) : TabComponent, ComponentContext by componentContext {

    private val store = instanceKeeper.getStore { storeFactory.create() }
    private val navigation = StackNavigation<Config>()

    /** The last mode the UI set; a tab created later starts with it. */
    private var panelsMode = ChildPanelsMode.SINGLE

    override val childStack: Value<ChildStack<*, MainChild>> = childStack(
        source = navigation,
        serializer = Config.serializer(),
        initialConfiguration = Config.Chats(startChat?.value),
        handleBackButton = true,
        childFactory = ::child,
    )

    override val barSearch: Value<TabComponent.BarSearch> =
        childStack.map { TabComponent.BarSearch(it.active.instance.search) }

    override val model: Value<TabComponent.Model> = store.asValue().map { TabComponent.Model(outboxFailed = it.outboxFailed) }

    private fun child(config: Config, context: ComponentContext): MainChild =
        when (config) {
            is Config.Chats -> MainChild.ChatsChild(factories.chats(context, config.startChatId?.let(::ChatId)))
            Config.People -> MainChild.PeopleChild(factories.people(context, ::onPeopleOutput))
            Config.Outbox -> MainChild.OutboxChild(factories.outbox(context))
            Config.Settings -> MainChild.SettingsChild(factories.settings(context, ::onSettingsOutput))
        }.also { it.setPanelsMode(panelsMode) }

    private fun onSettingsOutput(output: SettingsPanelComponent.Output) {
        when (output) {
            SettingsPanelComponent.Output.EmergencyWipe -> onOutput(TabComponent.Output.EmergencyWipe)
            is SettingsPanelComponent.Output.OpenChat -> openChat(output.chat)
        }
    }

    private fun onPeopleOutput(output: PeoplePanelComponent.Output) {
        when (output) {
            is PeoplePanelComponent.Output.OpenChat -> openChat(output.chat)
        }
    }

    override fun openChats() = open(Config.Chats())

    override fun openPeople() = open(Config.People)

    override fun openOutbox() = open(Config.Outbox)

    override fun openSettings() = open(Config.Settings)

    /**
     * Leaving a tab closes its search first (N3 v3), so it is closed when the tab comes back. A tab that exists comes to
     * the front with its own configuration, the chat it started on included: Decompose's bringToFront would make it anew.
     */
    private fun open(config: Config, onComplete: () -> Unit = {}) {
        val active = childStack.value.active
        if (active.configuration::class != config::class) active.instance.search?.onCloseClicked()
        navigation.navigate({ stack ->
            val existing = stack.find { it::class == config::class }
            if (existing == null) stack + config else stack - existing + existing
        }) { _, _ -> onComplete() }
    }

    override fun openChat(id: ChatId) {
        open(Config.Chats()) {
            childStack.value.items
                .firstNotNullOfOrNull { it.instance as? MainChild.ChatsChild }
                ?.component
                ?.openChat(id)
        }
    }

    override fun setPanelsMode(mode: ChildPanelsMode) {
        panelsMode = mode
        childStack.value.items.forEach { it.instance.setPanelsMode(mode) }
    }

    private val MainChild.search: SearchComponent?
        get() = when (this) {
            is MainChild.ChatsChild -> component.search
            is MainChild.PeopleChild -> component.search
            is MainChild.SettingsChild, is MainChild.OutboxChild -> null
        }

    private fun MainChild.setPanelsMode(mode: ChildPanelsMode) =
        when (this) {
            is MainChild.ChatsChild -> component.setMode(mode)
            is MainChild.PeopleChild -> component.setMode(mode)
            is MainChild.SettingsChild -> component.setMode(mode)
            is MainChild.OutboxChild -> Unit
        }

    @Serializable
    private sealed interface Config {
        /** [startChatId]: the chat open when the tab is made. Null in a state saved before 2026-12-23. */
        @Serializable
        data class Chats(val startChatId: Long? = null) : Config

        @Serializable
        data object People : Config

        @Serializable
        data object Outbox : Config

        @Serializable
        data object Settings : Config
    }
}

/** The tabs' factories (Metro wires each). */
@Inject
internal class TabFactories(
    val chats: ChatsPanelComponent.Factory,
    val people: PeoplePanelComponent.Factory,
    val outbox: OutboxComponent.Factory,
    val settings: SettingsPanelComponent.Factory,
)

@Inject
internal class DefaultTabComponentFactory(
    private val storeFactory: TabStoreFactory,
    private val factories: TabFactories,
) : TabComponent.Factory {
    override fun invoke(
        componentContext: ComponentContext,
        startChat: ChatId?,
        onOutput: (TabComponent.Output) -> Unit,
    ): TabComponent = DefaultTabComponent(componentContext, startChat, storeFactory, factories, onOutput)
}
