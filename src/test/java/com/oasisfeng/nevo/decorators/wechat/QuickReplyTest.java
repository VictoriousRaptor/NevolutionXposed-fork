package com.oasisfeng.nevo.decorators.wechat;

import android.app.Notification;
import android.app.PendingIntent;
import android.app.RemoteInput;
import android.content.Context;
import android.content.Intent;

import androidx.core.app.NotificationCompat.MessagingStyle;
import androidx.core.app.Person;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;

import java.util.List;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 33, manifest = Config.NONE)
public class QuickReplyTest {
    private static final CharSequence[] ORDINARY = {"好的", "收到"};
    private static final CharSequence[] CONFIRMATION = {"是的", "不是", "好的", "收到"};
    private static final CharSequence[] CAPABILITY = {"可以", "不行", "稍等", "好的"};
    private static final CharSequence[] PRESENCE = {"在的", "稍等一下", "现在不太方便"};
    private static final CharSequence[] AVAILABILITY = {"有的", "没有", "我查一下"};
    private static final CharSequence[] PREFERENCE = {"要的", "不用了", "都可以"};
    private static final CharSequence[] COME_INTENT = {"来", "不来"};
    private static final CharSequence[] GO_INTENT = {"去", "不去"};
    private static final CharSequence[] WANT_INTENT = {"想", "不想"};
    private static final CharSequence[] TRAVEL_PROGRESS = {"马上到", "在路上了", "刚出发", "稍等一下"};
    private static final CharSequence[] TASK_PROGRESS = {"好了", "快好了", "马上发", "稍等一下"};
    private static final CharSequence[] MEAL_CHECK = {"吃了", "还没吃", "正准备吃"};
    private static final CharSequence[] THANKS_REPLY = {"不客气", "应该的", "好的"};
    private static final CharSequence[] APOLOGY_REPLY = {"没事", "没关系", "好的"};
    private static final CharSequence[] MORNING_GREETING = {"早安", "早上好"};
    private static final CharSequence[] NIGHT_GREETING = {"晚安", "好梦"};
    private static final CharSequence[] WAIT_ACK = {"好的，不急", "好的", "没事你先忙"};

    @Test public void recognizesConfirmationOnlyInTheLastSentence() {
        for (String text : List.of("这是最终版吗", "你看这是不是最终版？", "我改完了。这是最终版吗？")) {
            assertArrayEquals(text, CONFIRMATION, QuickReply.choices(message(text)));
        }
        for (String text : List.of("你知道几点到吗？", "你到了？",
                "这是最终版吗？我再看下。", "我不知道是不是最终版", "[图片]", "[动画表情]", "", "？？？")) {
            assertArrayEquals(text, ORDINARY, QuickReply.choices(message(text)));
        }
        MessagingStyle.Message voice = message("[语音]\n这是最终版吗？");
        voice.getExtras().putBoolean(VoiceNotificationText.PLAIN, true);
        assertArrayEquals(ORDINARY, QuickReply.choices(voice));
    }

    @Test public void handlesBothQuestionMarkWidthsTheSameWay() {
        for (String mark : List.of("？", "?")) {
            assertArrayEquals(CONFIRMATION, QuickReply.choices(message("你看这是不是最终版" + mark)));
            assertArrayEquals(ORDINARY, QuickReply.choices(message("你知道几点到吗" + mark)));
            assertArrayEquals(ORDINARY, QuickReply.choices(message("你到了" + mark)));
            assertArrayEquals(ORDINARY, QuickReply.choices(message("这是最终版吗" + mark + "我再看下。")));
        }
    }

