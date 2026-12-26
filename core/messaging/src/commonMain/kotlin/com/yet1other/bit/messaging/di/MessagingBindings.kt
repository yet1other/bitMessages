package com.yet1other.bit.messaging.di

import com.yet1other.bit.common.state.MonotonicClock
import com.yet1other.bit.common.state.RandomBytes
import com.yet1other.bit.common.state.WallClock
import com.yet1other.bit.database.block.BlockDao
import com.yet1other.bit.database.chat.ChatDao
import com.yet1other.bit.database.file.FileDao
import com.yet1other.bit.database.identity.IdentityDao
import com.yet1other.bit.database.message.MessageDao
import com.yet1other.bit.database.peer.PeerDao
import com.yet1other.bit.database.setting.SettingDao
import com.yet1other.bit.database.verify.VerifyDao
import com.yet1other.bit.media.file.FileStore
import com.yet1other.bit.media.space.FreeSpace
import com.yet1other.bit.mesh.MeshRouterFactory
import com.yet1other.bit.messaging.DeliveryProgress
import com.yet1other.bit.messaging.LiveStream
import com.yet1other.bit.messaging.MeshRuntime
import com.yet1other.bit.messaging.Messaging
import com.yet1other.bit.messaging.OutboxControl
import com.yet1other.bit.messaging.PeerBlocks
import com.yet1other.bit.messaging.Verification
import com.yet1other.bit.messaging.runtime.DefaultMessaging
import com.yet1other.bit.protocol.SessionLayerFactory
import com.yet1other.bit.transport.LinkManagerFactory
import com.yet1other.bit.vault.KeyVault
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.BindingContainer
import dev.zacsweers.metro.ContributesTo
import dev.zacsweers.metro.Provides
import dev.zacsweers.metro.SingleIn

/** [SessionLayerFactory] comes from `:core:protocol` (Noise XX in every build since M2). */
@ContributesTo(AppScope::class)
@BindingContainer
object MessagingBindings {
    @SingleIn(AppScope::class)
    @Provides
    fun provideDefaultMessaging(
        vault: KeyVault,
        identities: IdentityDao,
        chats: ChatDao,
        peers: PeerDao,
        messages: MessageDao,
        files: FileDao,
        blocks: BlockDao,
        verified: VerifyDao,
        settings: SettingDao,
        linkManagers: LinkManagerFactory,
        routers: MeshRouterFactory,
        sessions: SessionLayerFactory,
        clock: MonotonicClock,
        wall: WallClock,
        random: RandomBytes,
        space: FreeSpace,
        fileStore: FileStore,
    ): DefaultMessaging = DefaultMessaging(
        vault, identities, chats, peers, messages, files, blocks, verified, settings, linkManagers, routers, sessions, clock, wall, random, hasRoom = space::isEnough,
        fileStore = fileStore,
    )

    @Provides
    fun provideMessaging(messaging: DefaultMessaging): Messaging = messaging

    @Provides
    fun provideOutboxControl(messaging: DefaultMessaging): OutboxControl = messaging

    @Provides
    fun providePeerBlocks(messaging: DefaultMessaging): PeerBlocks = messaging

    @Provides
    fun provideVerification(messaging: DefaultMessaging): Verification = messaging.verification

    @Provides
    fun provideMeshRuntime(messaging: DefaultMessaging): MeshRuntime = messaging

    @Provides
    fun provideDeliveryProgress(messaging: DefaultMessaging): DeliveryProgress = messaging

    @Provides
    fun provideLiveStream(messaging: DefaultMessaging): LiveStream = messaging.live
}
