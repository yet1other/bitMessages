package com.yet1other.bit.database.di

import com.yet1other.bit.database.AppDatabase
import com.yet1other.bit.database.block.BlockDao
import com.yet1other.bit.database.block.DefaultBlockDao
import com.yet1other.bit.database.chat.ChatDao
import com.yet1other.bit.database.chat.ChatDraftDao
import com.yet1other.bit.database.chat.DefaultChatDao
import com.yet1other.bit.database.chat.DefaultChatDraftDao
import com.yet1other.bit.database.driver.DatabaseDriverFactory
import com.yet1other.bit.database.driver.DriverResult
import com.yet1other.bit.database.file.DefaultFileDao
import com.yet1other.bit.database.file.FileDao
import com.yet1other.bit.database.identity.DefaultIdentityDao
import com.yet1other.bit.database.identity.IdentityDao
import com.yet1other.bit.database.live.DefaultLiveDao
import com.yet1other.bit.database.live.LiveDao
import com.yet1other.bit.database.setting.DefaultSettingDao
import com.yet1other.bit.database.setting.SettingDao
import com.yet1other.bit.database.message.DefaultHistoryDao
import com.yet1other.bit.database.message.DefaultMessageDao
import com.yet1other.bit.database.message.HistoryDao
import com.yet1other.bit.database.message.MessageDao
import com.yet1other.bit.database.peer.DefaultPeerDao
import com.yet1other.bit.database.peer.PeerDao
import com.yet1other.bit.database.saved.DefaultSavedDao
import com.yet1other.bit.database.saved.SavedDao
import com.yet1other.bit.database.verify.DefaultVerifyDao
import com.yet1other.bit.database.verify.VerifyDao
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.BindingContainer
import dev.zacsweers.metro.Binds
import dev.zacsweers.metro.ContributesTo
import dev.zacsweers.metro.Provides
import dev.zacsweers.metro.SingleIn

@ContributesTo(AppScope::class)
@BindingContainer
abstract class DatabaseBindings {
    @Binds
    internal abstract val DefaultChatDao.bindChatDao: ChatDao

    @Binds
    internal abstract val DefaultChatDraftDao.bindChatDraftDao: ChatDraftDao

    @Binds
    internal abstract val DefaultMessageDao.bindMessageDao: MessageDao

    @Binds
    internal abstract val DefaultHistoryDao.bindHistoryDao: HistoryDao

    @Binds
    internal abstract val DefaultIdentityDao.bindIdentityDao: IdentityDao

    @Binds
    internal abstract val DefaultSettingDao.bindSettingDao: SettingDao

    @Binds
    internal abstract val DefaultLiveDao.bindLiveDao: LiveDao

    @Binds
    internal abstract val DefaultSavedDao.bindSavedDao: SavedDao

    @Binds
    internal abstract val DefaultPeerDao.bindPeerDao: PeerDao

    @Binds
    internal abstract val DefaultFileDao.bindFileDao: FileDao

    @Binds
    internal abstract val DefaultBlockDao.bindBlockDao: BlockDao

    @Binds
    internal abstract val DefaultVerifyDao.bindVerifyDao: VerifyDao

    companion object {
        /**
         * One database per process; the driver opens the file on first query. While iOS keeps the file closed there is no
         * graph (UnlockGate in shared:logic), so a driver that cannot be created is a programmer error here.
         */
        @SingleIn(AppScope::class)
        @Provides
        fun provideDatabase(driverFactory: DatabaseDriverFactory): AppDatabase =
            when (val result = driverFactory.create(key = null)) {
                is DriverResult.Ok -> AppDatabase(result.driver)
                DriverResult.ProtectedDataUnavailable -> error("database: protected data unavailable")
                is DriverResult.Failed -> throw IllegalStateException("database driver", result.cause)
            }
    }
}

/** The DAOs over one database, for code that runs without the app graph (the simulated mesh in tests). */
class DatabaseDaos(
    val chats: com.yet1other.bit.database.chat.ChatDao,
    val messages: com.yet1other.bit.database.message.MessageDao,
    val identities: com.yet1other.bit.database.identity.IdentityDao,
    val settings: SettingDao,
    val live: LiveDao,
    val saved: SavedDao,
    val peers: PeerDao,
    val history: HistoryDao,
    val drafts: ChatDraftDao,
    val files: FileDao,
    val blocks: BlockDao,
    val verified: VerifyDao,
) {
    companion object {
        fun create(database: AppDatabase, dispatchers: com.yet1other.bit.common.AppDispatchers) = DatabaseDaos(
            chats = DefaultChatDao(database, dispatchers),
            messages = DefaultMessageDao(database, dispatchers),
            identities = DefaultIdentityDao(database, dispatchers),
            settings = DefaultSettingDao(database, dispatchers),
            live = DefaultLiveDao(database, dispatchers),
            saved = DefaultSavedDao(database, dispatchers),
            peers = DefaultPeerDao(database, dispatchers),
            history = DefaultHistoryDao(database, dispatchers),
            drafts = DefaultChatDraftDao(database, dispatchers),
            files = DefaultFileDao(database, dispatchers),
            blocks = DefaultBlockDao(database, dispatchers),
            verified = DefaultVerifyDao(database, dispatchers),
        )
    }
}
