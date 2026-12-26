package com.yet1other.bit.data.live

import com.yet1other.bit.vault.IdentityKeys
import com.yet1other.bit.vault.KeyVaultResult
import com.yet1other.bit.vault.KeyVault
import com.yet1other.bit.database.LiveDetails
import com.yet1other.bit.database.LiveEntries
import com.yet1other.bit.database.NotSent
import com.yet1other.bit.database.live.LiveDao
import com.yet1other.bit.database.live.LiveKind
import com.yet1other.bit.database.live.LiveStatus
import com.yet1other.bit.database.live.NewLiveEntry
import com.yet1other.bit.database.People
import com.yet1other.bit.database.PeersByIds
import com.yet1other.bit.database.peer.AnnounceWrite
import com.yet1other.bit.database.peer.AnnouncedPeer
import com.yet1other.bit.database.peer.PeerDao
import com.yet1other.bit.database.setting.SettingDao
import com.yet1other.bit.messaging.MessageId
import com.yet1other.bit.messaging.Messaging
import com.yet1other.bit.messaging.VoiceNote
import com.yet1other.bit.transport.PeerId
import com.yet1other.bit.domain.chat.ChatEntry
import com.yet1other.bit.domain.chat.ChatHeader
import com.yet1other.bit.domain.chat.ChatId
import com.yet1other.bit.domain.chat.MessageDetails
import com.yet1other.bit.domain.chat.MessageKey
import com.yet1other.bit.domain.chat.SendResult
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.map

/** For a test that has no Live chat: no chat is the Live one. */
internal object NoLiveChat : LiveChat {
    override suspend fun isLive(chat: ChatId) = false
    override fun header(chat: ChatId): Flow<ChatHeader> = error("not asked")
    override fun lines(): Flow<List<ChatEntry>> = error("not asked")
    override suspend fun messageDetails(key: MessageKey): MessageDetails? = error("not asked")
    override suspend fun sendText(text: String, replyTo: MessageKey?): SendResult = error("not asked")
    override suspend fun sendAgain(key: MessageKey): SendResult = error("not asked")
}

/** Nothing of the Live area may reach private messaging: it would be a receipt, a typing sign or an Outbox entry. */
internal class NoMessaging : Messaging {
    override val nearby = MutableStateFlow(emptySet<PeerId>())
    override val typing = MutableStateFlow(emptySet<PeerId>())
    override suspend fun sendText(chatId: Long, text: String, replyTo: MessageId?) = error("sendText")
    override suspend fun sendVoice(chatId: Long, note: VoiceNote, replyTo: MessageId?) = error("sendVoice")
    override suspend fun setReactions(target: MessageId, emoji: List<String>) = error("setReactions")
    override suspend fun deleteMessages(ids: List<MessageId>, forEveryone: Boolean) = error("deleteMessages")
    override suspend fun markReadUpTo(chatId: Long, upTo: MessageId) = error("markReadUpTo")
    override suspend fun setTyping(chatId: Long, typing: Boolean) = error("setTyping")
    override suspend fun chatWith(peer: PeerId) = error("chatWith")
}

/** No stored peers: nothing to sweep. */
internal object NoPeers : PeerDao {
    override fun peer(peerId: ByteArray): Flow<PeersByIds?> = error("not asked")
    override fun peers(peerIds: Collection<ByteArray>): Flow<List<PeersByIds>> = error("not asked")
    override fun ids(): Flow<List<ByteArray>> = error("not asked")
    override fun people(): Flow<List<People>> = error("not asked")
    override suspend fun setAnnounced(announced: AnnouncedPeer): AnnounceWrite = error("not asked")
    override suspend fun setSeen(announced: AnnouncedPeer, seenAtMs: Long): AnnounceWrite = error("not asked")
    override suspend fun deleteUntouched(seenBeforeMs: Long, stays: (PeersByIds) -> Boolean) = 0
}

/** For a test that never asks who this phone is. */
internal object NoVault : KeyVault {
    override suspend fun identity(): KeyVaultResult<IdentityKeys> = error("not asked")
    override suspend fun createIdentity(): KeyVaultResult<IdentityKeys> = error("not asked")
}

/** The Live rows in memory, in the order of Live.sq (sort key, then id). */
internal class FakeLiveDao : LiveDao {
    val rows = MutableStateFlow(emptyList<LiveEntries>())

    /** Seen ids (hex) and when; outlives the rows, as live_seen does. */
    val seen = HashMap<String, Long>()

    override fun entries(): Flow<List<LiveEntries>> = rows

    override suspend fun ensureChat(nowMs: Long) = 1L

    override suspend fun isLiveChat(chatId: Long) = chatId == 1L

    override suspend fun details(messageId: ByteArray): LiveDetails? = rows.value
        .firstOrNull { it.message_id.contentEquals(messageId) && it.kind == LiveKind.TEXT }
        ?.let { LiveDetails(it.sender, it.sort_key, received_at = null, hops = null) }

    override suspend fun insert(entry: NewLiveEntry, seenAtMs: Long): Boolean {
        if (entry.messageId.toHexKey() in seen) return false
        if (rows.value.any { it.message_id.contentEquals(entry.messageId) }) return false
        seen[entry.messageId.toHexKey()] = seenAtMs
        add(entry)
        return true
    }

    override suspend fun notSent(messageId: ByteArray): NotSent? = rows.value
        .firstOrNull { it.message_id.contentEquals(messageId) && it.status == LiveStatus.NOT_SENT }
        ?.let { NotSent(it.body, it.reply_to) }

    override suspend fun markSent(entry: NewLiveEntry) {
        rows.value = rows.value.filterNot { it.message_id.contentEquals(entry.messageId) }
        add(entry)
    }

    private fun add(entry: NewLiveEntry) {
        val row = LiveEntries(
            message_id = entry.messageId, sender = entry.sender, sender_name = entry.senderName,
            avatar_seed = entry.avatarSeed?.toLong(), kind = entry.kind, body = entry.body, reply_to = entry.replyTo,
            sort_key = entry.atMs, peer_nickname = null, peer_avatar_seed = null, peer_last_seen = null, peer_verified = false, peer_user_wrote = null,
            status = if (entry.sent) LiveStatus.SENT else LiveStatus.NOT_SENT,
        )
        rows.value = (rows.value + row).sortedWith(compareBy<LiveEntries> { it.sort_key }.thenBy { it.message_id.toHexKey() })
    }

    override suspend fun forgetSeenBefore(cutMs: Long) {
        seen.values.removeAll { it < cutMs }
    }

    override suspend fun deleteBefore(cutMs: Long) {
        rows.value = rows.value.filter { it.sort_key >= cutMs }
    }

    override suspend fun clearHistory() {
        rows.value = rows.value.filter { it.status == LiveStatus.NOT_SENT }
    }

    private fun ByteArray.toHexKey() = joinToString("") { (it.toInt() and 0xFF).toString(16).padStart(2, '0') }
}

internal class FakeSettingDao : SettingDao {
    private val values = MutableStateFlow(emptyMap<String, String>())

    override fun value(key: String): Flow<String?> = values.map { it[key] }

    override suspend fun put(key: String, value: String) {
        values.value += key to value
    }
}