    @Test public void sameReplyActionUsesTheLatestMessageAndFollowsExistingRoundCompletion() {
        Context context = RuntimeEnvironment.getApplication();
        MessagingBuilder builder = new MessagingBuilder(context, new MessagingBuilder.Controller() {});
        ConversationManager.Conversation conversation = conversation();
        try {
            Notification first = rawNotification(context, "这是最终版吗？", 100, 1);
            MessagingStyle firstStyle = builder.buildConversation(conversation, 1, first, List.of());
            NotificationMessages.flatIntoExtras(firstStyle, first.extras);
            assertArrayEquals(CONFIRMATION, input(first).getChoices());
            assertTrue(input(first).getAllowFreeFormInput());
            assertEquals(RemoteInput.EDIT_CHOICES_BEFORE_SENDING_DISABLED, input(first).getEditChoicesBeforeSending());
            assertEquals("native-key", input(first).getResultKey());

            Notification media = rawNotification(context, "[图片]", 200, 2);
            MessagingStyle mediaStyle = builder.buildConversation(conversation, 1, media, List.of(first));
            NotificationMessages.flatIntoExtras(mediaStyle, media.extras);
            assertEquals(2, mediaStyle.getMessages().size());
            assertArrayEquals(ORDINARY, input(media).getChoices());
            assertEquals(first.actions[0].actionIntent, media.actions[0].actionIntent);

            NotificationMessages.markRecall(media, 2);
            builder.buildConversation(conversation, 1, media, List.of(first));
            assertArrayEquals(CONFIRMATION, input(media).getChoices());

            long token = media.extras.getLong(WeChatNotificationRemoval.NOTIFICATION_ROUND_TOKEN);
            conversation.round.end(token);
            Notification failed = NotificationMessages.completeReplyUi(context, media, null);
            assertFalse(failed.extras.getBoolean(NotificationMessages.HIDE_SMART_REPLIES));
            Notification completed = NotificationMessages.completeReplyUi(context, media, "收到");
            assertTrue(completed.extras.getBoolean(NotificationMessages.HIDE_SMART_REPLIES));
            assertTrue(input(completed).getAllowFreeFormInput());
            assertEquals(media.actions[0].actionIntent, completed.actions[0].actionIntent);

            Notification next = rawNotification(context, "你知道几点到吗？", 300, 3);
            MessagingStyle nextStyle = builder.buildConversation(conversation, 1, next, List.of(first, completed));
            assertEquals(1, nextStyle.getMessages().size());
            assertArrayEquals(ORDINARY, input(next).getChoices());
            assertFalse(next.extras.getBoolean(NotificationMessages.HIDE_SMART_REPLIES));
        } finally {
            builder.close();
        }
    }

    @Test public void disabledQuickRepliesKeepManualReplyAndItsNormalCompletion() {
        Context context = RuntimeEnvironment.getApplication();
        MessagingBuilder builder = new MessagingBuilder(context, new MessagingBuilder.Controller() {}, false);
        try {
            Notification notification = rawNotification(context, "这是最终版吗？", 100, 1);
            builder.buildConversation(conversation(), 1, notification, List.of());
            assertNull(input(notification).getChoices());
            assertTrue(input(notification).getAllowFreeFormInput());
            Notification completed = NotificationMessages.completeReplyUi(context, notification, "收到");
            assertFalse(completed.extras.getBoolean(NotificationMessages.HIDE_SMART_REPLIES));
        } finally {
            builder.close();
        }
    }

    @Test public void extractsAlternativeChoicesAndRejectsAdverbialHaishi() {
        assertArrayEquals(new CharSequence[]{"喝茶", "喝咖啡", "都可以"},
                QuickReply.choices(message("喝茶还是喝咖啡？")));
        assertArrayEquals(new CharSequence[]{"周六", "周日", "都可以"},
                QuickReply.choices(message("周六还是周日方便")));
        assertArrayEquals(new CharSequence[]{"吃面条", "吃米饭", "都可以"},
                QuickReply.choices(message("你中午想吃面条还是吃米饭？")));
        assertArrayEquals(new CharSequence[]{"去", "不去", "都可以"},
                QuickReply.choices(message("去还是不去？")));
        assertArrayEquals(new CharSequence[]{"来", "不来", "都可以"},
                QuickReply.choices(message("明天来还是不来？")));
        assertArrayEquals(new CharSequence[]{"去公园", "去博物馆", "都可以"},
                QuickReply.choices(message("明天去公园还是去博物馆？")));
        assertArrayEquals(new CharSequence[]{"今天", "明天", "都可以"},
                QuickReply.choices(message("今天还是明天？")));
        assertArrayEquals(new CharSequence[]{"算术", "语文", "都可以"},
                QuickReply.choices(message("算术还是语文？")));
        assertArrayEquals(new CharSequence[]{"喝茶", "喝咖啡", "都可以"},
                QuickReply.choices(message("请问你想喝茶还是喝咖啡？")));

        for (String text : List.of("我还是算了吧", "今天还是算了吧", "还是原来的好", "你还是别去了",
                "我还是比较喜欢第一个", "喝茶还是咖啡还是果汁？", "我不知道去还是不去")) {
            assertArrayEquals(text, ORDINARY, QuickReply.choices(message(text)));
        }
    }

