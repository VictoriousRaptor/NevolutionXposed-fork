package com.oasisfeng.nevo.decorators.wechat;

import org.junit.Test;

import java.util.Arrays;
import java.util.List;

import static org.junit.Assert.*;

public class NotificationMessagesTest {
    private static final class Event {
        final String name, conversation;
        final boolean normalized, chat;

        Event(String name, String conversation, boolean normalized, boolean chat) {
            this.name = name;
            this.conversation = conversation;
            this.normalized = normalized;
            this.chat = chat;
        }

        @Override public String toString() { return name; }
    }

    private static Event chat(String name) { return new Event(name, "peer", false, true); }
    private static Event snapshot(String name) { return new Event(name, "peer", true, true); }

    private static List<Event> prior(List<Event> archive, Event current) {
        return NotificationMessages.priorHistory(archive, current,
                event -> event.normalized, event -> "peer".equals(event.conversation) && event.chat);
    }

    @Test public void directGroupAndMediaTickersAreChat() {
        assertTrue(NotificationMessages.isChat("Alice: hello"));
        assertTrue(NotificationMessages.isChat("Group: Bob: hello"));
        assertTrue(NotificationMessages.isChat("Alice:[图片]"));
        assertTrue(NotificationMessages.isChat(new StringBuilder("Alice: [文件]")));
    }

    @Test public void friendRequestsMissingAndColonFreeTickersAreNotChat() {
        assertFalse(NotificationMessages.isChat("Alice请求添加你为朋友"));
        assertFalse(NotificationMessages.isChat(null));
        assertFalse(NotificationMessages.isChat(""));
        assertFalse(NotificationMessages.isChat("hello"));
        assertFalse(NotificationMessages.isChat(":hello"));
        assertFalse(NotificationMessages.isChat(":"));
    }

    @Test public void eligibilityDoesNotRequireNativeReplyObjects() {
        assertTrue(NotificationMessages.isChat("Alice: hello"));
        assertTrue(NotificationMessages.isChat(":Alice: hello"));
        assertTrue(MessagingBuilder.canUseSyntheticReply("Alice: hello", true, true));
        assertFalse(MessagingBuilder.canUseSyntheticReply("Alice: hello", true, false));
        assertFalse(MessagingBuilder.canUseSyntheticReply("Alice: hello", false, true));
        assertFalse(MessagingBuilder.canUseSyntheticReply("好友请求", true, true));
    }

    @Test public void unreadPrefixSupportsSimplifiedTraditionalAndUnitlessForms() {
        NotificationMessages.UnreadPrefix simplified = NotificationMessages.parseUnreadPrefix("[2条]Alice: hi");
        assertNotNull(simplified);
        assertEquals(2, simplified.count());
        assertTrue(simplified.hasUnit());
        assertEquals("Alice: hi", simplified.rest());

        NotificationMessages.UnreadPrefix traditional = NotificationMessages.parseUnreadPrefix("[15則]Bob: hi");
        assertNotNull(traditional);
        assertEquals(15, traditional.count());
        assertTrue(traditional.hasUnit());
        assertEquals("Bob: hi", traditional.rest());

        NotificationMessages.UnreadPrefix unitless = NotificationMessages.parseUnreadPrefix("[3]hello");
        assertNotNull(unitless);
        assertEquals(3, unitless.count());
        assertFalse(unitless.hasUnit());
        assertEquals("hello", unitless.rest());

        assertEquals("hello", NotificationMessages.stripUnreadPrefix("[3条]hello"));
        assertEquals("hello", NotificationMessages.stripUnreadPrefix("[3則]hello"));
        assertEquals("hello", NotificationMessages.stripUnreadPrefix("[3]hello"));
        assertNull(NotificationMessages.parseUnreadPrefix("[条]hello"));
        assertNull(NotificationMessages.parseUnreadPrefix("[圖片]hello"));
        assertNull(NotificationMessages.parseUnreadPrefix("plain"));
        assertNull(NotificationMessages.parseUnreadPrefix(null));
    }

    @Test public void keepsEveryRawChatTypeBetweenTextSnapshots() {
        Event a = snapshot("A text"), sticker = chat("B sticker"), image = chat("C image"),
                video = chat("D video"), current = chat("E text");
        assertEquals(Arrays.asList(a, sticker, image, video),
                prior(Arrays.asList(a, sticker, image, video, current), current));
    }

    @Test public void startsAtLatestNormalizedSnapshotAndSkipsOtherConversations() {
        Event old = snapshot("old"), media = chat("old media"), latest = snapshot("latest"),
                other = new Event("other", "another peer", false, true),
                misc = new Event("misc", "peer", false, false), current = chat("current");
        assertEquals(Arrays.asList(latest), prior(Arrays.asList(old, media, latest, other, misc, current), current));
    }

    @Test public void preservesRawOnlyConversationAndStopsAtCurrentGeneration() {
        Event first = chat("first"), current = chat("current"), later = chat("later");
        assertEquals(Arrays.asList(first), prior(Arrays.asList(first, current, later), current));
        assertEquals(Arrays.asList(first), prior(Arrays.asList(first), current));
        assertEquals(Arrays.asList(), prior(Arrays.asList(first, snapshot("done")), snapshot("new current")));
    }
}
