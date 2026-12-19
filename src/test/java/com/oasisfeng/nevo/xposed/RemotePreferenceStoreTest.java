package com.oasisfeng.nevo.xposed;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import android.content.SharedPreferences;

import com.oasisfeng.nevo.decorators.wechat.ClawBotQuickReplyPolicy;

import java.lang.reflect.Proxy;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Map;

import org.junit.Test;

public class RemotePreferenceStoreTest {
	@Test public void quickReplyDefaultsOnAndKeepsExplicitChoicesWhenUpgradingFrom15() {
		String key = RemotePreferenceStore.KEY_QUICK_REPLY;
		assertEquals(18, RemotePreferenceStore.CURRENT_SCHEMA_VERSION);
		Map<String, Boolean> upgraded = RemotePreferenceStore.migratedLocalValues(Collections.emptyMap(), 15);
		assertEquals(Boolean.TRUE, RemotePreferenceStore.merge(upgraded, Collections.emptyMap()).get(key));
		assertEquals(Boolean.FALSE, RemotePreferenceStore.merge(upgraded, Collections.singletonMap(key, false)).get(key));
		Map<String, Boolean> explicit = RemotePreferenceStore.migratedLocalValues(Collections.singletonMap(key, false), 15);
		assertEquals(Boolean.FALSE, RemotePreferenceStore.merge(explicit, Collections.singletonMap(key, true)).get(key));
	}

	@Test public void semanticQuickReplyPreferencesDefaultOffAndKeepChoicesWhenUpgradingFrom16() {
		for (String key : new String[]{RemotePreferenceStore.KEY_QUICK_REPLY_SEMANTIC,
				RemotePreferenceStore.KEY_QUICK_REPLY_SEMANTIC_DIRECT_SEND}) {
			Map<String, Boolean> upgraded = RemotePreferenceStore.migratedLocalValues(Map.of(), 16);
			assertFalse(upgraded.containsKey(key));
			assertEquals(Boolean.FALSE, RemotePreferenceStore.merge(upgraded, Map.of()).get(key));
			assertEquals(Boolean.TRUE, RemotePreferenceStore.merge(upgraded, Map.of(key, true)).get(key));
			Map<String, Boolean> localOff = RemotePreferenceStore.migratedLocalValues(Map.of(key, false), 16);
			assertEquals(Boolean.FALSE, RemotePreferenceStore.merge(localOff, Map.of(key, true)).get(key));
			Map<String, Boolean> localOn = RemotePreferenceStore.migratedLocalValues(Map.of(key, true), 16);
			assertEquals(Boolean.TRUE, RemotePreferenceStore.merge(localOn, Map.of(key, false)).get(key));
		}
	}

	@Test public void schemaSeventeenKeepsRemoteSmartOptionsUntilLocalChoicesExist() {
		FakePreferences local = new FakePreferences();
		FakePreferences remote = new FakePreferences();
		local.values.put(RemotePreferenceStore.SCHEMA_VERSION_KEY, 17);
		remote.values.put(RemotePreferenceStore.SCHEMA_VERSION_KEY, 17);
		String[] switches = {RemotePreferenceStore.KEY_QUICK_REPLY_CLAWBOT, RemotePreferenceStore.KEY_HIDE_SERVICE_ACCOUNT_REPLY};
		for (String key : switches) {
			assertFalse(RemotePreferenceStore.defaultValue(key));
			remote.values.put(key, true);
		}
		RemotePreferenceStore.initializeLocalDefaults(local.preferences());
		assertEquals(18, local.values.get(RemotePreferenceStore.SCHEMA_VERSION_KEY));
		for (String key : switches) assertFalse(local.values.containsKey(key));
		RemotePreferenceStore.synchronize(local.preferences(), remote.preferences());
		assertEquals(18, remote.values.get(RemotePreferenceStore.SCHEMA_VERSION_KEY));
		for (String key : switches) {
			assertEquals(true, local.values.get(key));
			local.values.put(key, false);
		}
		RemotePreferenceStore.synchronize(local.preferences(), remote.preferences());
		for (String key : switches) assertEquals(false, remote.values.get(key));
	}

	@Test public void onlyStoredClawBotKeywordsAlsoTriggerLocalMigration() {
		FakePreferences local = new FakePreferences();
		String key = RemotePreferenceStore.KEY_QUICK_REPLY_CLAWBOT_KEYWORDS;
		local.values.put(key, "");
		RemotePreferenceStore.initializeLocalDefaults(local.preferences());
		assertEquals(18, local.values.get(RemotePreferenceStore.SCHEMA_VERSION_KEY));
		assertEquals("", local.values.get(key));
	}

