package com.yet1other.bit.feature.root

import com.arkivanov.decompose.ComponentContext
import com.arkivanov.decompose.router.slot.ChildSlot
import com.arkivanov.decompose.router.stack.ChildStack
import com.arkivanov.decompose.value.Value
import com.arkivanov.essenty.backhandler.BackHandlerOwner
import com.yet1other.bit.domain.settings.Appearance
import com.yet1other.bit.domain.settings.ThemeMode
import com.yet1other.bit.feature.onboarding.OnboardingComponent
import com.yet1other.bit.feature.tab.main.tab.TabComponent
import com.yet1other.bit.feature.wipe.WipeComponent

/**
 * The app's root. It follows the identity: onboarding (C1) until the identity is Ready, then the tabs, which
 * own everything after onboarding (chats, settings and their subpages). C11 Emergency wipe opens in [wipeSlot] over
 * whatever the stack shows: from Settings, from the app shortcut / quick action ([openWipe]), and when the
 * root is made again in a process whose wipe has failed (architecture §3.7). A launch whose resumed wipe fails has no
 * root: `LaunchComponent` shows C11 alone.
 */
interface RootComponent : BackHandlerOwner {
    val stack: Value<ChildStack<*, Child>>

    /** C20 Appearance: System, Light or Dark. */
    val theme: Value<ThemeMode>

    /** C20 Appearance: palette, wallpaper colours, pure black, message text size and chat background. */
    val appearance: Value<Appearance>

    fun onBackClicked()

    /** C11 over the stack, or nothing. */
    val wipeSlot: Value<ChildSlot<*, WipeComponent>>

    /** Opens C11 (Settings > Emergency wipe, the Android app shortcut, the iOS quick action). */
    fun openWipe()

    sealed class Child {
        /** Before the identity is known; [blocked] when the keys cannot be read (locked phone) or failed. */
        data class Waiting(val blocked: Boolean) : Child()
        class Onboarding(val component: OnboardingComponent) : Child()
        class Tab(val component: TabComponent) : Child()
    }

    fun interface Factory {
        operator fun invoke(componentContext: ComponentContext): RootComponent
    }
}
