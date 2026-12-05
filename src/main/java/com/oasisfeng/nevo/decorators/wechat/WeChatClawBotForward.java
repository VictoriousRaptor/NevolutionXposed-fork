package com.oasisfeng.nevo.decorators.wechat;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.util.Log;

import com.oasisfeng.nevo.xposed.BuildConfig;
import com.oasisfeng.nevo.xposed.compat.XC_MethodHook;
import com.oasisfeng.nevo.xposed.compat.XposedBridge;

import java.lang.reflect.Executable;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.List;
import java.util.function.BooleanSupplier;
import java.util.function.Predicate;

import io.github.libxposed.api.XposedInterface;

/** Keeps the native ClawBot entry available in WeChat's forwarding picker. */
public final class WeChatClawBotForward {
    private static final String TAG = "WeChat.ClawBotForward";
    private static final String HEADER = "com.tencent.mm.ui.mvvm.uic.conversation.recent.d0";
    private static final String ENTRANCE_CONFIG =
            "com.tencent.mm.repairer.config.chatbot.RepairerConfigShowWeClawBotEntrance";
    static final String ACTIONS = "key_intent_action_uic_list";
    static final String ENTRY = "KEY_IS_SUPPORT_FORWARD_TO_CLAWBOT";

    private WeChatClawBotForward() {}

    record Profile(String headerMethod, String state, String forwardAction, String gateOwner, String gateMethod,
                   String configOwner, String configMethod, String configParameter) {}

    private static final Profile PHONE = new Profile("H7", "lt5.n0", "r90.b0", "om0.p3", "Zj",
            "ud2.d", "Xj", "jf5.e");
    private static final Profile TABLET = new Profile("J7", "fs5.n0", "o80.b0", "jl0.p3", "Wj",
            "rc2.d", "Vj", "ee5.e");

    static Profile profile(String version, long code) {
        if (!"8.0.80".equals(version)) return null;
        if (code == 3200 || code == 3202) return PHONE;
        if (code == 3220) return TABLET;
        return null;
    }

    record Resolved(Method header, Method activity, Method gate, Method config, Class<?> entranceConfig) {}

    static Resolved resolve(Profile profile, ClassLoader loader) throws ReflectiveOperationException {
        Class<?> header = Class.forName(HEADER, false, loader);
        Method render = instanceMethod(header, profile.headerMethod(), void.class,
                Class.forName(profile.state(), false, loader), boolean.class);
        Method activity = header.getMethod("getActivity");
        Class<?> appCompatActivity = Class.forName("androidx.appcompat.app.AppCompatActivity", false, loader);
        checkInstanceMethod(activity, appCompatActivity);
        Method gate = instanceMethod(Class.forName(profile.gateOwner(), false, loader),
                profile.gateMethod(), boolean.class);
        Class<?> configParameter = Class.forName(profile.configParameter(), false, loader);
        Class<?> entranceConfig = Class.forName(ENTRANCE_CONFIG, false, loader).asSubclass(configParameter);
        Method config = instanceMethod(Class.forName(profile.configOwner(), false, loader),
                profile.configMethod(), int.class, configParameter, boolean.class);
        return new Resolved(render, activity, gate, config, entranceConfig);
    }

    public static void install(Context context, ClassLoader loader, BooleanSupplier enabled,
                               Predicate<Executable> deoptimize) {
        XposedInterface.HookHandle headerHook = null;
        try {
            WeChatProfileSelector.BuildId build = WeChatProfileSelector.BuildId.ofWeChat(context);
            Profile profile = profile(build.versionName, build.versionCode);
            if (profile == null) return;
            Resolved methods = resolve(profile, loader);
            // Keep the config read hookable even if WeChat has inlined it into the visibility gate.
            if (!deoptimize.test(methods.gate())) throw new IllegalStateException("ClawBot gate deoptimization failed");
            headerHook = XposedBridge.hookMethod(methods.header(), new XC_MethodHook() {
                @Override protected void beforeHookedMethod(MethodHookParam param) throws ReflectiveOperationException {
                    if (!enabled.getAsBoolean()) return;
                    Activity activity = (Activity) methods.activity().invoke(param.thisObject);
                    if (restoreEntryFlag(activity.getIntent(), profile.forwardAction()) && BuildConfig.DEBUG)
                        Log.d(TAG, "stage=entry_flag_restored");
                }
            });
            XposedBridge.hookMethod(methods.config(), new XC_MethodHook() {
                @Override protected void afterHookedMethod(MethodHookParam param) {
                    if (param.hasThrowable() || param.args[0].getClass() != methods.entranceConfig()
                            || !enabled.getAsBoolean() || (int) param.getResult() == 1) return;
                    param.setResult(1);
                    if (BuildConfig.DEBUG) Log.d(TAG, "stage=entrance_config_enabled");
                }
            });
            Log.i(TAG, "stage=ready version=" + build.versionName + "/" + build.versionCode);
        } catch (Throwable failure) {
            XposedBridge.rethrowFrameworkError(failure);
            if (headerHook != null) headerHook.unhook();
            Log.w(TAG, "stage=unavailable type=" + failure.getClass().getSimpleName());
        }
    }

    static boolean restoreEntryFlag(Intent intent, String forwardAction) {
        List<String> actions = intent.getStringArrayListExtra(ACTIONS);
        if (actions == null || !actions.contains(forwardAction) || intent.getBooleanExtra(ENTRY, false)) return false;
        intent.putExtra(ENTRY, true);
        return true;
    }

    private static Method instanceMethod(Class<?> owner, String name, Class<?> returns, Class<?>... args)
            throws NoSuchMethodException {
        Method method = owner.getDeclaredMethod(name, args);
        checkInstanceMethod(method, returns);
        return method;
    }

    private static void checkInstanceMethod(Method method, Class<?> returns) throws NoSuchMethodException {
        if (method.getReturnType() != returns || Modifier.isStatic(method.getModifiers())
                || Modifier.isAbstract(method.getModifiers()))
            throw new NoSuchMethodException(method.toString());
    }
}
