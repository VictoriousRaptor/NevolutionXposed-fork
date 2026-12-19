package com.oasisfeng.nevo.decorators.wechat;

import android.app.Notification;
import android.app.PendingIntent;
import android.app.RemoteInput;
import android.content.Context;
import android.content.Intent;
import android.net.Uri;

import androidx.core.app.NotificationCompat.MessagingStyle;
import androidx.core.app.Person;

import com.oasisfeng.nevo.decorators.wechat.ConversationManager.Conversation;
import com.oasisfeng.nevo.sdk.NevoDecoratorService.LocalDecorator;

import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;
import org.robolectric.shadow.api.Shadow;
import org.robolectric.shadows.ShadowApplication;
import org.robolectric.shadows.ShadowPendingIntent;

import java.util.List;
import java.util.Locale;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 33, manifest = Config.NONE)
public class SmartReplyOptionsTest {
    private static final String CLAWBOT = "synthetic@weclaw";
    private static final String OFFICIAL = "gh_synthetic";
    private static final String PROMPT = ClawBotQuickReplyPolicy.DEFAULT_KEYWORD;
    private static final String QUESTION = "这是最终版吗？";
    private static final CharSequence[] COMMANDS = {"/approve", "/approve session", "/deny"};
    private static final CharSequence[] CONFIRMATION = {"是的", "不是", "好的", "收到"};

    @Before public void grantReceiverPermissionForManifestlessTests() {
        ShadowApplication.getInstance().grantPermissions(context().getPackageName() + ".DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION");
    }

    @Test public void keywordParsingDistinguishesMissingFromClearedAndSupportsAllLineBreaks() {
        assertEquals(List.of(PROMPT), ClawBotQuickReplyPolicy.parseKeywords(null));
        assertEquals(List.of(), ClawBotQuickReplyPolicy.parseKeywords(""));
        assertEquals(List.of(), ClawBotQuickReplyPolicy.parseKeywords(" \t\r\n \r\n"));
        assertEquals(List.of("One", "Two", "Three", "Four"),
                ClawBotQuickReplyPolicy.parseKeywords(" One \r\n\t Two \n\rThree\r\t\nFour \r\n"));
    }

    @Test public void matchesFullPlainTextWithRootLocaleAndDedicatedSource() {
        Locale previous = Locale.getDefault();
        try {
            Locale.setDefault(Locale.forLanguageTag("tr-TR"));
            QuickReply.Result result = QuickReply.clawBotChoices(
                    List.of(message("Pending: REQUIRES CONFIRMATION.\n`echo {sample}`\nReview the command.", 1),
                            message("…continued", 2)),
                    ClawBotQuickReplyPolicy.parseKeywords(" \r\nunrelated\n  requires confirmation \r"));
            assertEquals(QuickReply.Source.CLAWBOT, result.source());
            assertArrayEquals(COMMANDS, result.choices());
            assertNull(QuickReply.clawBotChoices(List.of(), List.of(PROMPT)));
        } finally {
            Locale.setDefault(previous);
        }
    }

    @Test public void ignoresMediaPlaceholdersDataAndVoiceTranscripts() {
        MessagingStyle.Message data = message(PROMPT, 1).setData("image/png", Uri.parse("content://test/image"));
        MessagingStyle.Message voice = message("[语音]\n" + PROMPT, 1);
        voice.getExtras().putBoolean(VoiceNotificationText.PLAIN, true);
        for (MessagingStyle.Message message : List.of(data, voice, message("[图片]", 1), message(" \n", 1)))
            assertNull(QuickReply.clawBotChoices(List.of(message), List.of(PROMPT, "图片")));
        assertNull(QuickReply.clawBotChoices(List.of(data, message("[图片]", 2), voice), List.of(PROMPT, "图片")));
    }

    @Test public void roundWithoutAMatchingPlainTextMessageHasNoChoices() {
        assertNull(QuickReply.clawBotChoices(List.of(message(QUESTION, 1), message("…continued", 2)), List.of(PROMPT)));
        assertNull(QuickReply.clawBotChoices(List.of(message("requires ", 1), message("confirmation", 2)),
                List.of("requires confirmation")));
    }

