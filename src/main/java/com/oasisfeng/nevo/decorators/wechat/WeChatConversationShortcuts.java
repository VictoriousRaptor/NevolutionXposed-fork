package com.oasisfeng.nevo.decorators.wechat;

import android.app.Notification;
import android.app.Person;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.LocusId;
import android.content.pm.PackageManager;
import android.content.pm.ShortcutInfo;
import android.content.pm.ShortcutManager;
import android.graphics.drawable.Icon;
import android.os.SystemClock;
import android.text.TextUtils;
import android.util.Log;

import androidx.core.app.NotificationCompat.MessagingStyle.Message;

import com.oasisfeng.nevo.decorators.wechat.ConversationManager.Conversation;
import com.oasisfeng.nevo.xposed.BuildConfig;
import com.oasisfeng.nevo.xposed.compat.XposedBridge;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.LongSupplier;

/** Registers eligible WeChat chats as Android dynamic Conversation shortcuts. */
public final class WeChatConversationShortcuts {
	public static final String PREF = "WeChatDecorator.conversation_shortcut";
	static final String ID_PREFIX = "nevo_conv_";
	private static final String TAG = "WeChat.Shortcut";
	private static final int MAX_NEVO_DYNAMIC = 4;
	private static final int MAX_CACHE_ENTRIES = 64;
	private static final int MAX_LABEL_LENGTH = 64;
	private static final int MAX_GROUP_PERSONS = 8;
	private static final int SHORTCUT_RANK = 100;
	private static final long ICON_REFRESH_INTERVAL_MS = 5 * 60 * 1000L;
	private static final long FAILURE_COOLDOWN_MS = 60_000L;

	record DynamicEntry(String id, long lastChangedTimestamp) {}

	interface Gateway {
		int maxShortcutsPerActivity();
		int manifestShortcutCount(ComponentName mainActivity);
		List<DynamicEntry> dynamicShortcuts();
		void removeDynamicShortcuts(List<String> ids);
		void pushDynamicShortcut(ShortcutInfo info);
	}

	private record CachedShortcut(String label, boolean group, boolean hasIcon, long pushedAt) {}

	private final Gateway injectedGateway;
	private final LongSupplier clock;
	private volatile Gateway cachedSystemGateway;
	private ComponentName cachedLauncherComponent;
	private boolean launcherComponentResolved;
	private long cooldownUntil = Long.MIN_VALUE;
	private final LinkedHashMap<String, CachedShortcut> cache = new LinkedHashMap<>(16, 0.75f, true) {
		@Override protected boolean removeEldestEntry(Map.Entry<String, CachedShortcut> eldest) {
			return size() > MAX_CACHE_ENTRIES;
		}
	};

	WeChatConversationShortcuts() {
		this(null, SystemClock::elapsedRealtime);
	}

	WeChatConversationShortcuts(Gateway gateway, LongSupplier clock) {
		this.injectedGateway = gateway;
		this.clock = clock;
	}

	static boolean isEligible(Conversation conversation, Notification notification, boolean alreadyStored) {
		if (conversation == null || notification == null || notification.extras == null) return false;
		if ((notification.flags & Notification.FLAG_GROUP_SUMMARY) != 0) return false;
		int type = conversation.getType();
		if (type == Conversation.TYPE_BOT) return false;
		boolean isRecall = type == Conversation.TYPE_DM_RECALL || type == Conversation.TYPE_GC_RECALL;
		if (!NotificationMessages.isChat(notification.tickerText) && !alreadyStored && !isRecall) return false;
		return !TextUtils.isEmpty(conversation.title) && !conversation.title.toString().trim().isEmpty();
	}

	static String shortcutIdFor(Conversation conversation) {
		if (hasTalkerKey(conversation)) {
			return ID_PREFIX + "t_" + sha256Hex(conversation.key.trim(), 24);
		}
		return fallbackShortcutIdFor(conversation);
	}

