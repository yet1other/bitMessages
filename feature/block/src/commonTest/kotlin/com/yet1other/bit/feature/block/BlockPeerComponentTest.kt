package com.yet1other.bit.feature.block

import com.arkivanov.decompose.DefaultComponentContext
import com.arkivanov.essenty.lifecycle.LifecycleRegistry
import com.arkivanov.essenty.lifecycle.destroy
import com.arkivanov.essenty.lifecycle.resume
import com.yet1other.bit.domain.peer.BlockRepository
import com.yet1other.bit.domain.peer.BlockedPeer
import com.yet1other.bit.domain.peer.PeerId
import com.yet1other.bit.domain.peer.PeerName
import com.yet1other.bit.feature.block.BlockPeerComponent.Output
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals

@OptIn(ExperimentalCoroutinesApi::class)
class BlockPeerComponentTest {

    private val asked = mutableListOf<PeerId>()
    private val stored = CompletableDeferred<Boolean>()
    private val blocks = object : BlockRepository {
        override val blocked: Flow<List<BlockedPeer>> = emptyFlow()
        override suspend fun block(id: PeerId): Boolean {
            asked += id
            return stored.await()
        }
        override suspend fun unblock(id: PeerId): Boolean = error("not here")
    }
    private val lifecycle = LifecycleRegistry()
    private val outputs = mutableListOf<Output>()

    @BeforeTest
    fun setUp() {
        Dispatchers.setMain(UnconfinedTestDispatcher())
        lifecycle.resume()
    }

    @AfterTest
    fun tearDown() {
        lifecycle.destroy()
        Dispatchers.resetMain()
    }

    private fun question(nickname: String? = "Sam") =
        DefaultBlockPeerComponentFactory(blocks)(DefaultComponentContext(lifecycle), SAM, nickname) { outputs += it }

    @Test
    fun itAsksAboutThePersonByNameOrCode() {
        assertEquals(PeerName("Sam", "7C41"), question().model.value.name)
        assertEquals(PeerName(null, "7C41"), question(nickname = null).model.value.name)
        assertEquals(emptyList(), asked)
    }

    @Test
    fun itSaysBlockedOnlyOnceThatIsStored() {
        val question = question()
        question.onBlockClicked()
        question.onBlockClicked()
        question.onCancelClicked()

        assertEquals(listOf(SAM), asked)
        assertEquals(emptyList(), outputs)

        stored.complete(true)
        assertEquals(listOf<Output>(Output.Blocked), outputs)
    }

    @Test
    fun itSaysWhenThePhoneCouldNotStoreIt() {
        stored.complete(false)
        question().onBlockClicked()

        assertEquals(listOf<Output>(Output.NotSaved), outputs)
    }

    @Test
    fun cancelBlocksNobody() {
        question().onCancelClicked()

        assertEquals(listOf<Output>(Output.Cancelled), outputs)
        assertEquals(emptyList(), asked)
    }

    private companion object {
        val SAM = PeerId(0x7C41_0000_0000_0001)
    }
}