    @Test public void clawBotNativeActionUsesSharedDirectSendAndKeepsManualInput() {
        for (boolean directSend : new boolean[]{false, true}) {
            MessagingBuilder builder = builder(true, true, null, directSend, false);
            try {
                Notification card = notification(PROMPT + "。\n`echo {sample}`\n请检查。", true);
                addCarReply(card, CLAWBOT);
                builder.buildConversation(conversation(CLAWBOT, Conversation.TYPE_DIRECT_MESSAGE), 1, card, List.of());
                RemoteInput input = input(card);
                assertEquals("car-key", input.getResultKey());
                assertTrue(input.getAllowFreeFormInput());
                assertArrayEquals(COMMANDS, input.getChoices());
                assertEquals(directSend ? RemoteInput.EDIT_CHOICES_BEFORE_SENDING_DISABLED
                        : RemoteInput.EDIT_CHOICES_BEFORE_SENDING_ENABLED, input.getEditChoicesBeforeSending());
                assertFalse(card.actions[0].getAllowGeneratedReplies());

                Notification noMatch = notification(QUESTION, true);
                addCarReply(noMatch, CLAWBOT);
                builder.buildConversation(conversation(CLAWBOT, Conversation.TYPE_DIRECT_MESSAGE), 1, noMatch, List.of());
                assertTrue(input(noMatch).getAllowFreeFormInput());
                assertNull(input(noMatch).getChoices());
                assertFalse(noMatch.actions[0].getAllowGeneratedReplies());
            } finally {
                builder.close();
            }
        }
    }

    @Test public void explicitlyClearedKeywordsStillSuppressRuleAndSemanticFallback() {
        for (String cleared : List.of("", " \n\t\r")) {
            MessagingBuilder builder = new MessagingBuilder(context(), new MessagingBuilder.Controller() {}, true,
                    (sentence, group) -> { throw new AssertionError("ClawBot filter must skip the semantic matcher"); },
                    false, true, cleared, false);
            try {
                Notification card = notification(PROMPT + "。" + QUESTION, true);
                builder.buildConversation(conversation(CLAWBOT, Conversation.TYPE_DIRECT_MESSAGE), 1, card, List.of());
                assertTrue(input(card).getAllowFreeFormInput());
                assertNull(input(card).getChoices());
                assertFalse(card.actions[0].getAllowGeneratedReplies());
            } finally {
                builder.close();
            }
        }
    }

    @Test public void filterOnlyAppliesToClawBotAndGlobalQuickReplySettingTakesPrecedence() {
        MessagingBuilder filtered = builder(true, true, null, false, false);
        MessagingBuilder unfiltered = builder(true, false, null, false, false);
        MessagingBuilder disabled = builder(false, true, null, false, false);
        try {
            String text = PROMPT + "。" + QUESTION;
            for (String talker : List.of("synthetic", "synthetic@weclaw@chatroom")) {
                Conversation conv = conversation(talker, talker.endsWith("@chatroom")
                        ? Conversation.TYPE_GROUP_CHAT : Conversation.TYPE_DIRECT_MESSAGE);
                Notification card = notification(text, true);
                filtered.buildConversation(conv, 1, card, List.of());
                assertArrayEquals(CONFIRMATION, input(card).getChoices());
                assertTrue(card.actions[0].getAllowGeneratedReplies());
            }
            Conversation clawBot = conversation(CLAWBOT, Conversation.TYPE_DIRECT_MESSAGE);
            Notification ordinary = notification(text, true);
            unfiltered.buildConversation(clawBot, 1, ordinary, List.of());
            assertArrayEquals(CONFIRMATION, input(ordinary).getChoices());

            Notification card = notification(text, true);
            disabled.buildConversation(clawBot, 1, card, List.of());
            assertNull(input(card).getChoices());
            assertTrue(input(card).getAllowFreeFormInput());
            assertFalse(card.actions[0].getAllowGeneratedReplies());
        } finally {
            filtered.close();
            unfiltered.close();
            disabled.close();
        }
    }

