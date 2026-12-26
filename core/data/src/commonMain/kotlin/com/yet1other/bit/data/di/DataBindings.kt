package com.yet1other.bit.data.di

import com.yet1other.bit.data.chat.DefaultChatDraftRepository
import com.yet1other.bit.data.chat.DefaultChatRepository
import com.yet1other.bit.data.chat.history.DefaultChatHistoryRepository
import com.yet1other.bit.data.identity.DefaultIdentityRepository
import com.yet1other.bit.data.identity.UnlockRetry
import com.yet1other.bit.data.live.DefaultLiveAreaRepository
import com.yet1other.bit.data.live.LiveChat
import com.yet1other.bit.data.live.LiveRecording
import com.yet1other.bit.data.live.LiveSource
import com.yet1other.bit.data.live.MeshLiveSource
import com.yet1other.bit.data.outbox.DefaultOutboxRepository
import com.yet1other.bit.data.peer.DefaultBlockRepository
import com.yet1other.bit.data.peer.DefaultPeerRepository
import com.yet1other.bit.data.peer.DefaultPeopleRepository
import com.yet1other.bit.data.saved.DefaultSavedMessagesRepository
import com.yet1other.bit.data.saved.SavedChat
import com.yet1other.bit.data.saved.SavedRestore
import com.yet1other.bit.data.settings.DefaultAppearanceRepository
import com.yet1other.bit.data.settings.DefaultNotificationSettingsRepository
import com.yet1other.bit.data.settings.DefaultSettingsRepository
import com.yet1other.bit.data.verify.DefaultVerificationRepository
import com.yet1other.bit.domain.chat.ChatDraftRepository
import com.yet1other.bit.domain.chat.ChatHistoryRepository
import com.yet1other.bit.domain.chat.ChatRepository
import com.yet1other.bit.domain.identity.IdentityRepository
import com.yet1other.bit.domain.live.LiveAreaRepository
import com.yet1other.bit.domain.outbox.OutboxRepository
import com.yet1other.bit.domain.peer.BlockRepository
import com.yet1other.bit.domain.peer.PeerRepository
import com.yet1other.bit.domain.peer.PeopleRepository
import com.yet1other.bit.domain.saved.SavedMessagesRepository
import com.yet1other.bit.domain.settings.AppearanceRepository
import com.yet1other.bit.domain.settings.NotificationSettingsRepository
import com.yet1other.bit.domain.settings.SettingsRepository
import com.yet1other.bit.domain.verify.VerificationRepository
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
    internal abstract val DefaultChatHistoryRepository.bindChatHistoryRepository: ChatHistoryRepository

    @Binds
    internal abstract val DefaultChatDraftRepository.bindChatDraftRepository: ChatDraftRepository

    @Binds
    internal abstract val DefaultIdentityRepository.bindIdentityRepository: IdentityRepository

    /** The same single instance as the [IdentityRepository] binding. */
    @Binds
    internal abstract val DefaultIdentityRepository.bindUnlockRetry: UnlockRetry

    @Binds
    internal abstract val DefaultOutboxRepository.bindOutboxRepository: OutboxRepository

    @Binds
    internal abstract val DefaultPeerRepository.bindPeerRepository: PeerRepository

    @Binds
    internal abstract val DefaultBlockRepository.bindBlockRepository: BlockRepository

    @Binds
    internal abstract val DefaultVerificationRepository.bindVerificationRepository: VerificationRepository

    @Binds
    internal abstract val DefaultPeopleRepository.bindPeopleRepository: PeopleRepository

    @Binds
    internal abstract val DefaultSettingsRepository.bindSettingsRepository: SettingsRepository

    @Binds
    internal abstract val DefaultNotificationSettingsRepository.bindNotificationSettingsRepository:
        NotificationSettingsRepository

    @Binds
    internal abstract val DefaultAppearanceRepository.bindAppearanceRepository: AppearanceRepository

    @Binds
    internal abstract val DefaultLiveAreaRepository.bindLiveAreaRepository: LiveAreaRepository

    /** The same single instance as the [LiveAreaRepository] binding. */
    @Binds
    internal abstract val DefaultLiveAreaRepository.bindLiveRecording: LiveRecording

    /** What the chat repository sees of the Live area. */
    @Binds
    internal abstract val DefaultLiveAreaRepository.bindLiveChat: LiveChat

    @Binds
    internal abstract val MeshLiveSource.bindLiveSource: LiveSource

    @Binds
    internal abstract val DefaultSavedMessagesRepository.bindSavedMessagesRepository: SavedMessagesRepository

    @Binds
    internal abstract val DefaultSavedMessagesRepository.bindSavedRestore: SavedRestore

    /** What the chat repository sees of Saved messages. The class keeps no state, so its bindings need no shared instance. */
    @Binds
    internal abstract val DefaultSavedMessagesRepository.bindSavedChat: SavedChat
}
