package com.yet1other.bit.feature.tab.settings.list.mapper

import com.yet1other.bit.domain.peer.avatarInitial
import com.yet1other.bit.domain.settings.AboutInfo
import com.yet1other.bit.feature.tab.settings.dialog.qr.MyQrCodeComponent
import com.yet1other.bit.feature.tab.settings.list.SettingsComponent
import com.yet1other.bit.feature.tab.settings.list.store.SettingsStore

/**
 * Only the rows whose dialog or page exists (Privacy, Notifications, Chats and media, Appearance, About); no status yet.
 */
internal fun SettingsStore.State.toModel(about: AboutInfo, controlsLockScreenText: Boolean) = SettingsComponent.Model(
    nickname = identity?.nickname.orEmpty(),
    initial = avatarInitial(identity?.nickname.orEmpty()),
    avatar = identity?.avatar,
    fingerprint = identity?.keys?.fingerprint.orEmpty(),
    fingerprintOpen = fingerprintOpen,
    status = null,
    canShowMyQrCode = identity != null,
    rows = listOf(
        // Verification comes with M5.
        SettingsComponent.Row.Privacy(readReceipts = readReceipts, blocked = blocked, verified = 0),
        // Groups (M6) and reactions do not notify yet.
        SettingsComponent.Row.Notifications(
            messages = notifyMessages && notificationsAllowed,
            groups = false,
            reactions = false,
            textOnLockScreen = textOnLockScreen.takeIf { controlsLockScreenText },
        ),
        // Group history comes with groups (M6), the Outbox period with M4.
        SettingsComponent.Row.ChatsAndMedia(groupHistory = null, outboxPeriod = null, liveHistory = liveHistory),
        SettingsComponent.Row.Appearance(theme),
        SettingsComponent.Row.About(about.version),
    ),
    canEmergencyWipe = true,
)

internal fun SettingsStore.State.toQrModel() = MyQrCodeComponent.Model(
    nickname = identity?.nickname.orEmpty(),
    initial = avatarInitial(identity?.nickname.orEmpty()),
    avatar = identity?.avatar,
    fingerprint = identity?.keys?.fingerprint.orEmpty(),
    qrText = identity?.keys?.qrText.orEmpty(),
)
