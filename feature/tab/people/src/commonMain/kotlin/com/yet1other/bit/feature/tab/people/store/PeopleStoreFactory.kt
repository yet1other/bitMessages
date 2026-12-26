package com.yet1other.bit.feature.tab.people.store

import com.arkivanov.mvikotlin.core.store.Reducer
import com.arkivanov.mvikotlin.core.store.SimpleBootstrapper
import com.arkivanov.mvikotlin.core.store.Store
import com.arkivanov.mvikotlin.core.store.StoreFactory
import com.arkivanov.mvikotlin.extensions.coroutines.CoroutineExecutor
import com.yet1other.bit.domain.chat.ChatId
import com.yet1other.bit.domain.peer.PeopleRepository
import com.yet1other.bit.domain.peer.Person
import dev.zacsweers.metro.Inject
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

@Inject
internal class PeopleStoreFactory(
    private val storeFactory: StoreFactory,
    private val people: PeopleRepository,
) {
    fun create(): PeopleStore =
        object : PeopleStore, Store<Nothing, PeopleStore.State, Nothing> by storeFactory.create(
            name = "PeopleStore",
            initialState = PeopleStore.State(),
            bootstrapper = SimpleBootstrapper(PeopleStore.Action.Observe),
            executorFactory = ::ExecutorImpl,
            reducer = ReducerImpl,
        ) {}

    private inner class ExecutorImpl :
        CoroutineExecutor<Nothing, PeopleStore.Action, PeopleStore.State, PeopleStore.Msg, Nothing>() {

        /** Who is out of reach but still stands in the area. */
        private val leaving = mutableMapOf<ChatId, Job>()

        override fun executeAction(action: PeopleStore.Action) {
            when (action) {
                PeopleStore.Action.Observe ->
                    scope.launch { people.people.collect(::show) }
            }
        }

        private fun show(people: List<Person>) {
            // Somebody blocked leaves the area at once.
            val others = people.filterNot { it.peer.blocked }
            val nearby = others.filter { it.nearby }.mapTo(HashSet()) { it.chat }
            // Only somebody who was in the area leaves it: at the first load nobody was.
            val before = state().inArea
            val away = others.map { it.chat }.filterTo(HashSet()) { it !in nearby && it in before }
            leaving.keys.filter { it !in away }.forEach { leaving.remove(it)?.cancel() }
            dispatch(PeopleStore.Msg.PeopleLoaded(people, inArea = nearby + away))
            away.filter { it !in leaving }.forEach { chat ->
                leaving[chat] = scope.launch {
                    delay(PeopleStore.LeaveDelay)
                    leaving -= chat
                    dispatch(PeopleStore.Msg.Left(chat))
                }
            }
        }
    }

    private object ReducerImpl : Reducer<PeopleStore.State, PeopleStore.Msg> {
        override fun PeopleStore.State.reduce(msg: PeopleStore.Msg): PeopleStore.State =
            when (msg) {
                is PeopleStore.Msg.PeopleLoaded -> copy(people = msg.people, inArea = msg.inArea)
                is PeopleStore.Msg.Left -> copy(inArea = inArea - msg.chat)
            }
    }
}
