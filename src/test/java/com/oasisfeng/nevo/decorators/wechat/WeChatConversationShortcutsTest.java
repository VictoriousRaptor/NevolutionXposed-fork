package com.oasisfeng.nevo.decorators.wechat;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import android.app.Notification;
import android.content.ComponentName;
import android.content.Context;
import android.content.pm.ShortcutInfo;
import android.graphics.Bitmap;
import android.graphics.drawable.Icon;
import android.net.Uri;
import android.os.Bundle;

import androidx.core.graphics.drawable.IconCompat;

import com.oasisfeng.nevo.decorators.wechat.ConversationManager.Conversation;
import com.oasisfeng.nevo.decorators.wechat.WeChatConversationShortcuts.DynamicEntry;
import com.oasisfeng.nevo.decorators.wechat.WeChatConversationShortcuts.Gateway;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicLong;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 33, manifest = Config.NONE)
public class WeChatConversationShortcutsTest {

	private static final class FakeGateway implements Gateway {
		int maxSlots = 5;
		int manifestCount = 0;
		int dynamicQueries = 0;
		final List<DynamicEntry> dynamic = new ArrayList<>();
		final List<ShortcutInfo> pushed = new ArrayList<>();
		final List<String> removed = new ArrayList<>();
		RuntimeException throwOnPush;

		@Override public int maxShortcutsPerActivity() { return maxSlots; }
		@Override public int manifestShortcutCount(ComponentName mainActivity) { return manifestCount; }
		@Override public List<DynamicEntry> dynamicShortcuts() {
			dynamicQueries++;
			return new ArrayList<>(dynamic);
		}
		@Override public void removeDynamicShortcuts(List<String> ids) {
			removed.addAll(ids);
			dynamic.removeIf(entry -> ids.contains(entry.id()));
		}
		@Override public void pushDynamicShortcut(ShortcutInfo info) {
			if (throwOnPush != null) throw throwOnPush;
			pushed.add(info);
			dynamic.removeIf(entry -> entry.id().equals(info.getId()));
			dynamic.add(new DynamicEntry(info.getId(), System.currentTimeMillis()));
		}
	}

	private Context context() {
		return RuntimeEnvironment.getApplication();
	}

	private Notification chatNotification(String ticker, boolean stored, Icon largeIcon) {
		Notification.Builder b = new Notification.Builder(context(), "message_channel_new_id")
				.setSmallIcon(android.R.drawable.sym_def_app_icon);
		if (ticker != null) b.setTicker(ticker);
		if (largeIcon != null) b.setLargeIcon(largeIcon);
		Notification n = b.build();
		if (stored) n.extras.putBoolean(NotificationMessages.STORED, true);
		return n;
	}

	private Conversation conversation(int id, int type, String title, String key) {
		Conversation c = new Conversation(id);
		c.setType(type);
		c.title = title;
		c.key = key;
		return c;
	}

	private Notification chatNotification(String ticker, boolean stored) {
		return chatNotification(ticker, stored, null);
	}

	private Bitmap sampleBitmap() {
		return Bitmap.createBitmap(4, 4, Bitmap.Config.ARGB_8888);
	}

