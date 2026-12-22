package com.oasisfeng.nevo.decorators.wechat;

import android.app.Notification;
import android.content.Context;
import android.graphics.Typeface;
import android.os.Bundle;
import android.os.Parcelable;
import android.text.Spanned;
import android.text.style.StyleSpan;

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
                .addMessage("Caption", 2, "Peer A")
                .addMessage("First", 3, "Peer B")
                .addMessage("More", 4, "Peer B")
                .addMessage("Second", 5, "Peer A");
        Notification card = new Notification.Builder(context, "test")
                .setSmallIcon(android.R.drawable.ic_dialog_info).setStyle(style).build();
        Notification reply = NotificationMessages.completeReplyUi(context, card, "Third");
        ImagePreviewPresentation.Preview display = ImagePreviewPresentation.parseMessages(reply.extras)
                .splitAtImage(reply.extras, 0);
        assertFollowing(display, "Caption\nPeer B\nFirst\nMore\nPeer A\nSecond\nSynthetic self\nThird",
                "Peer B", "Peer A", "Synthetic self");
    }

    private static void assertFollowing(ImagePreviewPresentation.Preview display, String expected, String... senders) {
        Spanned text = (Spanned) display.followingText();
        assertEquals(expected, text.toString());
        StyleSpan[] spans = text.getSpans(0, text.length(), StyleSpan.class);
        assertEquals(senders.length, spans.length);
        for (int i = 0; i < spans.length; i++) {
            assertEquals(Typeface.BOLD, spans[i].getStyle());
            assertEquals(senders[i], expected.substring(text.getSpanStart(spans[i]), text.getSpanEnd(spans[i])));
        }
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
        if (reply) assertFollowing(display, "Synthetic self\nAfter", "Synthetic self");
        else assertFollowing(display, "After");
        Parcelable[] beforeImage = display.throughImage().getParcelableArray(Notification.EXTRA_MESSAGES);
        assertEquals(2, beforeImage.length);
        assertEquals("Before", ((Bundle) beforeImage[0]).getCharSequence("text").toString());
        assertEquals("", ((Bundle) beforeImage[1]).getCharSequence("text"));
        assertEquals("[图片]", ((Bundle) source[1]).getCharSequence("text"));
    }
}