	@Test public void clawBotKeywordsSyncUsesDefaultOnlyWhenBothSidesLackAString() {
		assertKeywordSync(null, null, ClawBotQuickReplyPolicy.DEFAULT_KEYWORD);
		assertKeywordSync(true, 42, ClawBotQuickReplyPolicy.DEFAULT_KEYWORD);
		assertKeywordSync(null, "", "");
		assertKeywordSync(42, "remote\nsecond", "remote\nsecond");
		assertKeywordSync("", "remote", "");
		assertKeywordSync(" \r\n \t", "remote", " \r\n \t");
		assertKeywordSync("local\r\nsecond", "remote", "local\r\nsecond");
	}

	private static void assertKeywordSync(Object localInput, Object remoteInput, String expected) {
		String key = RemotePreferenceStore.KEY_QUICK_REPLY_CLAWBOT_KEYWORDS;
		FakePreferences local = new FakePreferences();
		FakePreferences remote = new FakePreferences();
		if (localInput != null) local.values.put(key, localInput);
		if (remoteInput != null) remote.values.put(key, remoteInput);
		RemotePreferenceStore.synchronize(local.preferences(), remote.preferences());
		assertEquals(expected, local.values.get(key));
		assertEquals(expected, remote.values.get(key));
	}

	@Test public void directSendSettingRequiresBothParentsAndEitherSuggestionType() {
		FakePreferences data = new FakePreferences();
		SharedPreferences preferences = data.preferences();
		assertFalse(MainPreference.isDirectSendEnabled(preferences));
		for (boolean enabled : new boolean[]{false, true})
			for (boolean quickReply : new boolean[]{false, true})
				for (boolean semantic : new boolean[]{false, true})
					for (boolean clawBot : new boolean[]{false, true}) {
						data.values.put(RemotePreferenceStore.KEY_ENABLED, enabled);
						data.values.put(RemotePreferenceStore.KEY_QUICK_REPLY, quickReply);
						data.values.put(RemotePreferenceStore.KEY_QUICK_REPLY_SEMANTIC, semantic);
						data.values.put(RemotePreferenceStore.KEY_QUICK_REPLY_CLAWBOT, clawBot);
						assertEquals(enabled && quickReply && (semantic || clawBot), MainPreference.isDirectSendEnabled(preferences));
					}
	}

	@Test public void clawBotForwardDefaultsOffAndMigratesIndependentlyOfNotificationEnhancement() {
		String key = RemotePreferenceStore.KEY_CLAWBOT_FORWARD;
		assertTrue(RemotePreferenceStore.CURRENT_SCHEMA_VERSION >= 15);
		Map<String, Boolean> upgraded = RemotePreferenceStore.migratedLocalValues(
				Collections.singletonMap(RemotePreferenceStore.KEY_ENABLED, false), 14);
		assertEquals(Boolean.FALSE, RemotePreferenceStore.merge(upgraded, Collections.emptyMap()).get(key));
		Map<String, Boolean> merged = RemotePreferenceStore.merge(upgraded, Collections.singletonMap(key, true));
		assertEquals(Boolean.TRUE, merged.get(key));
		assertEquals(Boolean.FALSE, merged.get(RemotePreferenceStore.KEY_ENABLED));
		assertEquals(Boolean.FALSE, RemotePreferenceStore.merge(Collections.singletonMap(key, false), merged).get(key));
	}

