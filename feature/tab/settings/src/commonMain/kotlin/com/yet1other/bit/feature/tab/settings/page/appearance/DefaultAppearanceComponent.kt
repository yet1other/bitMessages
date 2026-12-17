package com.yet1other.bit.feature.tab.settings.page.appearance

import com.arkivanov.decompose.ComponentContext
import com.arkivanov.decompose.value.Value
import com.arkivanov.decompose.value.operator.map
import com.arkivanov.mvikotlin.core.instancekeeper.getStore
import com.yet1other.bit.common.decompose.asValue
import com.yet1other.bit.domain.settings.ChatBackground
import com.yet1other.bit.domain.settings.ColorPalette
import com.yet1other.bit.domain.settings.MessageTextSize
import com.yet1other.bit.domain.settings.ThemeMode
import com.yet1other.bit.feature.tab.settings.page.appearance.AppearanceComponent.Output
import com.yet1other.bit.feature.tab.settings.page.appearance.mapper.toModel
import com.yet1other.bit.feature.tab.settings.page.appearance.store.AppearanceStore.Intent
import com.yet1other.bit.feature.tab.settings.page.appearance.store.AppearanceStoreFactory
import dev.zacsweers.metro.Inject

internal class DefaultAppearanceComponent(
    componentContext: ComponentContext,
    storeFactory: AppearanceStoreFactory,
    private val onOutput: (Output) -> Unit,
) : AppearanceComponent, ComponentContext by componentContext {

    private val store = instanceKeeper.getStore { storeFactory.create() }

    override val model: Value<AppearanceComponent.Model> = store.asValue().map { it.toModel() }

    override fun onThemeSelected(mode: ThemeMode) = store.accept(Intent.SelectTheme(mode))

    override fun onPureBlackToggled(on: Boolean) = store.accept(Intent.SetPureBlack(on))

    override fun onWallpaperColorsToggled(on: Boolean) = store.accept(Intent.SetWallpaperColors(on))

    override fun onPaletteSelected(palette: ColorPalette) = store.accept(Intent.SelectPalette(palette))

    override fun onTextSizeSelected(size: MessageTextSize) = store.accept(Intent.SelectTextSize(size))

    override fun onBackgroundSelected(background: ChatBackground) = store.accept(Intent.SelectBackground(background))

    override fun onMoreBackgroundsClicked() = onOutput(Output.OpenBackgrounds)

    override fun onBackClicked() = onOutput(Output.Back)
}

@Inject
internal class DefaultAppearanceComponentFactory(
    private val storeFactory: AppearanceStoreFactory,
) : AppearanceComponent.Factory {
    override fun invoke(componentContext: ComponentContext, onOutput: (Output) -> Unit): AppearanceComponent =
        DefaultAppearanceComponent(componentContext, storeFactory, onOutput)
}