	private static String fallbackShortcutIdFor(Conversation conversation) {
		String safeTitle = conversation.title == null ? "" : conversation.title.toString().trim();
		return ID_PREFIX + "n_" + conversation.id + "_" + sha256Hex(safeTitle, 12);
	}

	private static boolean hasTalkerKey(Conversation conversation) {
		return conversation.key != null && !conversation.key.trim().isEmpty();
	}

	private static boolean isSafeBitmapIcon(Icon icon) {
		if (icon == null) return false;
		int type = icon.getType();
		return type == Icon.TYPE_BITMAP || type == Icon.TYPE_ADAPTIVE_BITMAP;
	}

	static Icon extractSafeIcon(Context context, Conversation conversation, Notification notification) {
		Icon largeIcon = notification.getLargeIcon();
		if (isSafeBitmapIcon(largeIcon)) return largeIcon;
		if (conversation.icon == null) return null;
		try {
			Icon fallback = conversation.icon.toIcon(context);
			return isSafeBitmapIcon(fallback) ? fallback : null;
		} catch (Throwable failure) {
			XposedBridge.rethrowFrameworkError(failure);
			return null;
		}
	}

	private Intent buildLaunchIntent(Context context) {
		String pkg = context.getPackageName();
		ComponentName component;
		synchronized (this) {
			if (!launcherComponentResolved) {
				PackageManager pm = context.getPackageManager();
				Intent launch = pm != null ? pm.getLaunchIntentForPackage(pkg) : null;
				cachedLauncherComponent = launch != null ? launch.getComponent() : null;
				launcherComponentResolved = true;
			}
			component = cachedLauncherComponent;
		}
		if (component != null) {
			return new Intent(Intent.ACTION_MAIN)
					.addCategory(Intent.CATEGORY_LAUNCHER)
					.setComponent(component)
					.setPackage(pkg)
					.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP);
		}
		return new Intent(Intent.ACTION_MAIN)
				.addCategory(Intent.CATEGORY_LAUNCHER)
				.setPackage(pkg);
	}

	String publishForNotification(Context context, Conversation conversation,
			Notification notification, List<Message> messages, boolean alreadyStored) {
		try {
			if (context == null || !isEligible(conversation, notification, alreadyStored)) {
				logDebug("skipped", "reason=ineligible");
				return null;
			}
			Gateway gateway = resolveGateway(context);
			if (gateway == null) {
				logDebug("skipped", "reason=no_gateway");
				return null;
			}
			String shortcutId = shortcutIdFor(conversation);
			String shortLabel = truncateLabel(conversation.title.toString().trim());
			boolean group = conversation.isGroupChat();
			Icon safeIcon = extractSafeIcon(context, conversation, notification);
			boolean hasIcon = safeIcon != null;
			long now = clock.getAsLong();

			if (isCacheFresh(shortcutId, shortLabel, group, hasIcon, now)) return shortcutId;
			if (isInCooldown(now)) {
				logDebug("skipped", "reason=cooldown");
				return null;
			}

			Intent launchIntent = buildLaunchIntent(context);
			String legacyFallbackId = hasTalkerKey(conversation) ? fallbackShortcutIdFor(conversation) : null;
			Set<String> liveManagedIds = prepareDynamicSlot(
					gateway, shortcutId, legacyFallbackId, launchIntent.getComponent(), group, hasIcon);
			if (liveManagedIds == null) return null;

			ShortcutInfo info = buildShortcutInfo(context, shortcutId, shortLabel, group, safeIcon,
					conversation, messages, launchIntent);
			gateway.pushDynamicShortcut(info);
			liveManagedIds.add(shortcutId);
			synchronized (cache) {
				cache.keySet().retainAll(liveManagedIds);
				cache.put(shortcutId, new CachedShortcut(shortLabel, group, hasIcon, now));
			}
			logDebug("pushed", "group=" + group + " hasIcon=" + hasIcon);
			return shortcutId;
		} catch (Throwable failure) {
			XposedBridge.rethrowFrameworkError(failure);
			recordCooldown();
			Log.w(TAG, "stage=failed type=" + failure.getClass().getSimpleName());
			return null;
		}
	}

	private boolean isCacheFresh(String shortcutId, String shortLabel, boolean group, boolean hasIcon, long now) {
		synchronized (cache) {
			CachedShortcut cached = cache.get(shortcutId);
			if (cached == null || !cached.label.equals(shortLabel) || cached.group != group) return false;
			if (!hasIcon) {
				logDebug("cached", "reason=retain_existing group=" + group + " hasIcon=false");
				return true;
			}
			if (cached.hasIcon && (now - cached.pushedAt) < ICON_REFRESH_INTERVAL_MS) {
				logDebug("cached", "reason=fresh group=" + group + " hasIcon=true");
				return true;
			}
			return false;
		}
	}

	private boolean isInCooldown(long now) {
		synchronized (cache) {
			return now < cooldownUntil;
		}
	}

	private void recordCooldown() {
		synchronized (cache) {
			cooldownUntil = clock.getAsLong() + FAILURE_COOLDOWN_MS;
		}
	}

	private Set<String> prepareDynamicSlot(Gateway gateway, String shortcutId, String legacyFallbackId,
			ComponentName launcherComponent, boolean group, boolean hasIcon) {
		List<DynamicEntry> dynamic = gateway.dynamicShortcuts();
		int wechatDynamicCount = 0;
		List<DynamicEntry> survivingNevo = new ArrayList<>();
		Set<String> liveManagedIds = new LinkedHashSet<>();
		boolean alreadyPresent = false;
		String orphanFallbackId = null;

		if (dynamic != null) {
			for (DynamicEntry entry : dynamic) {
				if (entry == null || entry.id() == null) continue;
				String entryId = entry.id();
				if (entryId.startsWith(ID_PREFIX)) {
					liveManagedIds.add(entryId);
					if (entryId.equals(shortcutId)) {
						alreadyPresent = true;
						survivingNevo.add(entry);
					} else if (legacyFallbackId != null && entryId.equals(legacyFallbackId)) {
						orphanFallbackId = entryId;
					} else {
						survivingNevo.add(entry);
					}
				} else {
					wechatDynamicCount++;
				}
			}
		}

		List<String> toRemove = new ArrayList<>();
		if (orphanFallbackId != null) toRemove.add(orphanFallbackId);

		if (!alreadyPresent) {
			int maxSlots = gateway.maxShortcutsPerActivity();
			if (maxSlots <= 0) {
				recordCooldown();
				logDebug("skipped", "reason=no_slots");
				return null;
			}
			int manifestCount = Math.max(0, gateway.manifestShortcutCount(launcherComponent));
			int freeBudget = maxSlots - manifestCount - wechatDynamicCount;
			int nevoCap = Math.min(MAX_NEVO_DYNAMIC, freeBudget);
			if (nevoCap <= 0) {
				recordCooldown();
				logDebug("skipped", "reason=no_dynamic_slot group=" + group + " hasIcon=" + hasIcon);
				return null;
			}
			if (survivingNevo.size() >= nevoCap) {
				survivingNevo.sort(Comparator.comparingLong(DynamicEntry::lastChangedTimestamp));
				int evictCount = survivingNevo.size() - nevoCap + 1;
				for (int i = 0; i < evictCount; i++) toRemove.add(survivingNevo.get(i).id());
			}
		}

		if (!toRemove.isEmpty()) {
			gateway.removeDynamicShortcuts(toRemove);
			liveManagedIds.removeAll(toRemove);
			synchronized (cache) {
				for (String removedId : toRemove) cache.remove(removedId);
			}
		}
		return liveManagedIds;
	}

	private static ShortcutInfo buildShortcutInfo(Context context, String shortcutId, String shortLabel,
			boolean group, Icon safeIcon, Conversation conversation, List<Message> messages, Intent launchIntent) {
		ShortcutInfo.Builder builder = new ShortcutInfo.Builder(context, shortcutId)
				.setLongLived(true)
				.setShortLabel(shortLabel)
				.setLocusId(new LocusId(shortcutId))
				.setIntent(launchIntent)
				.setRank(SHORTCUT_RANK);
		if (safeIcon != null) builder.setIcon(safeIcon);

		if (!group) {
			String personKey = conversation.notificationPeerId != null ? conversation.notificationPeerId : shortcutId;
			Person.Builder personBuilder = new Person.Builder()
					.setName(shortLabel)
					.setKey(personKey);
			if (safeIcon != null) personBuilder.setIcon(safeIcon);
			builder.setPerson(personBuilder.build());
		} else {
			builder.setPersons(buildGroupPersons(shortLabel, shortcutId, safeIcon, messages));
		}
		return builder.build();
	}

	void clearManagedDynamicShortcuts(Context context) {
		try {
			Gateway gateway = resolveGateway(context);
			if (gateway != null) {
				List<DynamicEntry> dynamic = gateway.dynamicShortcuts();
				List<String> managedIds = new ArrayList<>();
				if (dynamic != null) {
					for (DynamicEntry entry : dynamic) {
						if (entry != null && entry.id() != null && entry.id().startsWith(ID_PREFIX)) {
							managedIds.add(entry.id());
						}
					}
				}
				if (!managedIds.isEmpty()) gateway.removeDynamicShortcuts(managedIds);
			}
			clearCache();
		} catch (Throwable failure) {
			XposedBridge.rethrowFrameworkError(failure);
			Log.w(TAG, "stage=clear_failed type=" + failure.getClass().getSimpleName());
		}
	}

	void clearCache() {
		synchronized (cache) {
			cache.clear();
			cooldownUntil = Long.MIN_VALUE;
		}
	}

	public static String desiredShortcutId(Notification n) {
		if (n == null || n.extras == null) return null;
		String id = n.extras.getString(NotificationMessages.SHORTCUT_ID);
		return TextUtils.isEmpty(id) ? null : id;
	}

	public static boolean needsNotificationApply(Notification n, String shortcutId) {
		if (n == null || TextUtils.isEmpty(shortcutId)) return false;
		return !shortcutId.equals(n.getShortcutId())
				|| n.getLocusId() == null
				|| !shortcutId.equals(n.getLocusId().getId());
	}

	public static void applyToBuilder(Notification.Builder builder, String shortcutId) {
		builder.setShortcutId(shortcutId).setLocusId(new LocusId(shortcutId));
	}

	private Gateway resolveGateway(Context context) {
		if (injectedGateway != null) return injectedGateway;
		Gateway cached = cachedSystemGateway;
		if (cached != null) return cached;
		if (context == null || !WeChatDecorator.WECHAT_PACKAGE.equals(context.getPackageName())) return null;
		ShortcutManager sm = context.getSystemService(ShortcutManager.class);
		if (sm == null) return null;
		SystemGateway gateway = new SystemGateway(sm);
		cachedSystemGateway = gateway;
		return gateway;
	}

	private static Person[] buildGroupPersons(String fallbackName, String fallbackKey, Icon fallbackIcon,
			List<Message> messages) {
		List<Person> result = new ArrayList<>();
		Set<String> seen = new LinkedHashSet<>();
		if (messages != null) {
			for (Message message : messages) {
				if (result.size() >= MAX_GROUP_PERSONS) break;
				if (message == null || message.getPerson() == null) continue;
				androidx.core.app.Person sender = message.getPerson();
				CharSequence name = sender.getName();
				if (TextUtils.isEmpty(name)) continue;
				String trimmedName = name.toString().trim();
				if (trimmedName.isEmpty()) continue;
				String dedupKey = sender.getKey() != null ? sender.getKey() : trimmedName;
				if (!seen.add(dedupKey)) continue;
				Person.Builder builder = new Person.Builder().setName(truncateLabel(trimmedName));
				if (sender.getKey() != null) builder.setKey(sender.getKey());
				result.add(builder.build());
			}
		}
		if (result.isEmpty()) {
			Person.Builder fallback = new Person.Builder().setName(fallbackName).setKey(fallbackKey);
			if (fallbackIcon != null) fallback.setIcon(fallbackIcon);
			result.add(fallback.build());
		}
		return result.toArray(new Person[0]);
	}

	private static String truncateLabel(String value) {
		return value.length() <= MAX_LABEL_LENGTH ? value : value.substring(0, MAX_LABEL_LENGTH);
	}

	private static String sha256Hex(String input, int length) {
		try {
			byte[] digest = MessageDigest.getInstance("SHA-256").digest(input.getBytes(StandardCharsets.UTF_8));
			int byteCount = Math.min(digest.length, (length + 1) / 2);
			StringBuilder hex = new StringBuilder(byteCount * 2);
			for (int i = 0; i < byteCount; i++) {
				byte b = digest[i];
				hex.append(Character.forDigit((b >>> 4) & 0xF, 16));
				hex.append(Character.forDigit(b & 0xF, 16));
			}
			return hex.length() <= length ? hex.toString() : hex.substring(0, length);
		} catch (NoSuchAlgorithmException impossible) {
			throw new IllegalStateException("SHA-256 unavailable", impossible);
		}
	}

	private static void logDebug(String stage, String details) {
		if (BuildConfig.DEBUG) Log.d(TAG, "stage=" + stage + " " + details);
	}

	private static final class SystemGateway implements Gateway {
		private record ManifestCache(ComponentName component, int count) {}

		private final ShortcutManager manager;
		private volatile int cachedMaxSlots;
		private volatile ManifestCache cachedManifest;

		SystemGateway(ShortcutManager manager) {
			this.manager = manager;
		}

		@Override public int maxShortcutsPerActivity() {
			int max = cachedMaxSlots;
			if (max > 0) return max;
			max = manager.getMaxShortcutCountPerActivity();
			if (max > 0) cachedMaxSlots = max;
			return max;
		}

		@Override public int manifestShortcutCount(ComponentName mainActivity) {
			ManifestCache cached = cachedManifest;
			if (cached != null && java.util.Objects.equals(cached.component(), mainActivity)) {
				return cached.count();
			}
			List<ShortcutInfo> manifest = manager.getManifestShortcuts();
			int count = 0;
			if (manifest != null && !manifest.isEmpty()) {
				for (ShortcutInfo shortcut : manifest) {
					if (shortcut == null) continue;
					if (mainActivity != null && shortcut.getActivity() != null) {
						if (mainActivity.equals(shortcut.getActivity())) count++;
					} else {
						count++;
					}
				}
			}
			cachedManifest = new ManifestCache(mainActivity, count);
			return count;
		}

		@Override public List<DynamicEntry> dynamicShortcuts() {
			List<ShortcutInfo> dynamic = manager.getDynamicShortcuts();
			if (dynamic == null || dynamic.isEmpty()) return List.of();
			List<DynamicEntry> entries = new ArrayList<>(dynamic.size());
			for (ShortcutInfo shortcut : dynamic) {
				if (shortcut == null) continue;
				entries.add(new DynamicEntry(shortcut.getId(), shortcut.getLastChangedTimestamp()));
			}
			return entries;
		}

		@Override public void removeDynamicShortcuts(List<String> ids) {
			manager.removeDynamicShortcuts(ids);
		}

		@Override public void pushDynamicShortcut(ShortcutInfo info) {
			manager.pushDynamicShortcut(info);
		}
	}
}
