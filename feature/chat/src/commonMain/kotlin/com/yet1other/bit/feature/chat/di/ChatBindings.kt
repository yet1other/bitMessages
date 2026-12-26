package com.yet1other.bit.feature.chat.di

import com.yet1other.bit.feature.chat.ChatComponent
import com.yet1other.bit.feature.chat.DefaultChatComponentFactory
import com.yet1other.bit.feature.chat.UnsentTexts
import com.yet1other.bit.feature.chat.dialog.clear.ClearHistoryComponent
import com.yet1other.bit.feature.chat.dialog.clear.DefaultClearHistoryComponentFactory
import com.yet1other.bit.feature.chat.dialog.delete.DefaultDeleteMessagesComponentFactory
import com.yet1other.bit.feature.chat.dialog.delete.DeleteMessagesComponent
import com.yet1other.bit.feature.chat.menu.author.AuthorMenuComponent
import com.yet1other.bit.feature.chat.menu.author.DefaultAuthorMenuComponentFactory
import com.yet1other.bit.feature.chat.menu.chat.ChatMenuComponent
import com.yet1other.bit.feature.chat.menu.chat.DefaultChatMenuComponentFactory
import com.yet1other.bit.feature.chat.menu.link.DefaultLinkMenuComponentFactory
import com.yet1other.bit.feature.chat.menu.link.LinkMenuComponent
import com.yet1other.bit.feature.chat.menu.message.DefaultMessageMenuComponentFactory
import com.yet1other.bit.feature.chat.menu.message.MessageMenuComponent
import com.yet1other.bit.feature.chat.panel.attach.AttachPanelComponent
import com.yet1other.bit.feature.chat.panel.attach.DefaultAttachPanelComponentFactory
import com.yet1other.bit.feature.chat.panel.emoji.DefaultEmojiPanelComponentFactory
import com.yet1other.bit.feature.chat.panel.emoji.EmojiPanelComponent
import com.yet1other.bit.feature.chat.photos.DefaultPhotosComponentFactory
import com.yet1other.bit.feature.chat.photos.PhotosComponent
import com.yet1other.bit.feature.chat.sendfile.DefaultSendFileComponentFactory
import com.yet1other.bit.feature.chat.sendfile.SendFileComponent
import com.yet1other.bit.feature.chat.sheet.emoji.DefaultEmojiPickerComponentFactory
import com.yet1other.bit.feature.chat.sheet.emoji.EmojiPickerComponent
import com.yet1other.bit.feature.chat.sheet.forward.DefaultForwardComponentFactory
import com.yet1other.bit.feature.chat.sheet.forward.ForwardComponent
import com.yet1other.bit.feature.chat.sheet.info.DefaultMessageInfoComponentFactory
import com.yet1other.bit.feature.chat.sheet.info.MessageInfoComponent
import com.yet1other.bit.feature.chat.sheet.reactions.DefaultReactionsComponentFactory
import com.yet1other.bit.feature.chat.sheet.reactions.ReactionsComponent
import com.yet1other.bit.feature.chat.sheet.text.DefaultSelectTextComponentFactory
import com.yet1other.bit.feature.chat.sheet.text.SelectTextComponent
import com.yet1other.bit.feature.chat.store.ChatDrafts
import com.yet1other.bit.feature.chat.viewer.DefaultPhotoViewerComponentFactory
import com.yet1other.bit.feature.chat.viewer.PhotoViewerComponent
import com.yet1other.bit.feature.chat.voice.DefaultVoiceRecorderComponentFactory
import com.yet1other.bit.feature.chat.voice.VoiceRecorderComponent
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.BindingContainer
import dev.zacsweers.metro.Binds
import dev.zacsweers.metro.ContributesTo

/**
 * The attach sheet has no Default, so no binding yet. The voice recorder is bound; the chat opens it in private
 * chats.
 */
@ContributesTo(AppScope::class)
@BindingContainer
abstract class ChatBindings {
    @Binds
    internal abstract val DefaultChatComponentFactory.bindChatComponentFactory: ChatComponent.Factory

    @Binds
    internal abstract val ChatDrafts.bindUnsentTexts: UnsentTexts

    @Binds
    internal abstract val DefaultMessageMenuComponentFactory.bindMessageMenuComponentFactory: MessageMenuComponent.Factory

    @Binds
    internal abstract val DefaultChatMenuComponentFactory.bindChatMenuComponentFactory: ChatMenuComponent.Factory

    @Binds
    internal abstract val DefaultAuthorMenuComponentFactory.bindAuthorMenuComponentFactory: AuthorMenuComponent.Factory

    @Binds
    internal abstract val DefaultSelectTextComponentFactory.bindSelectTextComponentFactory: SelectTextComponent.Factory

    @Binds
    internal abstract val DefaultAttachPanelComponentFactory.bindAttachPanelComponentFactory: AttachPanelComponent.Factory

    @Binds
    internal abstract val DefaultLinkMenuComponentFactory.bindLinkMenuComponentFactory: LinkMenuComponent.Factory

    @Binds
    internal abstract val DefaultMessageInfoComponentFactory.bindMessageInfoComponentFactory: MessageInfoComponent.Factory

    @Binds
    internal abstract val DefaultEmojiPickerComponentFactory.bindEmojiPickerComponentFactory: EmojiPickerComponent.Factory

    @Binds
    internal abstract val DefaultEmojiPanelComponentFactory.bindEmojiPanelComponentFactory: EmojiPanelComponent.Factory

    @Binds
    internal abstract val DefaultReactionsComponentFactory.bindReactionsComponentFactory: ReactionsComponent.Factory

    @Binds
    internal abstract val DefaultDeleteMessagesComponentFactory.bindDeleteMessagesComponentFactory: DeleteMessagesComponent.Factory

    @Binds
    internal abstract val DefaultClearHistoryComponentFactory.bindClearHistoryComponentFactory: ClearHistoryComponent.Factory

    @Binds
    internal abstract val DefaultForwardComponentFactory.bindForwardComponentFactory: ForwardComponent.Factory

    @Binds
    internal abstract val DefaultPhotosComponentFactory.bindPhotosComponentFactory: PhotosComponent.Factory

    @Binds
    internal abstract val DefaultSendFileComponentFactory.bindSendFileComponentFactory: SendFileComponent.Factory

    @Binds
    internal abstract val DefaultPhotoViewerComponentFactory.bindPhotoViewerComponentFactory: PhotoViewerComponent.Factory

    @Binds
    internal abstract val DefaultVoiceRecorderComponentFactory.bindVoiceRecorderComponentFactory: VoiceRecorderComponent.Factory
}