    @Test public void categorizesStructuredQuestionsWithoutFalsePositives() {
        for (String text : List.of("能不能今天发", "明天方便吗？", "这样行不行")) {
            assertArrayEquals(text, CAPABILITY, QuickReply.choices(message(text)));
        }
        for (String text : List.of("在吗？", "现在有空吗")) {
            assertArrayEquals(text, PRESENCE, QuickReply.choices(message(text)));
        }
        assertArrayEquals(AVAILABILITY, QuickReply.choices(message("你那边有没有备份？")));
        assertArrayEquals(PREFERENCE, QuickReply.choices(message("要不要一起去")));
        assertArrayEquals(GO_INTENT, QuickReply.choices(message("去不去？")));
        for (String text : List.of("我不知道能不能今天发", "我不确定有没有备份")) {
            assertArrayEquals(text, ORDINARY, QuickReply.choices(message(text)));
        }
    }

    @Test public void distinguishesComeGoWantIntentAndTrailingParticlesWithoutFalsePositives() {
        for (String text : List.of(
                "明天来不来", "明天来不来？", "明天来不来呀", "明天来不来啊", "明天来不来呢",
                "明天来不来吃饭", "你明天来不来公司啊", "对了，明天来不来吃饭", "明天聚餐来不来",
                "明天来吗", "明天来吗？", "今晚还来吗", "你明天会来吗", "来吗")) {
            assertArrayEquals(text, COME_INTENT, QuickReply.choices(message(text)));
        }
        for (String text : List.of(
                "明天去不去", "去不去？", "周末去不去爬山", "明天去不去呀", "晚上一起去吗？", "你明天去吗")) {
            assertArrayEquals(text, GO_INTENT, QuickReply.choices(message(text)));
        }
        for (String text : List.of("想不想去看电影", "今晚想不想吃火锅", "你想不想啊")) {
            assertArrayEquals(text, WANT_INTENT, QuickReply.choices(message(text)));
        }
        for (String text : List.of("中午要不要点外卖", "要不要啊")) {
            assertArrayEquals(text, PREFERENCE, QuickReply.choices(message(text)));
        }
        assertArrayEquals(PRESENCE, QuickReply.choices(message("在吗呀")));
        assertArrayEquals(PRESENCE, QuickReply.choices(message("忙不忙呢")));
        assertArrayEquals(CAPABILITY, QuickReply.choices(message("行不行呀")));
        assertArrayEquals(AVAILABILITY, QuickReply.choices(message("有没有啊")));

        for (String text : List.of(
                "我不知道明天来不来", "我不知道明天来不来吃饭",
                "你问他明天来不来吃饭", "你问他，明天来不来吃饭",
                "不管明天来不来都告诉我", "明天来不来都行", "来不来都行", "明天来不来再说")) {
            assertArrayEquals(text, ORDINARY, QuickReply.choices(message(text)));
        }
        for (String text : List.of(
                "你看出来吗", "这事办得下来吗", "划得来吗", "文件发过去吗",
                "他明天来吗", "今天不来吗", "你知道他明天来吗？")) {
            assertArrayEquals(text, CONFIRMATION, QuickReply.choices(message(text)));
        }
    }