    @Test @Config(sdk = 28) public void androidNineCanShowClawBotChoices() {
        MessagingBuilder builder = builder(true, true, null, false, false);
        try {
            Notification card = notification(PROMPT, true);
            builder.buildConversation(conversation(CLAWBOT, Conversation.TYPE_DIRECT_MESSAGE), 1, card, List.of());
            assertArrayEquals(COMMANDS, input(card).getChoices());
        } finally {
            builder.close();
        }
    }

    @Test @Config(sdk = 26) public void androidEightKeepsClawBotManualReplyWithoutChoices() {
        MessagingBuilder builder = builder(true, true, null, false, false);
        try {
            Notification card = notification(PROMPT, true);
            builder.buildConversation(conversation(CLAWBOT, Conversation.TYPE_DIRECT_MESSAGE), 1, card, List.of());
            assertNull(input(card).getChoices());
            assertTrue(input(card).getAllowFreeFormInput());
        } finally {
            builder.close();
        }
    }

    @Test public void earlierClawBotPromptStillOffersChoicesAfterContinuationOrImage() {
        MessagingBuilder builder = builder(true, true, null, false, false);
        try {
            Conversation conv = conversation(CLAWBOT, Conversation.TYPE_DIRECT_MESSAGE);
            Notification first = notification(PROMPT, true);
            MessagingStyle firstStyle = builder.buildConversation(conv, 1, first, List.of());
            NotificationMessages.stamp(conv, first);
            NotificationMessages.flatIntoExtras(firstStyle, first.extras);

            for (String text : List.of("…continued", "[图片]")) {
                Notification latest = notification(text, true);
                MessagingStyle style = builder.buildConversation(conv, 1, latest, List.of(first));
                assertEquals(2, style.getMessages().size());
                assertEquals(text, style.getMessages().get(1).getText().toString());
                assertArrayEquals(COMMANDS, input(latest).getChoices());
            }
        } finally {
            builder.close();
        }
    }

    @Test public void recallingLastMatchingMessageInStoredRoundRemovesChoicesButKeepsManualReply() {
        MessagingBuilder builder = builder(true, true, null, false, false);
        try {
            Conversation conv = conversation(CLAWBOT, Conversation.TYPE_DIRECT_MESSAGE);
            Notification card = notification(PROMPT, true);
            NotificationMessages.flatIntoExtras(new MessagingStyle("Self").addMessage(message(PROMPT, 1))
                    .addMessage(message(QUESTION, 2)).addMessage(message(PROMPT, 3)), card.extras);
            PendingIntent target = card.actions[0].actionIntent;
            assertNull(input(card).getChoices());
            builder.buildConversation(conv, 1, card, List.of());
            assertArrayEquals(COMMANDS, input(card).getChoices());
            assertEquals(RemoteInput.EDIT_CHOICES_BEFORE_SENDING_ENABLED, input(card).getEditChoicesBeforeSending());

            NotificationMessages.markRecall(card, 3);
            MessagingStyle remaining = builder.buildConversation(conv, 1, card, List.of());
            assertEquals(2, remaining.getMessages().size());
            assertEquals(QUESTION, remaining.getMessages().get(1).getText().toString());
            assertArrayEquals(COMMANDS, input(card).getChoices());
            assertEquals(RemoteInput.EDIT_CHOICES_BEFORE_SENDING_ENABLED, input(card).getEditChoicesBeforeSending());

            NotificationMessages.markRecall(card, 1);
            remaining = builder.buildConversation(conv, 1, card, List.of());
            assertEquals(1, remaining.getMessages().size());
            assertEquals(QUESTION, remaining.getMessages().get(0).getText().toString());
            assertNull(input(card).getChoices());
            assertEquals(RemoteInput.EDIT_CHOICES_BEFORE_SENDING_AUTO, input(card).getEditChoicesBeforeSending());
            assertTrue(input(card).getAllowFreeFormInput());
            assertEquals(target, card.actions[0].actionIntent);
        } finally {
            builder.close();
        }
    }