	@Test public void eligibilityAllowsChatsAndRecallsAndExcludesOthers() {
		assertTrue(WeChatConversationShortcuts.isEligible(
				conversation(1, Conversation.TYPE_DIRECT_MESSAGE, "Alice", "wxid_alice"),
				chatNotification("Alice: hi", false), false));
		assertTrue(WeChatConversationShortcuts.isEligible(
				conversation(2, Conversation.TYPE_GROUP_CHAT, "Team", "123@chatroom"),
				chatNotification("Bob: hi", false), false));
		assertTrue(WeChatConversationShortcuts.isEligible(
				conversation(3, Conversation.TYPE_DM_RECALL, "Alice", "wxid_alice"),
				chatNotification(null, true), true));
		assertTrue(WeChatConversationShortcuts.isEligible(
				conversation(4, Conversation.TYPE_GC_RECALL, "Team", "123@chatroom"),
				chatNotification(null, true), true));
		assertTrue(WeChatConversationShortcuts.isEligible(
				conversation(9, Conversation.TYPE_DM_RECALL, "Alice", "wxid_alice"),
				chatNotification(null, false), false));
		assertTrue(WeChatConversationShortcuts.isEligible(
				conversation(10, Conversation.TYPE_GC_RECALL, "Team", "123@chatroom"),
				chatNotification(null, false), false));

		// Even if extras carries STORED (e.g. after flatIntoExtras), alreadyStored == false governs eligibility.
		assertFalse(WeChatConversationShortcuts.isEligible(
				conversation(11, Conversation.TYPE_DIRECT_MESSAGE, "Alice", "wxid_alice"),
				chatNotification("no colon here", true), false));

		assertFalse(WeChatConversationShortcuts.isEligible(
				conversation(5, Conversation.TYPE_BOT, "Service", "gh_123"),
				chatNotification("Service: hi", false), false));
		assertFalse(WeChatConversationShortcuts.isEligible(
				conversation(6, Conversation.TYPE_DIRECT_MESSAGE, "Alice", "wxid_alice"),
				chatNotification("no colon here", false), false));
		Notification summary = chatNotification("Alice: hi", true);
		summary.flags |= Notification.FLAG_GROUP_SUMMARY;
		assertFalse(WeChatConversationShortcuts.isEligible(
				conversation(7, Conversation.TYPE_DIRECT_MESSAGE, "Alice", "wxid_alice"), summary, true));
		assertFalse(WeChatConversationShortcuts.isEligible(
				conversation(8, Conversation.TYPE_DIRECT_MESSAGE, "   ", "wxid_alice"),
				chatNotification("Alice: hi", true), true));
	}

	@Test public void shortcutIdIsStableAndHashedWithoutRawTalker() {
		Conversation c1 = conversation(1, Conversation.TYPE_DIRECT_MESSAGE, "Alice", "wxid_secret_123");
		Conversation c2 = conversation(2, Conversation.TYPE_DIRECT_MESSAGE, "Alice Renamed", "wxid_secret_123");
		String id1 = WeChatConversationShortcuts.shortcutIdFor(c1);
		String id2 = WeChatConversationShortcuts.shortcutIdFor(c2);
		assertEquals(id1, id2);
		assertTrue(id1.startsWith(WeChatConversationShortcuts.ID_PREFIX + "t_"));
		assertFalse(id1.contains("wxid_secret_123"));

		Conversation noTalker = conversation(3, Conversation.TYPE_DIRECT_MESSAGE, "Alice", null);
		String fallbackId = WeChatConversationShortcuts.shortcutIdFor(noTalker);
		assertTrue(fallbackId.startsWith(WeChatConversationShortcuts.ID_PREFIX + "n_3_"));
		assertFalse(fallbackId.contains("Alice"));
		noTalker.key = "wxid_secret_123";
		assertEquals(id1, WeChatConversationShortcuts.shortcutIdFor(noTalker));
	}

	@Test public void lruCacheDedupsAndRefreshesOnIconArrivalAndTitleChange() {
		FakeGateway gateway = new FakeGateway();
		AtomicLong clock = new AtomicLong(1_000L);
		WeChatConversationShortcuts shortcuts = new WeChatConversationShortcuts(gateway, clock::get);
		Context ctx = context();
		Conversation conv = conversation(1, Conversation.TYPE_DIRECT_MESSAGE, "Alice", "wxid_alice");

		// Cold push without icon.
		String id = shortcuts.publishForNotification(ctx, conv, chatNotification("Alice: hi", false), List.of(), false);
		assertNotNull(id);
		assertEquals(1, gateway.pushed.size());

		// Same title, still no icon -> retain cached shortcut without IPC.
		clock.addAndGet(1_000L);
		assertEquals(id, shortcuts.publishForNotification(ctx, conv, chatNotification("Alice: 2", false), List.of(), false));
		assertEquals(1, gateway.pushed.size());

		// Async icon arrives -> push immediately even within refresh interval.
		Notification withIcon = chatNotification("Alice: 3", false, Icon.createWithBitmap(sampleBitmap()));
		assertEquals(id, shortcuts.publishForNotification(ctx, conv, withIcon, List.of(), false));
		assertEquals(2, gateway.pushed.size());

		// Same title & icon within refresh window -> skipped.
		clock.addAndGet(10_000L);
		assertEquals(id, shortcuts.publishForNotification(ctx, conv, withIcon, List.of(), false));
		assertEquals(2, gateway.pushed.size());

		// Title change -> pushes immediately.
		conv.title = "Alice New";
		assertEquals(id, shortcuts.publishForNotification(ctx, conv, withIcon, List.of(), false));
		assertEquals(3, gateway.pushed.size());

		// URI icon is ignored safely without crashing.
		Notification withUri = chatNotification("Alice New: 4", false,
				Icon.createWithContentUri(Uri.parse("content://example/avatar")));
		assertNull(WeChatConversationShortcuts.extractSafeIcon(ctx, conv, withUri));
	}