	@Test public void physicalKeyboardEnterDefaultsOffAndPreservesExplicitChoices() {
		String key = RemotePreferenceStore.KEY_PHYSICAL_KEYBOARD_ENTER_IME;
		assertTrue(RemotePreferenceStore.CURRENT_SCHEMA_VERSION >= 14);
		Map<String, Boolean> upgraded = RemotePreferenceStore.migratedLocalValues(Collections.emptyMap(), 13);
		assertEquals(Boolean.FALSE, RemotePreferenceStore.merge(upgraded, Collections.emptyMap()).get(key));
		assertEquals(Boolean.TRUE, RemotePreferenceStore.merge(upgraded, Collections.singletonMap(key, true)).get(key));
		assertEquals(Boolean.FALSE, RemotePreferenceStore.merge(Collections.singletonMap(key, false), Collections.singletonMap(key, true)).get(key));
		assertEquals(Boolean.TRUE, RemotePreferenceStore.migratedLocalValues(Collections.singletonMap(key, true), 13).get(key));
	}
	@Test public void voiceDefaultsOnButPreservesExplicitLocalAndRemoteChoices() {
		String key = RemotePreferenceStore.KEY_VOICE_TRANSCRIBE;
		assertTrue(RemotePreferenceStore.CURRENT_SCHEMA_VERSION >= 13);
		Map<String, Boolean> upgraded = RemotePreferenceStore.migratedLocalValues(Collections.emptyMap(), 12);
		assertEquals(Boolean.TRUE, RemotePreferenceStore.merge(upgraded, Collections.emptyMap()).get(key));
		assertEquals(Boolean.FALSE, RemotePreferenceStore.merge(upgraded, Collections.singletonMap(key, false)).get(key));
		assertEquals(Boolean.FALSE, RemotePreferenceStore.merge(Collections.singletonMap(key, false), Collections.singletonMap(key, true)).get(key));
		assertEquals(Boolean.FALSE, RemotePreferenceStore.migratedLocalValues(Collections.singletonMap(key, false), 12).get(key));
	}
	@Test public void localInitializationPreservesRemoteMarkdownChoice() {
		String key = RemotePreferenceStore.KEY_MARKDOWN;
		Map<String, Boolean> initialized = RemotePreferenceStore.migratedLocalValues(Collections.emptyMap(), 9);

		assertEquals(Boolean.TRUE, RemotePreferenceStore.merge(initialized, Collections.singletonMap(key, true)).get(key));
	}

	@Test public void removedAppNameSettingIsPurgedDuringUpgradeAndSync() {
		String key = "WeChatDecorator.hide_expanded_app_name";
		assertFalse(RemotePreferenceStore.migratedLocalValues(Collections.singletonMap(key, true), 10).containsKey(key));
		assertFalse(RemotePreferenceStore.merge(Collections.emptyMap(), Collections.singletonMap(key, false)).containsKey(key));
		assertFalse(RemotePreferenceStore.merge(Collections.singletonMap(key, true), Collections.emptyMap()).containsKey(key));
	}

	@Test public void imageWaitDefaultsAndExistingRemoteChoiceAreSynchronized() {
		assertEquals("1500", RemotePreferenceStore.mergeImageWaitMillis(null, null));
		assertEquals("5000", RemotePreferenceStore.mergeImageWaitMillis(null, "5000"));
	}

	@Test public void imageWaitLocalChoiceWinsAndIsNormalized() {
		assertEquals("7500", RemotePreferenceStore.mergeImageWaitMillis(" 7500 ", "5000"));
		assertEquals("100", RemotePreferenceStore.mergeImageWaitMillis("100", "5000"));
	}

	@Test public void invalidImageWaitCannotEnterRemotePreferences() {
		assertEquals("1500", RemotePreferenceStore.mergeImageWaitMillis("invalid", "5000"));
		assertEquals("1500", RemotePreferenceStore.mergeImageWaitMillis(null, "30001"));
	}

	@Test public void preserveEmojiDefaultsOffAndKeepsExplicitChoicesAcrossUpgradeAndSync() {
		String key = RemotePreferenceStore.KEY_PRESERVE_EMOJI;
		assertEquals(Boolean.FALSE, RemotePreferenceStore.migratedLocalValues(Collections.emptyMap(), 6).get(key));
		assertEquals(Boolean.TRUE, RemotePreferenceStore.migratedLocalValues(Collections.singletonMap(key, true), 6).get(key));
		assertEquals(Boolean.TRUE, RemotePreferenceStore.merge(Collections.emptyMap(), Collections.singletonMap(key, true)).get(key));
		assertEquals(Boolean.FALSE, RemotePreferenceStore.merge(Collections.singletonMap(key, false), Collections.singletonMap(key, true)).get(key));
	}

	@Test public void removedLastReplyChoiceCannotReturnDuringMigrationOrSync() {
        String key = "WeChatDecorator.show_last_reply";
        assertFalse(RemotePreferenceStore.merge(Collections.emptyMap(), Collections.emptyMap()).containsKey(key));
        assertFalse(RemotePreferenceStore.merge(Collections.emptyMap(), Collections.singletonMap(key, true)).containsKey(key));
        assertFalse(RemotePreferenceStore.merge(Collections.singletonMap(key, true), Collections.emptyMap()).containsKey(key));
        assertFalse(RemotePreferenceStore.migratedLocalValues(Collections.singletonMap(key, true), 11).containsKey(key));
    }
	@Test public void localValueWinsOverRemoteValue() {
		Map<String, Boolean> local = Collections.singletonMap("WeChatDecorator.enabled", false);
		Map<String, Boolean> remote = Collections.singletonMap("WeChatDecorator.enabled", true);

		assertEquals(Boolean.FALSE, RemotePreferenceStore.merge(local, remote).get("WeChatDecorator.enabled"));
	}

