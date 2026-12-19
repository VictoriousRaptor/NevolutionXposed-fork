package com.oasisfeng.nevo.xposed;

import android.content.Context;
import android.content.SharedPreferences;
import android.util.Log;

import androidx.preference.PreferenceManager;

import java.util.LinkedHashMap;
import java.util.Map;

import io.github.libxposed.service.XposedService;
import com.oasisfeng.nevo.decorators.wechat.ClawBotQuickReplyPolicy;
import com.oasisfeng.nevo.decorators.wechat.ImagePreviewPolicy;

final class RemotePreferenceStore implements SharedPreferences.OnSharedPreferenceChangeListener {
	static final String GROUP = "settings";
	static final String SCHEMA_VERSION_KEY = "settings_schema_version";
	static final int CURRENT_SCHEMA_VERSION = 18;
	static final String KEY_ENABLED = "WeChatDecorator.enabled";
	static final String KEY_QUICK_REPLY = "WeChatDecorator.quick_reply";
	static final String KEY_QUICK_REPLY_SEMANTIC = "WeChatDecorator.quick_reply_semantic";
	static final String KEY_QUICK_REPLY_SEMANTIC_DIRECT_SEND = "WeChatDecorator.quick_reply_semantic_direct_send";
	static final String KEY_QUICK_REPLY_CLAWBOT = "WeChatDecorator.quick_reply_clawbot";
	static final String KEY_QUICK_REPLY_CLAWBOT_KEYWORDS = ClawBotQuickReplyPolicy.PREF_KEYWORDS;
	static final String KEY_HIDE_SERVICE_ACCOUNT_REPLY = "WeChatDecorator.hide_service_account_reply";
	static final String KEY_VOICE_TRANSCRIBE = "WeChatDecorator.voice_auto_transcribe";
	static final String KEY_PHYSICAL_KEYBOARD_ENTER_IME = "WeChatDecorator.physical_keyboard_enter_ime";
	static final String KEY_CLAWBOT_FORWARD = "WeChatDecorator.clawbot_forward";
	static final String KEY_IMAGE_PREVIEW = "WeChatDecorator.image_preview";
	static final String KEY_IMAGE_PREVIEW_LARGE = "WeChatDecorator.image_preview_large";
	static final String KEY_MARKDOWN = "WeChatDecorator.markdown";
	static final String KEY_PRESERVE_EMOJI = "WeChatDecorator.preserve_emoji";
	static final String[] BOOLEAN_KEYS = {
			KEY_ENABLED,
			KEY_QUICK_REPLY,
			KEY_QUICK_REPLY_SEMANTIC,
			KEY_QUICK_REPLY_SEMANTIC_DIRECT_SEND,
			KEY_QUICK_REPLY_CLAWBOT,
			KEY_HIDE_SERVICE_ACCOUNT_REPLY,
			KEY_IMAGE_PREVIEW,
			KEY_IMAGE_PREVIEW_LARGE,
			KEY_MARKDOWN,
			KEY_PRESERVE_EMOJI,
			KEY_VOICE_TRANSCRIBE,
			KEY_PHYSICAL_KEYBOARD_ENTER_IME,
			KEY_CLAWBOT_FORWARD
	};
	/** Removed preferences purged from local and remote storage on migration. */
	private static final String[] OBSOLETE_KEYS = {
			"WeChatDecorator.miui_fix",
			"MIUIDecorator.enabled",
			"MediaDecorator.enabled",
			"WeChatDecorator.hide_expanded_app_name",
			"WeChatDecorator.show_last_reply"
	};

	private static final String TAG = "RemotePreferenceStore";
	private final SharedPreferences local;
	private XposedService service;

	RemotePreferenceStore(Context context) {
		Context storage = context.createDeviceProtectedStorageContext();
		local = PreferenceManager.getDefaultSharedPreferences(storage);
		initializeLocalDefaults(local);
		local.registerOnSharedPreferenceChangeListener(this);
	}