	@Test public void extractSafeIconFallsBackToConversationBitmapWhenLargeIconIsUri() {
		Context ctx = context();
		Conversation conv = conversation(1, Conversation.TYPE_DIRECT_MESSAGE, "Alice", "wxid_alice");
		conv.icon = IconCompat.createWithBitmap(sampleBitmap());
		Notification withUri = chatNotification("Alice: hi", false,
				Icon.createWithContentUri(Uri.parse("content://example/avatar")));

		Icon extracted = WeChatConversationShortcuts.extractSafeIcon(ctx, conv, withUri);
		assertNotNull(extracted);
		assertEquals(Icon.TYPE_BITMAP, extracted.getType());
	}

	@Test public void quotaProtectionNeverEvictsWeChatShortcutsAndEvictsOldestManaged() {
		FakeGateway gateway = new FakeGateway();
		gateway.maxSlots = 5;
		gateway.manifestCount = 1;
		gateway.dynamic.add(new DynamicEntry("wechat_native_1", 10L));
		gateway.dynamic.add(new DynamicEntry(WeChatConversationShortcuts.ID_PREFIX + "old", 20L));
		gateway.dynamic.add(new DynamicEntry(WeChatConversationShortcuts.ID_PREFIX + "mid", 30L));
		gateway.dynamic.add(new DynamicEntry(WeChatConversationShortcuts.ID_PREFIX + "new", 40L));

		AtomicLong clock = new AtomicLong(1_000L);
		WeChatConversationShortcuts shortcuts = new WeChatConversationShortcuts(gateway, clock::get);
		Conversation conv = conversation(1, Conversation.TYPE_DIRECT_MESSAGE, "Alice", "wxid_alice");
		String id = shortcuts.publishForNotification(context(), conv, chatNotification("Alice: hi", false), List.of(), false);

		assertNotNull(id);
		assertEquals(List.of(WeChatConversationShortcuts.ID_PREFIX + "old"), gateway.removed);
		assertTrue(gateway.dynamic.stream().anyMatch(e -> "wechat_native_1".equals(e.id())));
		assertEquals(1, gateway.pushed.size());

		// When WeChat + manifest consume all slots, skip push and return null.
		FakeGateway fullGateway = new FakeGateway();
		fullGateway.maxSlots = 3;
		fullGateway.manifestCount = 2;
		fullGateway.dynamic.add(new DynamicEntry("wechat_native_1", 10L));
		WeChatConversationShortcuts fullShortcuts = new WeChatConversationShortcuts(fullGateway, clock::get);
		assertNull(fullShortcuts.publishForNotification(context(), conv, chatNotification("Alice: hi", false), List.of(), false));
		assertTrue(fullGateway.pushed.isEmpty());
		assertTrue(fullGateway.removed.isEmpty());
	}

	@Test public void evictedCachedShortcutIsRepushedOnNextMessage() {
		FakeGateway gateway = new FakeGateway();
		gateway.maxSlots = 2;
		AtomicLong clock = new AtomicLong(1_000L);
		WeChatConversationShortcuts shortcuts = new WeChatConversationShortcuts(gateway, clock::get);
		Context ctx = context();
		Bitmap icon = sampleBitmap();

		Conversation c1 = conversation(1, Conversation.TYPE_DIRECT_MESSAGE, "Alice", "wxid_alice");
		Conversation c2 = conversation(2, Conversation.TYPE_DIRECT_MESSAGE, "Bob", "wxid_bob");
		Conversation c3 = conversation(3, Conversation.TYPE_DIRECT_MESSAGE, "Carol", "wxid_carol");

		Notification n1 = chatNotification("Alice: hi", false, Icon.createWithBitmap(icon));
		Notification n2 = chatNotification("Bob: hi", false, Icon.createWithBitmap(icon));
		Notification n3 = chatNotification("Carol: hi", false, Icon.createWithBitmap(icon));

		String id1 = shortcuts.publishForNotification(ctx, c1, n1, List.of(), false);
		clock.addAndGet(1_000L);
		// Ensure c1 has an older lastChangedTimestamp than c2.
		gateway.dynamic.replaceAll(e -> e.id().equals(id1) ? new DynamicEntry(e.id(), 10L) : e);
		String id2 = shortcuts.publishForNotification(ctx, c2, n2, List.of(), false);
		gateway.dynamic.replaceAll(e -> e.id().equals(id2) ? new DynamicEntry(e.id(), 20L) : e);
		assertEquals(2, gateway.pushed.size());

		// Pushing c3 evicts c1 from both dynamic shortcuts and the LRU cache.
		clock.addAndGet(1_000L);
		String id3 = shortcuts.publishForNotification(ctx, c3, n3, List.of(), false);
		assertNotNull(id3);
		assertEquals(List.of(id1), gateway.removed);
		assertEquals(3, gateway.pushed.size());

		// A new message from c1 with identical title & icon within the 5-min window must re-push.
		clock.addAndGet(1_000L);
		assertEquals(id1, shortcuts.publishForNotification(ctx, c1, n1, List.of(), false));
		assertEquals(4, gateway.pushed.size());
		assertEquals(id1, gateway.pushed.get(3).getId());
	}

