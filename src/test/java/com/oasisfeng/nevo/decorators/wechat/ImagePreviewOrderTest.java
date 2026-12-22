package com.oasisfeng.nevo.decorators.wechat;

import android.app.Notification;
import android.content.Context;
import android.os.Bundle;
import android.os.Parcelable;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;

import static org.junit.Assert.*;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 28, manifest = Config.NONE)
public class ImagePreviewOrderTest {
    @Test public void laterIncomingTextFollowsImage() { checkOrder(false); }

    @Test public void inlineReplyFollowsImage() { checkOrder(true); }

    @Test public void groupMessagesKeepSenderAndReplyOrder() {
        Context context = RuntimeEnvironment.getApplication();
        Notification.MessagingStyle style = new Notification.MessagingStyle("Synthetic self")
                .setConversationTitle("Synthetic group").setGroupConversation(true)
                .addMessage("[图片]", 1, "Peer A")
                .addMessage("First", 2, "Peer B")
                .addMessage("Second", 3, "Peer A");
        Notification card = new Notification.Builder(context, "test")
                .setSmallIcon(android.R.drawable.ic_dialog_info).setStyle(style).build();
        Notification reply = NotificationMessages.completeReplyUi(context, card, "Third");
        ImagePreviewPresentation.Preview display = ImagePreviewPresentation.parseMessages(reply.extras)
                .splitAtImage(reply.extras, 0);
        assertEquals("Peer B：First\nPeer A：Second\nSynthetic self：Third", display.followingText().toString());
    }

    private static void checkOrder(boolean reply) {
        Context context = RuntimeEnvironment.getApplication();
        Notification.MessagingStyle style = new Notification.MessagingStyle("Synthetic self")
                .addMessage("Before", 1, "Peer");
        Notification.MessagingStyle.Message image = new Notification.MessagingStyle.Message("[图片]", 2, "Peer");
        image.getExtras().putLong(NotificationMessages.SERVER_ID, 9001);
        style.addMessage(image);
        if (!reply) style.addMessage("After", 3, "Peer");
        Notification card = new Notification.Builder(context, "test")
                .setSmallIcon(android.R.drawable.ic_dialog_info).setStyle(style).build();
        if (reply) card = NotificationMessages.completeReplyUi(context, card, "After");
        Parcelable[] source = card.extras.getParcelableArray(Notification.EXTRA_MESSAGES);
        assertEquals(3, source.length);
        assertEquals("After", ((Bundle) source[2]).getCharSequence("text").toString());
        ImagePreviewPresentation.Preview display = ImagePreviewPresentation.parseMessages(card.extras)
                .splitAtImage(card.extras, 9001);
        assertEquals(reply ? "Synthetic self：After" : "After", display.followingText().toString());
        Parcelable[] beforeImage = display.throughImage().getParcelableArray(Notification.EXTRA_MESSAGES);
        assertEquals(2, beforeImage.length);
        assertEquals("Before", ((Bundle) beforeImage[0]).getCharSequence("text").toString());
        assertEquals("", ((Bundle) beforeImage[1]).getCharSequence("text"));
        assertEquals("[图片]", ((Bundle) source[1]).getCharSequence("text"));
    }
}
