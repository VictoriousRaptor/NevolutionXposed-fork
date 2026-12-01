package com.oasisfeng.nevo.decorators.wechat;

import android.content.Context;
import android.os.Bundle;
import android.view.InputDevice;
import android.view.KeyCharacterMap;
import android.view.KeyEvent;
import android.view.View;
import android.widget.EditText;
import android.widget.FrameLayout;

import com.oasisfeng.nevo.xposed.compat.XC_MethodHook.MethodHookParam;
import com.tencent.mm.pluginsdk.ui.chat.ChatFooter;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;

import java.lang.reflect.Method;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 28, manifest = Config.NONE)
public class WeChatKeyboardHooksTest {
    @Test public void bypassesPhysicalEnterAndNumpadEnterAcrossDownRepeatAndUp() {
        EditText editor = chatEditText();
        WeChatKeyboardHooks.PreImeBypassHook hook = new WeChatKeyboardHooks.PreImeBypassHook(() -> true, null);
        int[] keyCodes = { KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_NUMPAD_ENTER };
        int[][] actionRepeats = {
                { KeyEvent.ACTION_DOWN, 0 },
                { KeyEvent.ACTION_DOWN, 2 },
                { KeyEvent.ACTION_UP, 0 }
        };
        for (int keyCode : keyCodes) {
            for (int[] pair : actionRepeats) {
                MethodHookParam param = invoke(hook, editor, keyCode,
                        physicalEvent(pair[0], keyCode, pair[1], 0, 7, 0));
                assertEquals("Expected bypass for keyCode=" + keyCode + " action=" + pair[0],
                        Boolean.FALSE, param.getResult());
                assertFalse(param.hasThrowable());
            }
        }
    }

    @Test public void bypassesShiftCtrlAndLockKeyCombinationsButLeavesAltMetaAlone() {
        EditText editor = chatEditText();
        WeChatKeyboardHooks.PreImeBypassHook hook = new WeChatKeyboardHooks.PreImeBypassHook(() -> true, null);

        int[] allowedMeta = {
                0,
                KeyEvent.META_SHIFT_ON,
                KeyEvent.META_SHIFT_ON | KeyEvent.META_SHIFT_LEFT_ON,
                KeyEvent.META_SHIFT_ON | KeyEvent.META_SHIFT_RIGHT_ON,
                KeyEvent.META_CTRL_ON,
                KeyEvent.META_CTRL_ON | KeyEvent.META_CTRL_LEFT_ON,
                KeyEvent.META_CTRL_ON | KeyEvent.META_SHIFT_ON,
                KeyEvent.META_CAPS_LOCK_ON,
                KeyEvent.META_NUM_LOCK_ON,
                KeyEvent.META_SCROLL_LOCK_ON,
                KeyEvent.META_CAPS_LOCK_ON | KeyEvent.META_NUM_LOCK_ON | KeyEvent.META_SHIFT_ON
        };
        for (int meta : allowedMeta) {
            MethodHookParam param = invoke(hook, editor, KeyEvent.KEYCODE_ENTER,
                    physicalEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_ENTER, 0, meta, 3, 0));
            assertEquals("Expected bypass for meta=" + meta, Boolean.FALSE, param.getResult());
        }