	@Test public void cacheReconcilesExternallyEvictedEntriesOnNextMiss() {
		FakeGateway gateway = new FakeGateway();
		gateway.maxSlots = 4;
		AtomicLong clock = new AtomicLong(1_000L);
		WeChatConversationShortcuts shortcuts = new WeChatConversationShortcuts(gateway, clock::get);
		Context ctx = context();
		Bitmap icon = sampleBitmap();

		Conversation c1 = conversation(1, Conversation.TYPE_DIRECT_MESSAGE, "Alice", "wxid_alice");
		Conversation c2 = conversation(2, Conversation.TYPE_DIRECT_MESSAGE, "Bob", "wxid_bob");
		Notification n1 = chatNotification("Alice: hi", false, Icon.createWithBitmap(icon));
		Notification n2 = chatNotification("Bob: hi", false, Icon.createWithBitmap(icon));

		String id1 = shortcuts.publishForNotification(ctx, c1, n1, List.of(), false);
		assertEquals(1, gateway.pushed.size());

		// Simulate OS/external removal of Alice's shortcut outside our gateway.
		gateway.dynamic.clear();

		// Next cache miss (Bob) reconciles live IDs and drops Alice from our cache.
		clock.addAndGet(1_000L);
		assertNotNull(shortcuts.publishForNotification(ctx, c2, n2, List.of(), false));
		assertEquals(2, gateway.pushed.size());

		// Alice's next message within the refresh window must re-push.
		clock.addAndGet(1_000L);
		assertEquals(id1, shortcuts.publishForNotification(ctx, c1, n1, List.of(), false));
		assertEquals(3, gateway.pushed.size());
		assertEquals(id1, gateway.pushed.get(2).getId());
	}

	@Test public void talkerUpgradeRemovesFallbackWithoutEvictingOtherChat() {
		FakeGateway gateway = new FakeGateway();
		gateway.maxSlots = 2;
		AtomicLong clock = new AtomicLong(1_000L);
		WeChatConversationShortcuts shortcuts = new WeChatConversationShortcuts(gateway, clock::get);
		Context ctx = context();

		Conversation aliceFallback = conversation(1, Conversation.TYPE_DIRECT_MESSAGE, "Alice", null);
		String fallbackId = shortcuts.publishForNotification(ctx, aliceFallback,
				chatNotification("Alice: hi", false), List.of(), false);
		assertTrue(fallbackId.startsWith(WeChatConversationShortcuts.ID_PREFIX + "n_1_"));
		gateway.dynamic.replaceAll(e -> e.id().equals(fallbackId) ? new DynamicEntry(e.id(), 10L) : e);

		Conversation bob = conversation(2, Conversation.TYPE_DIRECT_MESSAGE, "Bob", "wxid_bob");
		String bobId = shortcuts.publishForNotification(ctx, bob,
				chatNotification("Bob: hi", false), List.of(), false);
		gateway.dynamic.replaceAll(e -> e.id().equals(bobId) ? new DynamicEntry(e.id(), 20L) : e);

		// Alice gains a talker key; fallback shortcut should be replaced without evicting Bob.
		Conversation aliceTalker = conversation(1, Conversation.TYPE_DIRECT_MESSAGE, "Alice", "wxid_alice");
		String talkerId = shortcuts.publishForNotification(ctx, aliceTalker,
				chatNotification("Alice: hi again", false), List.of(), false);
		assertTrue(talkerId.startsWith(WeChatConversationShortcuts.ID_PREFIX + "t_"));
		assertEquals(List.of(fallbackId), gateway.removed);
		assertTrue(gateway.dynamic.stream().anyMatch(e -> bobId.equals(e.id())));
		assertTrue(gateway.dynamic.stream().anyMatch(e -> talkerId.equals(e.id())));
	}