	static void initializeLocalDefaults(SharedPreferences local) {
		int schemaVersion = local.getInt(SCHEMA_VERSION_KEY, 0);
		if (schemaVersion >= CURRENT_SCHEMA_VERSION) return;
		if (schemaVersion == 0 && !hasStoredPreferences(local)) return;
		Map<String, Boolean> values = migratedLocalValues(readKnownBooleans(local), schemaVersion);
		SharedPreferences.Editor editor = local.edit();
		for (Map.Entry<String, Boolean> entry : values.entrySet())
			editor.putBoolean(entry.getKey(), entry.getValue());
		removeObsoleteKeys(editor);
		editor.putInt(SCHEMA_VERSION_KEY, CURRENT_SCHEMA_VERSION);
		editor.apply();
	}

	private static boolean hasStoredPreferences(SharedPreferences preferences) {
		for (String key : BOOLEAN_KEYS) if (preferences.contains(key)) return true;
		for (String key : OBSOLETE_KEYS) if (preferences.contains(key)) return true;
		return preferences.contains(ImagePreviewPolicy.PREF_WAIT_MS) || preferences.contains(KEY_QUICK_REPLY_CLAWBOT_KEYWORDS);
	}

	synchronized void bind(XposedService service) {
		this.service = service;
		try {
			synchronize(local, service.getRemotePreferences(GROUP));
		} catch (RuntimeException e) {
			Log.e(TAG, "Unable to synchronize remote preferences", e);
		}
	}

	synchronized void unbind(XposedService service) {
		if (this.service == service) this.service = null;
	}

	@Override public synchronized void onSharedPreferenceChanged(SharedPreferences sharedPreferences, String key) {
		boolean imageWait = ImagePreviewPolicy.PREF_WAIT_MS.equals(key);
		boolean clawBotKeywords = KEY_QUICK_REPLY_CLAWBOT_KEYWORDS.equals(key);
		if (!imageWait && !clawBotKeywords && !isBooleanKey(key)) return;
		XposedService bound = service;
		if (bound == null) return;
		try {
			SharedPreferences remote = bound.getRemotePreferences(GROUP);
			SharedPreferences.Editor editor = remote.edit();
			if (imageWait) editor.putString(key, mergeImageWaitMillis(readImageWait(sharedPreferences), null));
			else if (clawBotKeywords) editor.putString(key, mergeClawBotKeywords(sharedPreferences, remote));
			else editor.putBoolean(key, sharedPreferences.getBoolean(key, defaultValue(key)));
			editor.apply();
		} catch (RuntimeException e) {
			Log.e(TAG, "Unable to update remote preference " + key, e);
		}
	}

	static Map<String, Boolean> merge(Map<String, Boolean> local, Map<String, Boolean> remote) {
		Map<String, Boolean> merged = new LinkedHashMap<>();
		for (String key : BOOLEAN_KEYS) {
			Boolean value = local.containsKey(key) ? local.get(key) : remote.get(key);
			merged.put(key, value != null ? value : defaultValue(key));
		}
		return merged;
	}

	static Map<String, Boolean> migratedLocalValues(Map<String, Boolean> stored, int schemaVersion) {
		// Missing settings remain eligible for a remote choice at the first synchronization.
		Map<String, Boolean> values = new LinkedHashMap<>(stored);
		applySchemaMigration(values, schemaVersion);
		return values;
	}

	static String mergeImageWaitMillis(String local, String remote) {
		return Integer.toString(ImagePreviewPolicy.waitMillis(local != null ? local : remote));
	}

	private static String readImageWait(SharedPreferences preferences) {
		try { return preferences.getString(ImagePreviewPolicy.PREF_WAIT_MS, null); }
		catch (ClassCastException invalidType) { return null; }
	}

	private static String mergeClawBotKeywords(SharedPreferences local, SharedPreferences remote) {
		String keywords = ClawBotQuickReplyPolicy.readKeywords(local);
		if (keywords == null) keywords = ClawBotQuickReplyPolicy.readKeywords(remote);
		return keywords != null ? keywords : ClawBotQuickReplyPolicy.DEFAULT_KEYWORD;
	}

