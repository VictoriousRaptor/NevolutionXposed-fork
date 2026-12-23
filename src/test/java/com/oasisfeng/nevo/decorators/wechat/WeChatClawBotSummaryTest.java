package com.oasisfeng.nevo.decorators.wechat;

import org.junit.Test;

import java.util.concurrent.atomic.AtomicBoolean;

import static com.oasisfeng.nevo.decorators.wechat.WeChatClawBotSummary.Route.APP_PAYLOAD;
import static com.oasisfeng.nevo.decorators.wechat.WeChatClawBotSummary.Route.NATIVE;
import static com.oasisfeng.nevo.decorators.wechat.WeChatClawBotSummary.Route.RECORD;
import static com.oasisfeng.nevo.decorators.wechat.WeChatClawBotSummary.Route.TEXT_PREPARED;
import static com.oasisfeng.nevo.decorators.wechat.WeChatClawBotSummary.Route.TEXT_SOURCE;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

public class WeChatClawBotSummaryTest {
    private static final String BOT = "fixture@weclaw";

    @Test public void resolvesOnlyExactBuildProfiles() {
        assertEquals("Kj", WeChatClawBotSummary.profile("8.0.80", 3200).sendAlongside());
        assertEquals("Kj", WeChatClawBotSummary.profile("8.0.80", 3202).sendAlongside());
        assertEquals("Kj", WeChatClawBotSummary.profile("8.0.80", 3204).sendAlongside());
        assertEquals("Hj", WeChatClawBotSummary.profile("8.0.80", 3220).sendAlongside());
        assertNull(WeChatClawBotSummary.profile("8.0.79", 3200));
        assertNull(WeChatClawBotSummary.profile("8.0.79", 3204));
        assertNull(WeChatClawBotSummary.profile("8.0.80", 3201));
    }

    @Test public void suppressesCompanionOnlyForClawBotAndEnabledModule() {
        AtomicBoolean enabled = new AtomicBoolean(true);
        WeChatClawBotSummary.Scope scope = new WeChatClawBotSummary.Scope(enabled::get);
        assertFalse(scope.skipAlongside(BOT));
        scope.ready = true;
        assertTrue(scope.skipAlongside(BOT));
        assertFalse(scope.skipAlongside("fixture@chatroom"));
        assertFalse(scope.skipAppSummary(BOT));
        enabled.set(false);
        assertFalse(scope.skipAlongside(BOT));
    }

    @Test public void preservesRecordScopeAndRestoresAppScopeAfterException() throws Throwable {
        WeChatClawBotSummary.Scope scope = new WeChatClawBotSummary.Scope(() -> true);
        scope.ready = true;
        scope.withRoute(APP_PAYLOAD, () -> {
            assertTrue(scope.skipAppSummary(BOT));
            assertThrows(IllegalStateException.class, () -> scope.withRoute(RECORD, () -> {
                assertFalse(scope.skipAlongside(BOT));
                scope.withRoute(APP_PAYLOAD, () -> {
                    assertFalse(scope.skipAppSummary(BOT));
                    return null;
                });
                throw new IllegalStateException();
            }));
            assertTrue(scope.skipAlongside(BOT));
            assertTrue(scope.skipAppSummary(BOT));
            return null;
        });
        assertFalse(scope.skipAppSummary(BOT));
    }

