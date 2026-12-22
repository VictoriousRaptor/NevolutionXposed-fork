package com.oasisfeng.nevo.decorators.wechat;

import android.content.Intent;
import org.junit.Test;
import static org.junit.Assert.*;

public class WeChat8081ProfilesTest {
    @Test public void tabletUsesVerifiedDescriptors() throws Exception {
        assertEquals("wechat-8.0.81/3240", WeChatReplyProfile.forPackage("8.0.81", 3240).label);
        WeChatImageProfile image = WeChatImageProfile.forVersion("8.0.81", 3240);
        assertEquals("i06", image.resourcePackage);
        assertEquals("h", image.midPathMethod());
        assertEquals("g", WeChatImageProfile.forVersion("8.0.80", 3220).midPathMethod());
        assertEquals("qm.ls", WeChatRecallEvents.Profile.forVersion("8.0.81", 3240).payload);
        assertTrue(WeChatAvatar.supported("8.0.81", 3240));
        assertTrue(WeChatReadEvents.supports("8.0.81", 3240));
        assertEquals("e0", WeChatReadEvents.resolve("8.0.81", name -> {
            assertEquals("com.tencent.mm.storage.n4", name);
            return Storage.class;
        }).getName());
        WeChatVoiceAdapter.Profile voice = WeChatVoiceAdapter.profile("8.0.81", 3240);
        assertEquals("x1", voice.cacheGet());
        assertEquals("E1", voice.voiceGet());
        assertEquals("R7", WeChatClawBotForward.profile("8.0.81", 3240).headerMethod());
        assertEquals("ak", WeChatClawBotSummary.profile("8.0.81", 3240).sendSummary());
    }

    @Test public void crossingNameAndCodeDoesNotGrantExactSupport() {
        reject("8.0.81", 3220);
        reject("8.0.80", 3240);
        reject("8.0.81", 3241);
    }

    private static void reject(String name, long code) {
        assertEquals("wechat-legacy", WeChatReplyProfile.forPackage(name, code).label);
        assertNull(WeChatImageProfile.forVersion(name, code));
        assertNull(WeChatRecallEvents.Profile.forVersion(name, code));
        assertFalse(WeChatAvatar.supported(name, code));
        assertFalse(WeChatReadEvents.supports(name, code));
        assertFalse(WeChatEmojiHooks.supports(name, code));
        assertNull(WeChatVoiceAdapter.profile(name, code));
        assertNull(WeChatClawBotForward.profile(name, code));
        assertNull(WeChatClawBotSummary.profile(name, code));
    }

    @Test public void emojiRequiresExtendedBuilder() {
        assertTrue(WeChatEmojiHooks.supports("8.0.81", 3240));
        assertTrue(matches(Builder.class));
        assertFalse(matches(WeChatEmojiHooksTest.NotificationFixture.class));
    }

    private static boolean matches(Class<?> builder) {
        return WeChatEmojiHooks.selectCandidate(new WeChatProfileSelector.BuildId("8.0.81", 3240, 1),
                new WeChatProfileSelector(4), null, WeChatEmojiHooksTest.EmojiFixture.class,
                builder, WeChatEmojiHooksTest.MessageFixture.class);
    }

    public static class Storage { public boolean e0(String talker) { return true; } }
    public static class Builder {
        public void h(WeChatEmojiHooksTest.MessageFixture message, long id, boolean a, boolean b,
                      String c, int d, String e, String f, Intent intent, boolean g, int[] h, boolean i) {}
    }
}