	static void synchronize(SharedPreferences local, SharedPreferences remote) {
		Map<String, Boolean> localValues = readKnownBooleans(local);
		Map<String, Boolean> remoteValues = readKnownBooleans(remote);
		Map<String, Boolean> merged = merge(localValues, remoteValues);
		int schemaVersion = Math.max(local.getInt(SCHEMA_VERSION_KEY, 0),
				remote.getInt(SCHEMA_VERSION_KEY, 0));
		applySchemaMigration(merged, schemaVersion);
		SharedPreferences.Editor localEditor = local.edit();
		SharedPreferences.Editor remoteEditor = remote.edit();
		String imageWait = mergeImageWaitMillis(readImageWait(local), readImageWait(remote));
		localEditor.putString(ImagePreviewPolicy.PREF_WAIT_MS, imageWait);
		remoteEditor.putString(ImagePreviewPolicy.PREF_WAIT_MS, imageWait);
		String clawBotKeywords = mergeClawBotKeywords(local, remote);
		localEditor.putString(KEY_QUICK_REPLY_CLAWBOT_KEYWORDS, clawBotKeywords);
		remoteEditor.putString(KEY_QUICK_REPLY_CLAWBOT_KEYWORDS, clawBotKeywords);
		for (Map.Entry<String, Boolean> entry : merged.entrySet()) {
			localEditor.putBoolean(entry.getKey(), entry.getValue());
			remoteEditor.putBoolean(entry.getKey(), entry.getValue());
		}
		removeObsoleteKeys(localEditor).putInt(SCHEMA_VERSION_KEY, CURRENT_SCHEMA_VERSION);
		removeObsoleteKeys(remoteEditor).putInt(SCHEMA_VERSION_KEY, CURRENT_SCHEMA_VERSION);
		localEditor.apply();
		remoteEditor.apply();
	}

	private static SharedPreferences.Editor removeObsoleteKeys(SharedPreferences.Editor editor) {
		for (String key : OBSOLETE_KEYS) editor.remove(key);
		return editor;
	}

	static void applySchemaMigration(Map<String, Boolean> values, int schemaVersion) {
		for (String key : OBSOLETE_KEYS) values.remove(key);
		if (schemaVersion < 2) values.put(KEY_IMAGE_PREVIEW, false);
		if (schemaVersion < 4) values.put(KEY_IMAGE_PREVIEW_LARGE, false);
		if (schemaVersion < 5) values.put(KEY_MARKDOWN, false);
		if (schemaVersion < 7) values.putIfAbsent(KEY_PRESERVE_EMOJI, false);
	}

	private static Map<String, Boolean> readKnownBooleans(SharedPreferences preferences) {
		Map<String, Boolean> values = new LinkedHashMap<>();
		for (String key : BOOLEAN_KEYS) {
			if (preferences.contains(key)) values.put(key, preferences.getBoolean(key, defaultValue(key)));
		}
		return values;
	}

	static boolean defaultValue(String key) {
		return KEY_ENABLED.equals(key) || KEY_VOICE_TRANSCRIBE.equals(key) || KEY_QUICK_REPLY.equals(key);
	}

	record StartupFlags(boolean notification, boolean markdown, boolean preserveEmoji,
						boolean clawBot, boolean keyboard, boolean quickReplySemantic) {
		boolean anyWeChatHook() {
			return notification || clawBot || keyboard;
		}
	}

	static StartupFlags readStartupFlags(SharedPreferences preferences) {
		boolean notification = readBoolean(preferences, KEY_ENABLED);
		boolean markdown = notification && readBoolean(preferences, KEY_MARKDOWN);
		boolean preserveEmoji = notification && readBoolean(preferences, KEY_PRESERVE_EMOJI);
		boolean clawBot = readBoolean(preferences, KEY_CLAWBOT_FORWARD);
		boolean keyboard = readBoolean(preferences, KEY_PHYSICAL_KEYBOARD_ENTER_IME);
		boolean quickReplySemantic = notification && readBoolean(preferences, KEY_QUICK_REPLY)
				&& readBoolean(preferences, KEY_QUICK_REPLY_SEMANTIC);
		return new StartupFlags(notification, markdown, preserveEmoji, clawBot, keyboard, quickReplySemantic);
	}

	static boolean readBoolean(SharedPreferences preferences, String key) {
		boolean fallback = defaultValue(key);
		return preferences != null ? preferences.getBoolean(key, fallback) : fallback;
	}

	private static boolean isBooleanKey(String key) {
		for (String candidate : BOOLEAN_KEYS) if (candidate.equals(key)) return true;
		return false;
	}
}
