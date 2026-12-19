package com.oasisfeng.nevo.xposed;

import android.content.SharedPreferences;

import com.oasisfeng.nevo.decorators.wechat.NotificationAppearanceHooks;
import com.oasisfeng.nevo.decorators.wechat.NotificationMarkdownHooks;
import com.oasisfeng.nevo.decorators.wechat.WeChatClawBotForward;
import com.oasisfeng.nevo.decorators.wechat.WeChatClawBotSummary;
import com.oasisfeng.nevo.decorators.wechat.WeChatDecorator;
import com.oasisfeng.nevo.decorators.wechat.WeChatEmojiHooks;
import com.oasisfeng.nevo.decorators.wechat.WeChatKeyboardHooks;

import org.junit.Test;

import java.util.Collections;
import java.util.HashMap;
import java.util.Map;
import java.util.Set;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class MainHookStartupGateTest {
    @Test public void defaultsEnableOnlyMainNotificationEnhancement() {
        RemotePreferenceStore.StartupFlags flags = RemotePreferenceStore.readStartupFlags(null);
        assertTrue(flags.notification());
        assertFalse(flags.markdown());
        assertFalse(flags.preserveEmoji());
        assertFalse(flags.clawBot());
        assertFalse(flags.keyboard());
        assertFalse(flags.quickReplySemantic());
        assertTrue(flags.anyWeChatHook());
    }

    @Test public void disablesDependentHooksWhenNotificationEnhancementIsOff() {
        Map<String, Boolean> values = new HashMap<>();
        values.put(RemotePreferenceStore.KEY_ENABLED, false);
        values.put(RemotePreferenceStore.KEY_MARKDOWN, true);
        values.put(RemotePreferenceStore.KEY_PRESERVE_EMOJI, true);
        values.put(RemotePreferenceStore.KEY_CLAWBOT_FORWARD, false);
        values.put(RemotePreferenceStore.KEY_PHYSICAL_KEYBOARD_ENTER_IME, false);
        values.put(RemotePreferenceStore.KEY_QUICK_REPLY_SEMANTIC, true);

        RemotePreferenceStore.StartupFlags flags = RemotePreferenceStore.readStartupFlags(new MapPreferences(values));
        assertFalse(flags.notification());
        assertFalse(flags.markdown());
        assertFalse(flags.preserveEmoji());
        assertFalse(flags.clawBot());
        assertFalse(flags.keyboard());
        assertFalse(flags.quickReplySemantic());
        assertFalse(flags.anyWeChatHook());
    }

    @Test public void keepsIndependentTogglesActiveWhenNotificationEnhancementIsOff() {
        Map<String, Boolean> values = new HashMap<>();
        values.put(RemotePreferenceStore.KEY_ENABLED, false);
        values.put(RemotePreferenceStore.KEY_CLAWBOT_FORWARD, true);
        values.put(RemotePreferenceStore.KEY_PHYSICAL_KEYBOARD_ENTER_IME, true);

        RemotePreferenceStore.StartupFlags flags = RemotePreferenceStore.readStartupFlags(new MapPreferences(values));
        assertFalse(flags.notification());
        assertFalse(flags.markdown());
        assertFalse(flags.preserveEmoji());
        assertTrue(flags.clawBot());
        assertTrue(flags.keyboard());
        assertTrue(flags.anyWeChatHook());
    }

    @Test public void enablesAllFlagsWhenConfigured() {
        Map<String, Boolean> values = new HashMap<>();
        values.put(RemotePreferenceStore.KEY_ENABLED, true);
        values.put(RemotePreferenceStore.KEY_MARKDOWN, true);
        values.put(RemotePreferenceStore.KEY_PRESERVE_EMOJI, true);
        values.put(RemotePreferenceStore.KEY_CLAWBOT_FORWARD, true);
        values.put(RemotePreferenceStore.KEY_PHYSICAL_KEYBOARD_ENTER_IME, true);
        values.put(RemotePreferenceStore.KEY_QUICK_REPLY, true);
        values.put(RemotePreferenceStore.KEY_QUICK_REPLY_SEMANTIC, true);

        RemotePreferenceStore.StartupFlags flags = RemotePreferenceStore.readStartupFlags(new MapPreferences(values));
        assertTrue(flags.notification());
        assertTrue(flags.markdown());
        assertTrue(flags.preserveEmoji());
        assertTrue(flags.clawBot());
        assertTrue(flags.keyboard());
        assertTrue(flags.quickReplySemantic());
        assertTrue(flags.anyWeChatHook());
    }

    @Test public void semanticQuickRepliesRequireTheParentQuickReplySetting() {
        Map<String, Boolean> values = Map.of(RemotePreferenceStore.KEY_ENABLED, true,
                RemotePreferenceStore.KEY_QUICK_REPLY, false, RemotePreferenceStore.KEY_QUICK_REPLY_SEMANTIC, true,
                RemotePreferenceStore.KEY_QUICK_REPLY_SEMANTIC_DIRECT_SEND, true);
        assertFalse(RemotePreferenceStore.readStartupFlags(new MapPreferences(values)).quickReplySemantic());
    }

    @Test public void smartReplyOptionsDoNotPreloadTheSemanticModelOrEnableClawBotHooks() {
        Map<String, Boolean> values = Map.of(RemotePreferenceStore.KEY_QUICK_REPLY_CLAWBOT, true,
                RemotePreferenceStore.KEY_QUICK_REPLY_SEMANTIC_DIRECT_SEND, true,
                RemotePreferenceStore.KEY_HIDE_SERVICE_ACCOUNT_REPLY, true);
        RemotePreferenceStore.StartupFlags flags = RemotePreferenceStore.readStartupFlags(new MapPreferences(values));
        assertTrue(flags.notification());
        assertFalse(flags.quickReplySemantic());
        assertFalse(flags.clawBot());
    }

    @Test public void installersSkipWithoutTouchingDependenciesWhenDisabledOrNull() {
        NotificationMarkdownHooks.install(null, () -> false, "com.android.systemui", m -> {
            throw new AssertionError("Markdown deoptimize should not run when disabled");
        });
        NotificationMarkdownHooks.install(null, null, "com.android.systemui", m -> {
            throw new AssertionError("Markdown deoptimize should not run when enabled is null");
        });
        NotificationAppearanceHooks.install(() -> false, "com.android.systemui", m -> {
            throw new AssertionError("Appearance deoptimize should not run when disabled");
        });
        NotificationAppearanceHooks.install(null, "com.android.systemui", m -> {
            throw new AssertionError("Appearance deoptimize should not run when enabled is null");
        });
        WeChatEmojiHooks.install(null, null, () -> false, m -> {
            throw new AssertionError("Emoji deoptimize should not run when disabled");
        }, null, null);
        WeChatEmojiHooks.install(null, null, null, m -> {
            throw new AssertionError("Emoji deoptimize should not run when enabled is null");
        }, null, null);
        invokeDisabledInstall(WeChatClawBotForward.class, () -> false);
        invokeDisabledInstall(WeChatClawBotForward.class, null);
        invokeDisabledInstall(WeChatClawBotSummary.class, () -> false);
        invokeDisabledInstall(WeChatClawBotSummary.class, null);
        WeChatKeyboardHooks.install(MainHookStartupGateTest.class.getClassLoader(), () -> false, WeChatDecorator.WECHAT_PACKAGE);
        WeChatKeyboardHooks.install(MainHookStartupGateTest.class.getClassLoader(), null, WeChatDecorator.WECHAT_PACKAGE);
    }

    private static void invokeDisabledInstall(Class<?> target, java.util.function.BooleanSupplier enabled) {
        for (java.lang.reflect.Method method : target.getDeclaredMethods()) {
            if ("install".equals(method.getName()) && method.getParameterCount() == 4) {
                try {
                    method.invoke(null, null, null, enabled, null);
                    return;
                } catch (ReflectiveOperationException e) {
                    throw new AssertionError(e);
                }
            }
        }
        throw new AssertionError("Missing install method on " + target.getName());
    }

    private static final class MapPreferences implements SharedPreferences {
        private final Map<String, Boolean> values;

        MapPreferences(Map<String, Boolean> values) {
            this.values = values;
        }

        @Override public Map<String, ?> getAll() { return values; }
        @Override public String getString(String key, String defValue) { return defValue; }
        @Override public Set<String> getStringSet(String key, Set<String> defValues) { return defValues; }
        @Override public int getInt(String key, int defValue) { return defValue; }
        @Override public long getLong(String key, long defValue) { return defValue; }
        @Override public float getFloat(String key, float defValue) { return defValue; }
        @Override public boolean getBoolean(String key, boolean defValue) {
            Boolean value = values.get(key);
            return value != null ? value : defValue;
        }
        @Override public boolean contains(String key) { return values.containsKey(key); }
        @Override public Editor edit() { throw new UnsupportedOperationException(); }
        @Override public void registerOnSharedPreferenceChangeListener(OnSharedPreferenceChangeListener listener) {}
        @Override public void unregisterOnSharedPreferenceChangeListener(OnSharedPreferenceChangeListener listener) {}
    }
}
