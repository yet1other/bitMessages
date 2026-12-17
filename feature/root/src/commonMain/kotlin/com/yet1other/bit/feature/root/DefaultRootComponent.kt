package com.yet1other.bit.feature.root

import com.arkivanov.decompose.ComponentContext
import com.arkivanov.decompose.router.slot.ChildSlot
import com.arkivanov.decompose.router.slot.SlotNavigation
import com.arkivanov.decompose.router.slot.activate
import com.arkivanov.decompose.router.slot.childSlot
import com.arkivanov.decompose.router.slot.dismiss
import com.arkivanov.decompose.router.stack.ChildStack
import com.arkivanov.decompose.router.stack.StackNavigation
import com.arkivanov.decompose.router.stack.childStack
import com.arkivanov.decompose.router.stack.pop
import com.arkivanov.decompose.router.stack.replaceAll
import com.arkivanov.decompose.value.MutableValue
import com.arkivanov.decompose.value.Value
import com.yet1other.bit.common.decompose.coroutineScope
import com.yet1other.bit.domain.identity.IdentityRepository
import com.yet1other.bit.domain.identity.IdentityState
import com.yet1other.bit.domain.settings.Appearance
import com.yet1other.bit.domain.settings.AppearanceRepository
import com.yet1other.bit.domain.settings.SettingsRepository
import com.yet1other.bit.domain.settings.ThemeMode
import com.yet1other.bit.domain.wipe.WipeService
import com.yet1other.bit.domain.wipe.WipeState
import com.yet1other.bit.feature.onboarding.OnboardingComponent
import com.yet1other.bit.feature.tab.main.tab.TabComponent
import com.yet1other.bit.feature.wipe.WipeComponent
import dev.zacsweers.metro.Inject
import kotlinx.coroutines.launch
import kotlinx.serialization.Serializable

internal class DefaultRootComponent(
    componentContext: ComponentContext,
    private val factories: RootFactories,
    identity: IdentityRepository,
    settings: SettingsRepository,
    appearance: AppearanceRepository,
    wipe: WipeService,
) : RootComponent, ComponentContext by componentContext {

    private val navigation = StackNavigation<Config>()
    private val mutableTheme = MutableValue(ThemeMode.System)
    private val mutableAppearance = MutableValue(Appearance())

    override val stack: Value<ChildStack<*, RootComponent.Child>> = childStack(
        source = navigation,
        serializer = Config.serializer(),
        initialConfiguration = Config.Waiting(blocked = false),
        childFactory = ::child,
    )

    override val theme: Value<ThemeMode> = mutableTheme

    override val appearance: Value<Appearance> = mutableAppearance

    private val wipeNavigation = SlotNavigation<WipeConfig>()

    override val wipeSlot: Value<ChildSlot<*, WipeComponent>> = childSlot(
        source = wipeNavigation,
        serializer = WipeConfig.serializer(),
        key = "wipe",
        // A wipe failed in this process and the activity was made again: C11's error frame, to hold again (architecture §3.7).
        initialConfiguration = { if (wipe.state.value is WipeState.Failed) WipeConfig else null },
        handleBackButton = false,
    ) { _, context -> factories.wipe(context, ::onWipeOutput) }

    override fun openWipe() {
        if (wipeSlot.value.child == null) wipeNavigation.activate(WipeConfig)
    }

    private fun onWipeOutput(output: WipeComponent.Output) {
        when (output) {
            // Wiped: the identity is gone, so the stack is already on its way to C1 (Android restarts first).
            WipeComponent.Output.Close, WipeComponent.Output.Wiped -> wipeNavigation.dismiss()
        }
    }

    override fun onBackClicked() = navigation.pop()

    init {
        val scope = coroutineScope()
        scope.launch { identity.state.collect(::onIdentity) }
        scope.launch { settings.theme.collect { mutableTheme.value = it } }
        scope.launch { appearance.appearance.collect { mutableAppearance.value = it } }
    }

    /** Onboarding until Ready; restored tabs stay as they are. The stack always holds one destination. */
    private fun onIdentity(state: IdentityState) {
        val top = stack.value.active.configuration
        when (state) {
            IdentityState.Loading -> Unit
            IdentityState.NeedsOnboarding -> if (top != Config.Onboarding) navigation.replaceAll(Config.Onboarding)
            is IdentityState.Ready -> if (top != Config.Tab) navigation.replaceAll(Config.Tab)
            IdentityState.Locked, IdentityState.Failed -> navigation.replaceAll(Config.Waiting(blocked = true))
        }
    }

    private fun child(config: Config, context: ComponentContext): RootComponent.Child =
        when (config) {
            is Config.Waiting -> RootComponent.Child.Waiting(config.blocked)
            Config.Onboarding -> RootComponent.Child.Onboarding(factories.onboarding(context))
            Config.Tab -> RootComponent.Child.Tab(factories.tab(context, ::onTabOutput))
        }

    private fun onTabOutput(output: TabComponent.Output) {
        when (output) {
            TabComponent.Output.EmergencyWipe -> openWipe()
        }
    }

    @Serializable
    private data object WipeConfig

    @Serializable
    private sealed interface Config {
        @Serializable
        data class Waiting(val blocked: Boolean) : Config

        @Serializable
        data object Onboarding : Config

        @Serializable
        data object Tab : Config
    }
}

/** The children's factories (Metro wires each). */
@Inject
internal class RootFactories(
    val onboarding: OnboardingComponent.Factory,
    val tab: TabComponent.Factory,
    val wipe: WipeComponent.Factory,
)

@Inject
internal class DefaultRootComponentFactory(
    private val factories: RootFactories,
    private val identity: IdentityRepository,
    private val settings: SettingsRepository,
    private val appearance: AppearanceRepository,
    private val wipe: WipeService,
) : RootComponent.Factory {
    override fun invoke(componentContext: ComponentContext): RootComponent =
        DefaultRootComponent(componentContext, factories, identity, settings, appearance, wipe)
}