    @Test public void endingRoundPreventsOldClawBotPromptFromOfferingChoicesInNextRound() {
        MessagingBuilder builder = builder(true, true, null, false, false);
        try {
            Conversation conv = conversation(CLAWBOT, Conversation.TYPE_DIRECT_MESSAGE);
            Notification first = notification(PROMPT, true);
            MessagingStyle firstStyle = builder.buildConversation(conv, 1, first, List.of());
            NotificationMessages.stamp(conv, first);
            NotificationMessages.flatIntoExtras(firstStyle, first.extras);
            assertArrayEquals(COMMANDS, input(first).getChoices());
            assertTrue(conv.round.end(first.extras.getLong(WeChatNotificationRemoval.NOTIFICATION_ROUND_TOKEN)));

            Notification next = notification(QUESTION, true);
            MessagingStyle nextStyle = builder.buildConversation(conv, 1, next, List.of(first));
            assertEquals(1, nextStyle.getMessages().size());
            assertEquals(QUESTION, nextStyle.getMessages().get(0).getText().toString());
            assertNull(input(next).getChoices());
            assertTrue(input(next).getAllowFreeFormInput());
        } finally {
            builder.close();
        }
    }

    @Test public void hidesNativeAndFallbackServiceAccountReplyActionsAndPreservesOtherActionsInOrder() {
        MessagingBuilder builder = new MessagingBuilder(context(), new MessagingBuilder.Controller() {}, true,
                (sentence, group) -> { throw new AssertionError("Hidden reply must not evaluate suggestions"); },
                false, true, null, true);
        try {
            for (boolean hasCarReply : new boolean[]{false, true}) {
                Notification card = notification(QUESTION, true);
                if (hasCarReply) addCarReply(card, OFFICIAL);
                Notification.Action first = new Notification.Action.Builder(null, "Open", target("test.open")).build();
                Notification.Action second = new Notification.Action.Builder(null, "Choose", target("test.choose"))
                        .addRemoteInput(new RemoteInput.Builder("pick").setChoices(new String[]{"One"})
                                .setAllowFreeFormInput(false).build()).build();
                Notification.Action tombstone = new Notification.Action.Builder(null, "Old reply", null)
                        .addRemoteInput(new RemoteInput.Builder("old").build()).build();
                card.actions = new Notification.Action[]{first, card.actions[0], second, tombstone};
                MessagingStyle transcript = builder.buildConversation(conversation(OFFICIAL, Conversation.TYPE_BOT),
                        1, card, List.of());
                assertArrayEquals(new Notification.Action[]{first, second}, card.actions);
                assertEquals(1, transcript.getMessages().size());
            }
        } finally {
            builder.close();
        }
    }

    @Test public void removesSoleStoredReplyAfterRecallByPrefixOrTypeEvidenceEvenWhenQuickRepliesAreOff() {
        MessagingBuilder builder = builder(false, false, null, false, true);
        try {
            for (String key : new String[]{OFFICIAL, null}) {
                Notification card = notification(QUESTION, true);
                card.tickerText = null;
                NotificationMessages.flatIntoExtras(new MessagingStyle("Self").addMessage(message(QUESTION, 1)), card.extras);
                LocalDecorator.markActionsSerialized(card);
                Conversation conv = conversation(key, Conversation.TYPE_DM_RECALL);
                if (key == null) conv.typeEvidence = ConversationClassification.resolve(OFFICIAL, null, null);
                builder.buildConversation(conv, 1, card, List.of());
                assertEquals(0, card.actions.length);
                assertFalse(LocalDecorator.hasSerializedActions(card));
                Notification rebuilt = Notification.Builder.recoverBuilder(context(), card).build();
                assertTrue(rebuilt.actions == null || rebuilt.actions.length == 0);
            }
        } finally {
            builder.close();
        }
    }