	@Test public void failureAndFullSlotCooldownBackOffUntilExpired() {
		// 1. no_slots cooldown
		FakeGateway noSlotGateway = new FakeGateway();
		noSlotGateway.maxSlots = 0;
		AtomicLong clock = new AtomicLong(10_000L);
		WeChatConversationShortcuts noSlotShortcuts = new WeChatConversationShortcuts(noSlotGateway, clock::get);
		Conversation conv = conversation(1, Conversation.TYPE_DIRECT_MESSAGE, "Alice", "wxid_alice");
		assertNull(noSlotShortcuts.publishForNotification(context(), conv, chatNotification("Alice: hi", false), List.of(), false));
		assertEquals(1, noSlotGateway.dynamicQueries);

		clock.addAndGet(30_000L);
		assertNull(noSlotShortcuts.publishForNotification(context(), conv, chatNotification("Alice: 2", false), List.of(), false));
		assertEquals(1, noSlotGateway.dynamicQueries);

		clock.addAndGet(30_000L);
		noSlotGateway.maxSlots = 4;
		assertNotNull(noSlotShortcuts.publishForNotification(context(), conv, chatNotification("Alice: 3", false), List.of(), false));
		assertEquals(2, noSlotGateway.dynamicQueries);

		// 2. no_dynamic_slot cooldown
		FakeGateway fullGateway = new FakeGateway();
		fullGateway.maxSlots = 2;
		fullGateway.manifestCount = 2;
		AtomicLong fullClock = new AtomicLong(10_000L);
		WeChatConversationShortcuts fullShortcuts = new WeChatConversationShortcuts(fullGateway, fullClock::get);
		assertNull(fullShortcuts.publishForNotification(context(), conv, chatNotification("Alice: hi", false), List.of(), false));
		assertEquals(1, fullGateway.dynamicQueries);
		fullClock.addAndGet(59_000L);
		assertNull(fullShortcuts.publishForNotification(context(), conv, chatNotification("Alice: 2", false), List.of(), false));
		assertEquals(1, fullGateway.dynamicQueries);
		fullClock.addAndGet(1_000L);
		fullGateway.manifestCount = 0;
		assertNotNull(fullShortcuts.publishForNotification(context(), conv, chatNotification("Alice: 3", false), List.of(), false));
		assertEquals(2, fullGateway.dynamicQueries);

		// 3. exception cooldown
		FakeGateway failingGateway = new FakeGateway();
		failingGateway.throwOnPush = new RuntimeException("boom");
		AtomicLong failClock = new AtomicLong(10_000L);
		WeChatConversationShortcuts failShortcuts = new WeChatConversationShortcuts(failingGateway, failClock::get);
		assertNull(failShortcuts.publishForNotification(context(), conv, chatNotification("Alice: hi", false), List.of(), false));
		assertEquals(1, failingGateway.dynamicQueries);
		failClock.addAndGet(10_000L);
		assertNull(failShortcuts.publishForNotification(context(), conv, chatNotification("Alice: 2", false), List.of(), false));
		assertEquals(1, failingGateway.dynamicQueries);
		failClock.addAndGet(50_000L);
		failingGateway.throwOnPush = null;
		assertNotNull(failShortcuts.publishForNotification(context(), conv, chatNotification("Alice: 3", false), List.of(), false));
		assertEquals(2, failingGateway.dynamicQueries);
	}

	@Test public void exceptionsDegradeCleanlyToNull() {
		for (RuntimeException failure : List.of(
				new RuntimeException("boom"),
				new IllegalArgumentException("bad"),
				new SecurityException("denied"))) {
			FakeGateway gateway = new FakeGateway();
			gateway.throwOnPush = failure;
			WeChatConversationShortcuts shortcuts = new WeChatConversationShortcuts(gateway, () -> 1_000L);
			Conversation conv = conversation(1, Conversation.TYPE_DIRECT_MESSAGE, "Alice", "wxid_alice");
			assertNull(shortcuts.publishForNotification(context(), conv, chatNotification("Alice: hi", false), List.of(), false));
		}
	}