	@Test public void remoteValueIsKeptWhenLocalValueIsMissing() {
		Map<String, Boolean> remote = Collections.singletonMap(RemotePreferenceStore.KEY_IMAGE_PREVIEW, true);

		assertEquals(Boolean.TRUE,
				RemotePreferenceStore.merge(Collections.emptyMap(), remote).get(RemotePreferenceStore.KEY_IMAGE_PREVIEW));
	}

	@Test public void missingValuesUseSafeFeatureDefaults() {
		Map<String, Boolean> merged = RemotePreferenceStore.merge(Collections.emptyMap(), Collections.emptyMap());

		assertEquals(RemotePreferenceStore.BOOLEAN_KEYS.length, merged.size());
		assertEquals(Boolean.TRUE, merged.get("WeChatDecorator.enabled"));
		assertEquals(Boolean.FALSE, merged.get(RemotePreferenceStore.KEY_IMAGE_PREVIEW));
		assertEquals(Boolean.FALSE, merged.get(RemotePreferenceStore.KEY_IMAGE_PREVIEW_LARGE));
		assertEquals(Boolean.FALSE, merged.get(RemotePreferenceStore.KEY_MARKDOWN));
		assertEquals(Boolean.FALSE, merged.get(RemotePreferenceStore.KEY_PHYSICAL_KEYBOARD_ENTER_IME));
		assertFalse(merged.containsKey("MIUIDecorator.enabled"));
	}

	@Test public void imagePreviewStaysOffUntilTheUserOptsIn() {
		Map<String, Boolean> values = new LinkedHashMap<>();

		RemotePreferenceStore.applySchemaMigration(values, 1);

		assertEquals(Boolean.FALSE, values.get(RemotePreferenceStore.KEY_IMAGE_PREVIEW));
		// An explicit user choice still wins over the default.
		assertEquals(Boolean.TRUE, RemotePreferenceStore.merge(
				Collections.singletonMap(RemotePreferenceStore.KEY_IMAGE_PREVIEW, true), Collections.emptyMap())
				.get(RemotePreferenceStore.KEY_IMAGE_PREVIEW));
	}

	@Test public void obsoleteMiuiFixPreferenceIsNotSynchronized() {
		Map<String, Boolean> local = Collections.singletonMap("WeChatDecorator.miui_fix", true);

		org.junit.Assert.assertFalse(RemotePreferenceStore.merge(local, Collections.emptyMap())
				.containsKey("WeChatDecorator.miui_fix"));
	}

	@Test public void legacyStoredDefaultsAreMigratedToSafeValues() {
		Map<String, Boolean> values = new LinkedHashMap<>();
		values.put("WeChatDecorator.enabled", false);
		values.put("MIUIDecorator.enabled", true);

		RemotePreferenceStore.applySchemaMigration(values, 0);

		assertEquals(Boolean.FALSE, values.get("WeChatDecorator.enabled"));
		assertNull(values.get("MIUIDecorator.enabled"));	// The MIUI decorator was removed.
	}

	@Test public void currentSchemaKeepsExplicitUserChoices() {
		Map<String, Boolean> values = new LinkedHashMap<>();
		values.put("WeChatDecorator.enabled", false);
		values.put(RemotePreferenceStore.KEY_IMAGE_PREVIEW, true);

		RemotePreferenceStore.applySchemaMigration(values, RemotePreferenceStore.CURRENT_SCHEMA_VERSION);

		assertEquals(Boolean.FALSE, values.get("WeChatDecorator.enabled"));
		assertEquals(Boolean.TRUE, values.get(RemotePreferenceStore.KEY_IMAGE_PREVIEW));
	}

	@Test public void schemaThreeUpgradeKeepsImagePreviewChoice() {
		Map<String, Boolean> stored = new LinkedHashMap<>();
		stored.put("WeChatDecorator.enabled", false);
		stored.put("WeChatDecorator.image_preview", true);
		Map<String, Boolean> values = RemotePreferenceStore.migratedLocalValues(stored, 3);

		assertEquals(Boolean.FALSE, values.get("WeChatDecorator.enabled"));
		assertEquals(Boolean.TRUE, values.get("WeChatDecorator.image_preview"));
		assertEquals(Boolean.FALSE, values.get(RemotePreferenceStore.KEY_IMAGE_PREVIEW_LARGE));
	}