        int[] disallowedMeta = {
                KeyEvent.META_ALT_ON,
                KeyEvent.META_ALT_ON | KeyEvent.META_ALT_LEFT_ON,
                KeyEvent.META_META_ON,
                KeyEvent.META_META_ON | KeyEvent.META_META_LEFT_ON,
                KeyEvent.META_SYM_ON,
                KeyEvent.META_FUNCTION_ON,
                KeyEvent.META_ALT_ON | KeyEvent.META_SHIFT_ON,
                KeyEvent.META_META_ON | KeyEvent.META_CTRL_ON
        };
        for (int meta : disallowedMeta) {
            MethodHookParam param = invoke(hook, editor, KeyEvent.KEYCODE_ENTER,
                    physicalEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_ENTER, 0, meta, 3, 0));
            assertNull("Expected no bypass for meta=" + meta, param.getResult());
        }
    }

    @Test public void preservesBackAndOtherKeysWithoutInterference() {
        EditText editor = chatEditText();
        WeChatKeyboardHooks.PreImeBypassHook hook = new WeChatKeyboardHooks.PreImeBypassHook(() -> true, null);
        for (int keyCode : new int[] { KeyEvent.KEYCODE_BACK, KeyEvent.KEYCODE_A, KeyEvent.KEYCODE_DEL }) {
            MethodHookParam param = invoke(hook, editor, keyCode,
                    physicalEvent(KeyEvent.ACTION_DOWN, keyCode, 0, 0, 5, 0));
            assertNull(param.getResult());
            assertFalse(param.hasThrowable());
        }
    }

    @Test public void ignoresSoftKeyboardAndNullEventsWhileAcceptingBuiltInAndExternalHardware() {
        EditText editor = chatEditText();
        WeChatKeyboardHooks.PreImeBypassHook hook = new WeChatKeyboardHooks.PreImeBypassHook(() -> true, null);

        MethodHookParam builtInHardware = invoke(hook, editor, KeyEvent.KEYCODE_ENTER,
                physicalEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_ENTER, 0, 0, 0, 0));
        assertEquals(Boolean.FALSE, builtInHardware.getResult());

        MethodHookParam virtualDevice = invoke(hook, editor, KeyEvent.KEYCODE_ENTER,
                physicalEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_ENTER, 0, 0,
                        KeyCharacterMap.VIRTUAL_KEYBOARD, 0));
        assertNull(virtualDevice.getResult());

        MethodHookParam softFlag = invoke(hook, editor, KeyEvent.KEYCODE_ENTER,
                physicalEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_ENTER, 0, 0, 5,
                        KeyEvent.FLAG_SOFT_KEYBOARD));
        assertNull(softFlag.getResult());

        MethodHookParam nullEvent = invoke(hook, editor, KeyEvent.KEYCODE_ENTER, null);
        assertNull(nullEvent.getResult());
    }

    @Test public void ignoresNonChatEditTextsSuchAsSearchBoxes() {
        Context context = RuntimeEnvironment.getApplication();
        FrameLayout otherContainer = new FrameLayout(context);
        EditText searchBox = new EditText(context);
        otherContainer.addView(searchBox);

        WeChatKeyboardHooks.PreImeBypassHook hook = new WeChatKeyboardHooks.PreImeBypassHook(() -> true, null);
        MethodHookParam param = invoke(hook, searchBox, KeyEvent.KEYCODE_ENTER,
                physicalEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_ENTER, 0, 0, 7, 0));
        assertNull(param.getResult());
    }

    @Test public void recognizesChatEditorViaCustomViewExtrasOrChatFooterAncestorFallback() {
        Context context = RuntimeEnvironment.getApplication();
        CustomEditorFixture customEditor = new CustomEditorFixture(context);
        customEditor.extras.putBoolean(WeChatKeyboardHooks.EXTRA_IS_CHAT_EDITOR, true);
        Method getInputExtras = WeChatKeyboardHooks.resolveGetInputExtras(CustomEditorFixture.class);
        assertNotNull(getInputExtras);

        WeChatKeyboardHooks.PreImeBypassHook customHook =
                new WeChatKeyboardHooks.PreImeBypassHook(() -> true, getInputExtras);
        MethodHookParam viaExtras = invoke(customHook, customEditor, KeyEvent.KEYCODE_ENTER,
                physicalEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_ENTER, 0, 0, 7, 0));
        assertEquals(Boolean.FALSE, viaExtras.getResult());

        // Fallback via ChatFooter view hierarchy even when IS_CHAT_EDITOR extra is absent.
        ChatFooter footer = new ChatFooter(context);
        FrameLayout wrapper = new FrameLayout(context);
        EditText editorWithoutExtra = new EditText(context);
        wrapper.addView(editorWithoutExtra);
        footer.addView(wrapper);

        WeChatKeyboardHooks.PreImeBypassHook footerHook = new WeChatKeyboardHooks.PreImeBypassHook(() -> true, null);
        MethodHookParam viaHierarchy = invoke(footerHook, editorWithoutExtra, KeyEvent.KEYCODE_ENTER,
                physicalEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_ENTER, 0, 0, 7, 0));
        assertEquals(Boolean.FALSE, viaHierarchy.getResult());
    }

    @Test public void settingToggleAppliesDynamicallyAndFailuresFallBackSafely() {
        Context context = RuntimeEnvironment.getApplication();
        EditText editor = chatEditText();
        AtomicBoolean enabled = new AtomicBoolean(false);
        WeChatKeyboardHooks.PreImeBypassHook hook = new WeChatKeyboardHooks.PreImeBypassHook(enabled::get, null);

        MethodHookParam disabled = invoke(hook, editor, KeyEvent.KEYCODE_ENTER,
                physicalEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_ENTER, 0, 0, 7, 0));
        assertNull(disabled.getResult());

        enabled.set(true);
        MethodHookParam active = invoke(hook, editor, KeyEvent.KEYCODE_ENTER,
                physicalEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_ENTER, 0, 0, 7, 0));
        assertEquals(Boolean.FALSE, active.getResult());

        enabled.set(false);
        MethodHookParam disabledAgain = invoke(hook, editor, KeyEvent.KEYCODE_ENTER,
                physicalEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_ENTER, 0, 0, 7, 0));
        assertNull(disabledAgain.getResult());

        // Throwing custom getInputExtras falls back to ChatFooter ancestor check without crashing.
        ChatFooter footer = new ChatFooter(context);
        ThrowingCustomEditorFixture throwingEditor = new ThrowingCustomEditorFixture(context);
        footer.addView(throwingEditor);
        Method throwingExtras = WeChatKeyboardHooks.resolveGetInputExtras(ThrowingCustomEditorFixture.class);
        WeChatKeyboardHooks.PreImeBypassHook fallbackHook =
                new WeChatKeyboardHooks.PreImeBypassHook(() -> true, throwingExtras);
        MethodHookParam recovered = invoke(fallbackHook, throwingEditor, KeyEvent.KEYCODE_ENTER,
                physicalEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_ENTER, 0, 0, 7, 0));
        assertEquals(Boolean.FALSE, recovered.getResult());

        WeChatKeyboardHooks.PreImeBypassHook throwingToggleHook =
                new WeChatKeyboardHooks.PreImeBypassHook(() -> { throw new IllegalStateException("pref unavailable"); }, null);
        MethodHookParam safe = invoke(throwingToggleHook, editor, KeyEvent.KEYCODE_ENTER,
                physicalEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_ENTER, 0, 0, 7, 0));
        assertNull(safe.getResult());
        assertFalse(safe.hasThrowable());
    }

    @Test public void verifiesExactDeclaredOnKeyPreImeAndGetInputExtrasSignatures() throws Exception {
        Method valid = WeChatKeyboardHooks.resolveOnKeyPreIme(ValidEditorSignature.class);
        assertEquals("onKeyPreIme", valid.getName());
        assertEquals(boolean.class, valid.getReturnType());

        assertThrows(NoSuchMethodException.class, () -> WeChatKeyboardHooks.resolveOnKeyPreIme(InheritedOnlyEditor.class));
        assertThrows(NoSuchMethodException.class, () -> WeChatKeyboardHooks.resolveOnKeyPreIme(StaticPreImeEditor.class));
        assertThrows(NoSuchMethodException.class, () -> WeChatKeyboardHooks.resolveOnKeyPreIme(AbstractPreImeEditor.class));
        assertThrows(NoSuchMethodException.class, () -> WeChatKeyboardHooks.resolveOnKeyPreIme(WrongReturnPreImeEditor.class));

        assertNotNull(WeChatKeyboardHooks.resolveGetInputExtras(CustomEditorFixture.class));
        assertNull(WeChatKeyboardHooks.resolveGetInputExtras(WrongInputExtrasFixture.class));
    }

    private static EditText chatEditText() {
        EditText editor = new EditText(RuntimeEnvironment.getApplication());
        editor.getInputExtras(true).putBoolean(WeChatKeyboardHooks.EXTRA_IS_CHAT_EDITOR, true);
        return editor;
    }

    private static KeyEvent physicalEvent(int action, int keyCode, int repeat, int metaState, int deviceId, int flags) {
        return new KeyEvent(100L, 100L, action, keyCode, repeat, metaState, deviceId, 0, flags,
                InputDevice.SOURCE_KEYBOARD);
    }

    private static MethodHookParam invoke(WeChatKeyboardHooks.PreImeBypassHook hook, Object target,
                                          int keyCode, KeyEvent event) {
        MethodHookParam param = new MethodHookParam();
        param.thisObject = target;
        param.args = new Object[] { keyCode, event };
        hook.beforeHookedMethod(param);
        return param;
    }

    private static class BaseCustomView extends View {
        final Bundle extras = new Bundle();

        BaseCustomView(Context context) { super(context); }

        public Bundle getInputExtras(boolean create) { return extras; }
    }

    private static class CustomEditorFixture extends BaseCustomView {
        CustomEditorFixture(Context context) { super(context); }
    }

    private static class ThrowingCustomEditorFixture extends View {
        ThrowingCustomEditorFixture(Context context) { super(context); }

        public Bundle getInputExtras(boolean create) { throw new IllegalStateException("unavailable"); }
    }

    private static class ValidEditorSignature {
        public boolean onKeyPreIme(int keyCode, KeyEvent event) { return false; }
    }

    private static class InheritedOnlyEditor extends ValidEditorSignature {}

    private static class StaticPreImeEditor {
        public static boolean onKeyPreIme(int keyCode, KeyEvent event) { return false; }
    }

    private abstract static class AbstractPreImeEditor {
        public abstract boolean onKeyPreIme(int keyCode, KeyEvent event);
    }

    private static class WrongReturnPreImeEditor {
        public Boolean onKeyPreIme(int keyCode, KeyEvent event) { return Boolean.FALSE; }
    }

    private static class WrongInputExtrasFixture {
        public static Bundle getInputExtras(boolean create) { return null; }
    }
}
