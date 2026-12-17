package com.yet1other.bit.data.di

import com.yet1other.bit.data.chat.DefaultChatRepository
import com.yet1other.bit.data.identity.DefaultIdentityRepository
import com.yet1other.bit.data.live.DefaultLiveRepository
import com.yet1other.bit.data.live.LiveRecording
import com.yet1other.bit.data.live.LiveSource
import com.yet1other.bit.data.live.MeshLiveSource
import com.yet1other.bit.data.saved.DefaultSavedMessagesRepository
import com.yet1other.bit.data.saved.SavedRestore
import com.yet1other.bit.data.settings.DefaultAppearanceRepository
import com.yet1other.bit.data.settings.DefaultSettingsRepository
import com.yet1other.bit.domain.chat.ChatRepository
import com.yet1other.bit.domain.identity.IdentityRepository
import com.yet1other.bit.domain.live.LiveRepository
import com.yet1other.bit.domain.saved.SavedMessagesRepository
import com.yet1other.bit.domain.settings.AppearanceRepository
import com.yet1other.bit.domain.settings.SettingsRepository
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.BindingContainer
import dev.zacsweers.metro.Binds
import dev.zacsweers.metro.ContributesTo

@ContributesTo(AppScope::class)
@BindingContainer
abstract class DataBindings {
    @Binds
    internal abstract val DefaultChatRepository.bindChatRepository: ChatRepository

    @Binds
    internal abstract val DefaultIdentityRepository.bindIdentityRepository: IdentityRepository

    @Binds
    internal abstract val DefaultSettingsRepository.bindSettingsRepository: SettingsRepository

    @Binds
    internal abstract val DefaultAppearanceRepository.bindAppearanceRepository: AppearanceRepository

    @Binds
    internal abstract val DefaultLiveRepository.bindLiveRepository: LiveRepository

    /** The same single instance as the [LiveRepository] binding. */
    @Binds
    internal abstract val DefaultLiveRepository.bindLiveRecording: LiveRecording

    @Binds
    internal abstract val MeshLiveSource.bindLiveSource: LiveSource

    @Binds
    internal abstract val DefaultSavedMessagesRepository.bindSavedMessagesRepository: SavedMessagesRepository

    @Binds
    internal abstract val DefaultSavedMessagesRepository.bindSavedRestore: SavedRestore
}