	@Test public void removedPreferenceIsDiscardedDuringUpgradeAndSync() {
		Map<String, Boolean> stored = Collections.singletonMap("MediaDecorator.enabled", true);
		assertFalse(RemotePreferenceStore.migratedLocalValues(stored, 7).containsKey("MediaDecorator.enabled"));
		assertFalse(RemotePreferenceStore.merge(Collections.emptyMap(), stored).containsKey("MediaDecorator.enabled"));
	}

	@Test public void mergeReturnsOnlyKnownKeysInStableOrder() {
		Map<String, Boolean> local = new LinkedHashMap<>();
		local.put("unknown", false);

		assertEquals(java.util.Arrays.asList(RemotePreferenceStore.BOOLEAN_KEYS),
				new java.util.ArrayList<>(RemotePreferenceStore.merge(local, Collections.emptyMap()).keySet()));
	}

	@Test public void markdownUpgradeDefaultsOffAndKeepsOtherChoices() {
		Map<String, Boolean> stored = new LinkedHashMap<>();
		stored.put(RemotePreferenceStore.KEY_IMAGE_PREVIEW, true);
		stored.put(RemotePreferenceStore.KEY_IMAGE_PREVIEW_LARGE, true);
		Map<String, Boolean> values = RemotePreferenceStore.migratedLocalValues(stored, 4);
		assertEquals(Boolean.FALSE, values.get(RemotePreferenceStore.KEY_MARKDOWN));
		assertEquals(Boolean.TRUE, values.get(RemotePreferenceStore.KEY_IMAGE_PREVIEW_LARGE));
		assertEquals(Boolean.TRUE, values.get(RemotePreferenceStore.KEY_IMAGE_PREVIEW));
	}

	@Test public void markdownExplicitChoiceSurvivesCurrentSchemaAndRemoteMerge() {
		Map<String, Boolean> stored = Collections.singletonMap(RemotePreferenceStore.KEY_MARKDOWN, true);
		assertEquals(Boolean.TRUE, RemotePreferenceStore.migratedLocalValues(stored, 5).get(RemotePreferenceStore.KEY_MARKDOWN));
		assertEquals(Boolean.TRUE, RemotePreferenceStore.merge(Collections.emptyMap(), stored).get(RemotePreferenceStore.KEY_MARKDOWN));
		assertEquals(Boolean.FALSE, RemotePreferenceStore.merge(
				Collections.singletonMap(RemotePreferenceStore.KEY_MARKDOWN, false), stored).get(RemotePreferenceStore.KEY_MARKDOWN));
	}

	@Test public void freshInstallPreservesExistingRemoteTrueChoicesOnFirstSync() {
		FakePreferences local = new FakePreferences();
		FakePreferences remote = new FakePreferences();
		remote.values.put(RemotePreferenceStore.SCHEMA_VERSION_KEY, RemotePreferenceStore.CURRENT_SCHEMA_VERSION);
		remote.values.put(RemotePreferenceStore.KEY_IMAGE_PREVIEW, true);
		remote.values.put(RemotePreferenceStore.KEY_IMAGE_PREVIEW_LARGE, true);
		remote.values.put(RemotePreferenceStore.KEY_MARKDOWN, true);
		remote.values.put(RemotePreferenceStore.KEY_PRESERVE_EMOJI, true);
		remote.values.put(RemotePreferenceStore.KEY_CLAWBOT_FORWARD, true);

		RemotePreferenceStore.initializeLocalDefaults(local.preferences());
		assertTrue(local.values.isEmpty());

		RemotePreferenceStore.synchronize(local.preferences(), remote.preferences());
		assertEquals(Boolean.TRUE, local.values.get(RemotePreferenceStore.KEY_IMAGE_PREVIEW));
		assertEquals(Boolean.TRUE, local.values.get(RemotePreferenceStore.KEY_IMAGE_PREVIEW_LARGE));
		assertEquals(Boolean.TRUE, local.values.get(RemotePreferenceStore.KEY_MARKDOWN));
		assertEquals(Boolean.TRUE, local.values.get(RemotePreferenceStore.KEY_PRESERVE_EMOJI));
		assertEquals(Boolean.TRUE, local.values.get(RemotePreferenceStore.KEY_CLAWBOT_FORWARD));
		assertEquals(Boolean.TRUE, remote.values.get(RemotePreferenceStore.KEY_MARKDOWN));
		assertEquals(RemotePreferenceStore.CURRENT_SCHEMA_VERSION, local.values.get(RemotePreferenceStore.SCHEMA_VERSION_KEY));
	}