    @Test public void hiddenReplyStillAllowsNativeTalkerResolutionAndDoesNotAddAnAction() {
        MessagingBuilder builder = builder(true, false, null, false, true);
        try {
            Conversation conv = conversation(null, Conversation.TYPE_BOT);
            AtomicReference<String> resolved = new AtomicReference<>();
            conv.onTalkerResolved = resolved::set;
            Notification card = notification(QUESTION, false);
            PendingIntent nativeReply = addCarReply(card, OFFICIAL);
            builder.buildConversation(conv, 1, card, List.of());
            ShadowPendingIntent pending = Shadow.extract(nativeReply);
            assertTrue(pending.callLastOnFinished(pending.getSavedIntent(), 0, null, null));
            assertEquals(OFFICIAL, resolved.get());
            assertNull(card.actions);

            Notification noNative = notification(QUESTION, false);
            builder.buildConversation(conversation(OFFICIAL, Conversation.TYPE_BOT), 1, noNative, List.of());
            assertNull(noNative.actions);
        } finally {
            builder.close();
        }
    }

    @Test public void disabledServiceAccountFilterAndEnabledFilterOnFriendsPreserveReplies() {
        for (boolean hide : new boolean[]{false, true}) {
            MessagingBuilder builder = builder(true, false, null, false, hide);
            try {
                Notification card = notification(QUESTION, true);
                Conversation conv = hide ? conversation("synthetic", Conversation.TYPE_DIRECT_MESSAGE)
                        : conversation(OFFICIAL, Conversation.TYPE_BOT);
                builder.buildConversation(conv, 1, card, List.of());
                assertArrayEquals(CONFIRMATION, input(card).getChoices());
                assertTrue(input(card).getAllowFreeFormInput());
            } finally {
                builder.close();
            }
        }
    }

    private static MessagingBuilder builder(boolean enabled, boolean clawBot, String keywords,
            boolean directSend, boolean hideServiceAccount) {
        return new MessagingBuilder(context(), new MessagingBuilder.Controller() {}, enabled, null, directSend,
                clawBot, keywords, hideServiceAccount);
    }

    private static Context context() { return RuntimeEnvironment.getApplication(); }

    private static Conversation conversation(String key, int type) {
        Conversation conv = new Conversation(1);
        conv.key = key;
        conv.title = "Synthetic peer";
        conv.setType(type);
        return conv;
    }

    private static MessagingStyle.Message message(String text, long id) {
        MessagingStyle.Message message = new MessagingStyle.Message(text, id, new Person.Builder().setName("Peer").build());
        message.getExtras().putLong(NotificationMessages.SERVER_ID, id);
        return message;
    }

    private static Notification notification(String text, boolean addReply) {
        Notification.Builder builder = new Notification.Builder(context(), "smart-reply-test").setWhen(10)
                .setContentTitle("Synthetic peer").setContentText(text).setTicker("Synthetic peer: " + text);
        if (addReply) builder.addAction(new Notification.Action.Builder(null, "Reply", target("test.reply"))
                .addRemoteInput(new RemoteInput.Builder("fallback-key").build()).build());
        return builder.build();
    }

    private static PendingIntent addCarReply(Notification card, String talker) {
        PendingIntent target = PendingIntent.getBroadcast(context(), 0,
                new Intent("test.car").setPackage(context().getPackageName()).putExtra(WeChatReplyProfile.USERNAME_EXTRA, talker),
                PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
        Notification.CarExtender.UnreadConversation car = new Notification.CarExtender.Builder("Peer")
                .addMessage("Synthetic message").setLatestTimestamp(10)
                .setReplyAction(target, new RemoteInput.Builder("car-key").build()).build();
        Notification.Builder withCar = new Notification.Builder(context(), "smart-reply-test");
        new Notification.CarExtender().setUnreadConversation(car).extend(withCar);
        card.extras.putAll(withCar.getExtras());
        return target;
    }

    private static PendingIntent target(String action) {
        return PendingIntent.getBroadcast(context(), 0, new Intent(action).setPackage(context().getPackageName()),
                PendingIntent.FLAG_IMMUTABLE);
    }

    private static RemoteInput input(Notification notification) { return notification.actions[0].getRemoteInputs()[0]; }
}