	@Test public void clearManagedRemovesOnlyNevoShortcuts() {
		FakeGateway gateway = new FakeGateway();
		gateway.dynamic.add(new DynamicEntry("wechat_native_1", 10L));
		gateway.dynamic.add(new DynamicEntry(WeChatConversationShortcuts.ID_PREFIX + "t_aaa", 20L));
		gateway.dynamic.add(new DynamicEntry(WeChatConversationShortcuts.ID_PREFIX + "t_bbb", 30L));
		WeChatConversationShortcuts shortcuts = new WeChatConversationShortcuts(gateway, () -> 1_000L);

		shortcuts.clearManagedDynamicShortcuts(context());
		assertEquals(List.of(WeChatConversationShortcuts.ID_PREFIX + "t_aaa",
				WeChatConversationShortcuts.ID_PREFIX + "t_bbb"), gateway.removed);
		assertEquals(1, gateway.dynamic.size());
		assertEquals("wechat_native_1", gateway.dynamic.get(0).id());
	}

	@Test public void secondaryNotificationRebuildsPreserveShortcutLocusAndCategory() {
		Context ctx = context();
		String shortcutId = WeChatConversationShortcuts.ID_PREFIX + "t_0123456789abcdef01234567";
		android.app.Person sender = new android.app.Person.Builder().setName("Alice").setKey("peer-1").build();
		Notification.MessagingStyle style = new Notification.MessagingStyle(new android.app.Person.Builder().setName("Me").build())
				.addMessage(new Notification.MessagingStyle.Message("[语音] 3\"", 1_000L, sender));
		Notification.Builder builder = new Notification.Builder(ctx, "message_channel_new_id")
				.setSmallIcon(android.R.drawable.sym_def_app_icon)
				.setCategory(Notification.CATEGORY_MESSAGE)
				.setStyle(style);
		assertTrue(WeChatConversationShortcuts.needsNotificationApply(builder.build(), shortcutId));
		WeChatConversationShortcuts.applyToBuilder(builder, shortcutId);
		Notification base = builder.build();
		base.extras.putBoolean(NotificationMessages.STORED, true);
		base.extras.putString(NotificationMessages.SHORTCUT_ID, shortcutId);
		base.extras.putLong(NotificationMessages.SERVER_ID, 42L);
		Bundle[] msgs = (Bundle[]) base.extras.getParcelableArray(Notification.EXTRA_MESSAGES);
		assertNotNull(msgs);
		Bundle msgExtras = new Bundle();
		msgExtras.putLong(NotificationMessages.SERVER_ID, 42L);
		msgs[0].putBundle("extras", msgExtras);
		base.extras.putParcelableArray(Notification.EXTRA_MESSAGES, msgs);
		WeChatNotificationAppearance.mark(base);

		assertEquals(shortcutId, WeChatConversationShortcuts.desiredShortcutId(base));
		assertFalse(WeChatConversationShortcuts.needsNotificationApply(base, shortcutId));
		assertShortcutPreserved(base, shortcutId);

		Notification preview = ImagePreviewLoader.buildPreviewNotification(ctx, ctx.getApplicationInfo(), base, sampleBitmap(), 7L, 42L);
		assertShortcutPreserved(preview, shortcutId);

		Notification replyCompleted = NotificationMessages.completeReplyUi(ctx, base, "ok");
		assertShortcutPreserved(replyCompleted, shortcutId);

		Notification avatarReady = WeChatDecorator.Local.prepareInitialAvatar(ctx, base, sampleBitmap());
		assertShortcutPreserved(avatarReady, shortcutId);

		Notification voiceCopy = base.clone();
		assertTrue(VoiceNotificationText.apply(voiceCopy, 42L, "hello world"));
		Notification voiceRebuilt = Notification.Builder.recoverBuilder(ctx, voiceCopy).setOnlyAlertOnce(true).build();
		assertShortcutPreserved(voiceRebuilt, shortcutId);
	}

	private static void assertShortcutPreserved(Notification n, String expectedId) {
		assertEquals(expectedId, n.getShortcutId());
		assertNotNull(n.getLocusId());
		assertEquals(expectedId, n.getLocusId().getId());
		assertEquals(Notification.CATEGORY_MESSAGE, n.category);
		assertEquals(expectedId, n.extras.getString(NotificationMessages.SHORTCUT_ID));
	}
}
