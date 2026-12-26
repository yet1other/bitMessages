package com.yet1other.bit.feature.tab.settings.dialog.qr.mapper

import com.yet1other.bit.feature.tab.settings.dialog.qr.MyQrCodeComponent
import com.yet1other.bit.feature.tab.settings.dialog.qr.store.MyQrCodeStore

internal fun MyQrCodeStore.State.toModel(identity: MyQrCodeComponent.Identity) =
    MyQrCodeComponent.Model(identity = identity, qrText = code?.text, outcome = outcome)
