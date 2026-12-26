package com.yet1other.bit.feature.tab.settings.dialog.qr.store

import com.arkivanov.mvikotlin.core.store.Store
import com.yet1other.bit.domain.verify.MyCode
import com.yet1other.bit.feature.tab.settings.dialog.qr.MyQrCodeComponent.Outcome

internal interface MyQrCodeStore : Store<MyQrCodeStore.Intent, MyQrCodeStore.State, Nothing> {

    sealed interface Intent {
        data object ShowCode : Intent

        /** The user answered the question of somebody who scanned the code, or blocked them then. */
        data class OutcomeChanged(val outcome: Outcome) : Intent

        /** Whether the screen under the dialog is there; not so behind another tab. */
        data class Started(val started: Boolean) : Intent
    }

    /** [code]: only while somebody can see it. */
    data class State(val code: MyCode? = null, val outcome: Outcome? = null)

    sealed interface Action {
        data object Observe : Action
    }

    sealed interface Msg {
        data class CodeChanged(val code: MyCode?) : Msg

        /** Null: back to the code. */
        data class OutcomeChanged(val outcome: Outcome?) : Msg
    }
}
