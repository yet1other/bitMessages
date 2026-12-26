package com.yet1other.bit.data.settings

import com.yet1other.bit.database.message.MessageDao
import com.yet1other.bit.database.setting.SettingDao
import com.yet1other.bit.domain.settings.AppVersion
import com.yet1other.bit.domain.settings.LiveHistory
import java.lang.reflect.Proxy
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * Read receipts off: a chat read while they were on does not tell the peer later. The Live area history reads the row
 * that core:data wrote before the setting reached the domain.
 */
class SettingsRepositoryTest {
    private val values = MutableStateFlow(emptyMap<String, String>())
    private val settingDao = object : SettingDao {
        override fun value(key: String): Flow<String?> = values.map { it[key] }
        override suspend fun put(key: String, value: String) {
            values.value += key to value
        }
    }
    private val messageCalls = mutableListOf<String>()
    private val messageDao = Proxy.newProxyInstance(MessageDao::class.java.classLoader, arrayOf(MessageDao::class.java)) { _, method, args ->
        messageCalls += method.name
        // One transaction with the setting.
        if (method.name == "dropOwedReadMarks") values.value += args[0] as String to args[1] as String
        Unit
    } as MessageDao

    private val repository = DefaultSettingsRepository(settingDao, messageDao, AppVersion("1.0"))

    @Test
    fun readReceiptsOffDropsTheOwedReadMarks() = runTest {
        assertTrue(repository.readReceipts.first())

        repository.setReadReceipts(false)
        assertFalse(repository.readReceipts.first())
        assertEquals(listOf("dropOwedReadMarks"), messageCalls)

        repository.setReadReceipts(true)
        assertTrue(repository.readReceipts.first())
        assertEquals(listOf("dropOwedReadMarks"), messageCalls, "turning them on owes nothing new")
    }

    @Test
    fun theLiveAreaHistoryReadsTheValuesStoredBeforeItWasASetting() = runTest {
        assertEquals(LiveHistory.ClearOnLeave, repository.liveHistory.first(), "no row: the default")

        settingDao.put("live_history", "one_day")
        assertEquals(LiveHistory.OneDay, repository.liveHistory.first())

        settingDao.put("live_history", "clear_on_leave")
        assertEquals(LiveHistory.ClearOnLeave, repository.liveHistory.first())

        settingDao.put("live_history", "a value from a newer version")
        assertEquals(LiveHistory.ClearOnLeave, repository.liveHistory.first())
    }

    @Test
    fun choosingALiveAreaHistoryWritesTheSameRowAndDeletesNothing() = runTest {
        repository.setLiveHistory(LiveHistory.OneDay)
        assertEquals("one_day", values.value["live_history"])

        repository.setLiveHistory(LiveHistory.ClearOnLeave)
        assertEquals("clear_on_leave", values.value["live_history"])
        assertEquals(emptyList(), messageCalls, "switching touches no messages")
    }

    @Test
    fun theMeshIsOnUntilTurnedOffAndOffIsStored() = runTest {
        assertTrue(repository.meshOn.first(), "no row: on")

        repository.setMeshOn(false)
        assertEquals("off", values.value["mesh"])
        assertFalse(repository.meshOn.first())
        assertFalse(DefaultSettingsRepository(settingDao, messageDao, AppVersion("1.0")).meshOn.first(), "read again after a restart")

        repository.setMeshOn(true)
        assertTrue(repository.meshOn.first())
        assertEquals(emptyList(), messageCalls, "the mesh setting deletes nothing")
    }

    @Test
    fun theMeshWorksInTheBackgroundUntilThatIsTurnedOff() = runTest {
        assertTrue(repository.backgroundMesh.first(), "no row: on")

        repository.setBackgroundMesh(false)
        assertEquals("off", values.value["background_mesh"])
        assertFalse(repository.backgroundMesh.first())
        assertTrue(repository.meshOn.first(), "a setting of its own")
        assertFalse(DefaultSettingsRepository(settingDao, messageDao, AppVersion("1.0")).backgroundMesh.first(), "read again after a restart")

        repository.setBackgroundMesh(true)
        assertTrue(repository.backgroundMesh.first())
    }
}