    @Test public void classifiesAppMessagesOnlyForEnabledClawBotSends() throws Throwable {
        WeChatClawBotSummary.Resolved resolved = new WeChatClawBotSummary.Resolved(
                null, null, null, null, null, Params.class.getField("recipient"), Params.class.getField("content"),
                Content.class.getField("type"), getClass().getMethod("summaryOnly", int.class));
        AtomicBoolean enabled = new AtomicBoolean(false);
        WeChatClawBotSummary.Scope scope = new WeChatClawBotSummary.Scope(enabled::get);
        scope.ready = true;
        WeChatClawBotSummary.SendOperation skipsSummary = () -> scope.skipAppSummary(BOT);

        // Missing parameters or content expose any attempt to classify these sends.
        assertEquals(false, scope.withAppSend(resolved, null, skipsSummary));
        enabled.set(true);
        assertEquals(false, scope.withAppSend(resolved, null, skipsSummary));
        assertEquals(false, scope.withAppSend(resolved, new Params(BOT, null), skipsSummary));
        assertEquals(false, scope.withAppSend(resolved, new Params("fixture@chatroom", null), skipsSummary));
        assertEquals(true, scope.withAppSend(resolved, new Params(BOT, new Content(6)), skipsSummary));
        assertEquals(false, scope.withAppSend(resolved, new Params(BOT, new Content(19)), skipsSummary));
        assertEquals(false, scope.withAppSend(resolved, new Params(BOT, new Content(5)), skipsSummary));
    }

    @Test public void scopesOriginalTextToClawBotOutsideRecordSending() throws Throwable {
        WeChatClawBotSummary.Scope scope = new WeChatClawBotSummary.Scope(() -> true);
        scope.ready = true;
        assertEquals(NATIVE, scope.withText(BOT, TEXT_SOURCE, scope::textRoute));
        scope.textReady = true;
        assertEquals(TEXT_SOURCE, scope.withText(BOT, TEXT_SOURCE, scope::textRoute));
        assertEquals(TEXT_PREPARED, scope.withText(BOT, TEXT_PREPARED, scope::textRoute));
        assertEquals(NATIVE, scope.withText("fixture@chatroom", TEXT_SOURCE, scope::textRoute));
        assertEquals(TEXT_SOURCE, scope.withText(BOT, TEXT_SOURCE, () -> {
            assertEquals(NATIVE, scope.withText("fixture@chatroom", TEXT_SOURCE, scope::textRoute));
            return scope.textRoute();
        }));
        assertEquals(NATIVE, scope.withRoute(RECORD, () -> scope.withText(BOT, TEXT_SOURCE, scope::textRoute)));
        assertEquals(NATIVE, scope.textRoute());
    }

    @Test public void preservesPreparedBodyOrUsesTheNativeSourceText() throws Exception {
        Class<?> test = WeChatClawBotSummaryTest.class;
        WeChatClawBotSummary.TextResolved methods = new WeChatClawBotSummary.TextResolved(
                null, null, null, null, null, null, null,
                TextMessage.class.getMethod("isText"), TextMessage.class.getMethod("content"),
                TextMessage.class.getMethod("direction"), TextMessage.class.getMethod("talker"),
                test.getMethod("isFixtureGroup", String.class),
                test.getMethod("fixtureForwardBody", String.class, int.class, boolean.class));
        TextMessage text = new TextMessage(true, "fixture:\n  line 1\nline 2  ", 0, "fixture@chatroom");
        assertEquals("", methods.replacement(TEXT_PREPARED, text));
        assertEquals("  line 1\nline 2  ", methods.replacement(TEXT_SOURCE, text));
        assertNull(methods.replacement(RECORD, text));
        assertNull(methods.replacement(APP_PAYLOAD, text));
        assertNull(methods.replacement(null, text));
        assertNull(methods.replacement(TEXT_SOURCE, new TextMessage(false, "media", 0, "fixture@chatroom")));
    }

    public record TextMessage(boolean isText, String content, int direction, String talker) {}

    public static boolean isFixtureGroup(String talker) { return talker.endsWith("@chatroom"); }

    public static String fixtureForwardBody(String content, int direction, boolean group) {
        return group && direction == 0 ? content.substring(content.indexOf(":\n") + 2) : content;
    }

    public static boolean summaryOnly(int type) {
        return type == 5;
    }

    public static final class Params {
        public final String recipient;
        public final Content content;
        Params(String recipient, Content content) {
            this.recipient = recipient;
            this.content = content;
        }
    }

    public static final class Content {
        public final int type;
        Content(int type) { this.type = type; }
    }
}
