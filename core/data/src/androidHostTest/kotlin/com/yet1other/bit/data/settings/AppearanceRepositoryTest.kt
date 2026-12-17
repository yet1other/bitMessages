package com.yet1other.bit.data.settings

import com.yet1other.bit.database.setting.SettingDao
import com.yet1other.bit.domain.settings.Appearance
import com.yet1other.bit.domain.settings.ChatBackground
import com.yet1other.bit.domain.settings.ColorPalette
import com.yet1other.bit.domain.settings.MessageTextSize
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals

/** Appearance is five plain `setting` rows; a missing or unknown value reads as the default. */
class AppearanceRepositoryTest {
    private val values = MutableStateFlow(emptyMap<String, String>())
    private val settingDao = object : SettingDao {
        override fun value(key: String): Flow<String?> = values.map { it[key] }
        override suspend fun put(key: String, value: String) {
            values.value += key to value
        }
    }
    private val repository = DefaultAppearanceRepository(settingDao)

    @Test
    fun noRowsReadAsTheDefaults() = runTest {
        assertEquals(Appearance(), repository.appearance.first())
    }

    @Test
    fun eachChoiceIsStoredAndReadBack() = runTest {
        repository.setPalette(ColorPalette.Teal)
        repository.setWallpaperColors(true)
        repository.setPureBlack(true)
        repository.setMessageTextSize(MessageTextSize.Larger)
        repository.setChatBackground(ChatBackground.Doodles)

        assertEquals(
            Appearance(
                palette = ColorPalette.Teal,
                wallpaperColors = true,
                pureBlack = true,
                messageTextSize = MessageTextSize.Larger,
                chatBackground = ChatBackground.Doodles,
            ),
            repository.appearance.first(),
        )
        assertEquals("teal", values.value["palette"])
        assertEquals("on", values.value["pure_black"])
        assertEquals("larger", values.value["message_text_size"])
        assertEquals("doodles", values.value["chat_background"])

        repository.setPureBlack(false)
        repository.setWallpaperColors(false)
        assertEquals("off", values.value["pure_black"])
        assertEquals(false, repository.appearance.first().wallpaperColors)
    }

    @Test
    fun valuesFromANewerVersionReadAsTheDefaults() = runTest {
        settingDao.put("palette", "sunset")
        settingDao.put("message_text_size", "huge")
        settingDao.put("chat_background", "stars")
        settingDao.put("pure_black", "maybe")

        assertEquals(Appearance(), repository.appearance.first())
    }
}