	@Test public void freshInstallDoesNotBlockLegacyRemoteSchemaMigration() {
		FakePreferences local = new FakePreferences();
		FakePreferences remote = new FakePreferences();
		remote.values.put(RemotePreferenceStore.SCHEMA_VERSION_KEY, 4);
		remote.values.put(RemotePreferenceStore.KEY_IMAGE_PREVIEW, true);
		remote.values.put(RemotePreferenceStore.KEY_MARKDOWN, true);

		RemotePreferenceStore.initializeLocalDefaults(local.preferences());
		assertFalse(local.values.containsKey(RemotePreferenceStore.SCHEMA_VERSION_KEY));

		RemotePreferenceStore.synchronize(local.preferences(), remote.preferences());
		assertEquals(Boolean.TRUE, local.values.get(RemotePreferenceStore.KEY_IMAGE_PREVIEW));
		assertEquals(Boolean.FALSE, local.values.get(RemotePreferenceStore.KEY_MARKDOWN));
		assertEquals(Boolean.FALSE, remote.values.get(RemotePreferenceStore.KEY_MARKDOWN));
		assertEquals(Boolean.FALSE, remote.values.get(RemotePreferenceStore.KEY_PRESERVE_EMOJI));
		assertEquals(RemotePreferenceStore.CURRENT_SCHEMA_VERSION, remote.values.get(RemotePreferenceStore.SCHEMA_VERSION_KEY));
	}

	@Test public void legacyLocalInstallStillMigratesAndPurgesObsoleteKeys() {
		FakePreferences local = new FakePreferences();
		local.values.put(RemotePreferenceStore.KEY_ENABLED, false);
		local.values.put("MIUIDecorator.enabled", true);

		RemotePreferenceStore.initializeLocalDefaults(local.preferences());
		assertEquals(Boolean.FALSE, local.values.get(RemotePreferenceStore.KEY_ENABLED));
		assertEquals(Boolean.FALSE, local.values.get(RemotePreferenceStore.KEY_IMAGE_PREVIEW));
		assertFalse(local.values.containsKey("MIUIDecorator.enabled"));
		assertEquals(RemotePreferenceStore.CURRENT_SCHEMA_VERSION, local.values.get(RemotePreferenceStore.SCHEMA_VERSION_KEY));
	}

	private static final class FakePreferences {
		final Map<String, Object> values = new HashMap<>();

		SharedPreferences preferences() {
			return (SharedPreferences) Proxy.newProxyInstance(getClass().getClassLoader(),
					new Class<?>[] { SharedPreferences.class }, (proxy, method, args) -> {
						switch (method.getName()) {
							case "contains": return values.containsKey(args[0]);
							case "getBoolean": {
								Object v = values.get(args[0]);
								return v instanceof Boolean ? v : args[1];
							}
							case "getInt": {
								Object v = values.get(args[0]);
								return v instanceof Integer ? v : args[1];
							}
							case "getString": {
								Object v = values.get(args[0]);
								if (v == null) return args[1];
								if (v instanceof String) return v;
								throw new ClassCastException(v.getClass().getName());
							}
							case "getAll": return new HashMap<>(values);
							case "edit": return editor();
							default: throw new UnsupportedOperationException(method.getName());
						}
					});
		}

		SharedPreferences.Editor editor() {
			Map<String, Object> changes = new HashMap<>();
			return (SharedPreferences.Editor) Proxy.newProxyInstance(getClass().getClassLoader(),
					new Class<?>[] { SharedPreferences.Editor.class }, (proxy, method, args) -> {
						switch (method.getName()) {
							case "putBoolean":
							case "putInt":
							case "putString":
								changes.put((String) args[0], args[1]);
								return proxy;
							case "remove":
								changes.put((String) args[0], REMOVED);
								return proxy;
							case "apply":
								for (Map.Entry<String, Object> entry : changes.entrySet()) {
									if (entry.getValue() == REMOVED) values.remove(entry.getKey());
									else values.put(entry.getKey(), entry.getValue());
								}
								return null;
							default: throw new UnsupportedOperationException(method.getName());
						}
					});
		}

		private static final Object REMOVED = new Object();
	}
}