    @Test public void recognizesProgressMealAndSocialPhrases() {
        for (String text : List.of("到了吗", "到哪了？", "还要多久？")) {
            assertArrayEquals(text, TRAVEL_PROGRESS, QuickReply.choices(message(text)));
        }
        assertArrayEquals(ORDINARY, QuickReply.choices(message("你知道几点到吗？")));

        for (String text : List.of("好了没", "改好了吗？")) {
            assertArrayEquals(text, TASK_PROGRESS, QuickReply.choices(message(text)));
        }
        for (String text : List.of("吃饭了吗？", "吃了吗")) {
            assertArrayEquals(text, MEAL_CHECK, QuickReply.choices(message(text)));
        }
        assertArrayEquals(THANKS_REPLY, QuickReply.choices(message("谢谢啦")));
        assertArrayEquals(THANKS_REPLY, QuickReply.choices(message("辛苦了")));
        assertArrayEquals(APOLOGY_REPLY, QuickReply.choices(message("不好意思")));
        assertArrayEquals(APOLOGY_REPLY, QuickReply.choices(message("真抱歉")));
        assertArrayEquals(MORNING_GREETING, QuickReply.choices(message("早安")));
        assertArrayEquals(NIGHT_GREETING, QuickReply.choices(message("晚安啦")));
        assertArrayEquals(WAIT_ACK, QuickReply.choices(message("稍等一下")));
        assertArrayEquals(ORDINARY, QuickReply.choices(message("你觉得谢谢能解决什么？")));
    }

    @Test public void mergesSplitMessagesOnlyWithinSameSenderAndWindow() {
        Person alice = new Person.Builder().setKey("alice").setName("Alice").build();
        Person bob = new Person.Builder().setKey("bob").setName("Bob").build();

        assertArrayEquals(new CharSequence[]{"喝茶", "喝咖啡", "都可以"}, QuickReply.choices(List.of(
                message("喝茶", 10_000L, alice),
                message("还是喝咖啡？", 20_000L, alice)
        ), false));

        assertArrayEquals(CONFIRMATION, QuickReply.choices(List.of(
                message("你看这是不是最终版", 10_000L, alice),
                message("？", 15_000L, alice)
        ), false));

        assertArrayEquals(new CharSequence[]{"喝茶", "喝咖啡", "都可以"}, QuickReply.choices(List.of(
                message("喝茶", 10_000L, alice),
                message("还是喝咖啡？", 20_000L, alice)
        ), true));

        assertArrayEquals(ORDINARY, QuickReply.choices(List.of(
                message("喝茶", 10_000L, alice),
                message("还是喝咖啡？", 20_000L, bob)
        ), true));

        assertArrayEquals(ORDINARY, QuickReply.choices(List.of(
                message("喝茶", 10_000L, alice),
                message("还是喝咖啡？", 200_000L, alice)
        ), false));

        assertArrayEquals(ORDINARY, QuickReply.choices(List.of(
                message("这是最终版吗？", 10_000L, alice),
                message("[图片]", 15_000L, alice)
        ), false));
    }

    private static MessagingStyle.Message message(String text) {
        return message(text, 1, new Person.Builder().setName("Synthetic peer").build());
    }

    private static MessagingStyle.Message message(String text, long timestamp, Person sender) {
        return new MessagingStyle.Message(text, timestamp, sender);
    }

    private static ConversationManager.Conversation conversation() {
        ConversationManager.Conversation conversation = new ConversationManager.Conversation(1);
        conversation.title = "Synthetic peer";
        conversation.setType(ConversationManager.Conversation.TYPE_DIRECT_MESSAGE);
        return conversation;
    }

    private static Notification rawNotification(Context context, String text, long when, long serverId) {
        PendingIntent target = PendingIntent.getBroadcast(context, 1,
                new Intent("test.REPLY").setPackage(context.getPackageName()), PendingIntent.FLAG_IMMUTABLE);
        Notification notification = new Notification.Builder(context, "quick-reply-test")
                .setWhen(when).setContentTitle("Synthetic peer").setContentText(text).setTicker("Synthetic peer: " + text)
                .addAction(new Notification.Action.Builder(null, "Reply", target)
                        .addRemoteInput(new RemoteInput.Builder("native-key").build()).build()).build();
        notification.extras.putLong(NotificationMessages.SERVER_ID, serverId);
        return notification;
    }

    private static RemoteInput input(Notification notification) {
        return notification.actions[0].getRemoteInputs()[0];
    }
}
