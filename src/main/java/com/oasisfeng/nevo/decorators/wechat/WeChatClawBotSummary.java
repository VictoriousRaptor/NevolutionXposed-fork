package com.oasisfeng.nevo.decorators.wechat;

import android.content.Context;
import android.util.Log;

import com.oasisfeng.nevo.xposed.BuildConfig;
import com.oasisfeng.nevo.xposed.compat.XposedBridge;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.ArrayList;
import java.util.List;
import java.util.function.BooleanSupplier;

import io.github.libxposed.api.XposedInterface;

/** Suppresses companion summaries and preserves forwarded text bodies. */
public final class WeChatClawBotSummary {
    private static final String TAG = "WeChat.ClawBotSummary";
    private static final String APP_MESSAGE = "com.tencent.mm.pluginsdk.model.app.";
    private static final int MERGED_RECORD_TYPE = 19;

    private WeChatClawBotSummary() {}

    record Profile(String service, String sendAlongside, String prepareAlongside, String sendSummary,
                   String recordTask, String recordPrepare, String callback, String appContent, String appPolicy) {}

    private static final Profile PHONE = new Profile("oz.a", "Kj", "Lj", "Mj",
            "kw.u", "C", "ob6.l", "dz0.r", "ms3.p");
    private static final Profile TABLET = new Profile("ny.a", "Hj", "Ij", "Jj",
            "jv.u", "H", "eb6.l", "xx0.r", "hr3.p");

    static Profile profile(String version, long code) {
        if (WeChatClawBotForward.profile(version, code) == null) return null;
        return code == 3220 ? TABLET : PHONE;
    }

    record Resolved(Method sendAlongside, Method prepareAlongside, Method sendSummary, Method recordPrepare,
                    Method appSend, Field appRecipient, Field appMessage, Field appType,
                    Method summaryReplacesAppMessage) {
        Route appRoute(Object params) throws ReflectiveOperationException {
            int type = appType.getInt(appMessage.get(params));
            return type != MERGED_RECORD_TYPE && !(boolean) summaryReplacesAppMessage.invoke(null, type)
                    ? Route.APP_PAYLOAD : Route.NATIVE;
        }
    }

    static Resolved resolve(Profile profile, ClassLoader loader) throws ReflectiveOperationException {
        Class<?> service = Class.forName(profile.service(), false, loader);
        Class<?> record = Class.forName(profile.recordTask(), false, loader);
        Class<?> callback = Class.forName(profile.callback(), false, loader);
        Class<?> continuation = Class.forName("kotlin.coroutines.Continuation", false, loader);
        Class<?> appLogic = Class.forName(APP_MESSAGE + "k0", false, loader);
        Class<?> params = Class.forName(APP_MESSAGE + "s0", false, loader);
        Class<?> content = Class.forName(profile.appContent(), false, loader);
        Class<?> appPolicy = Class.forName(profile.appPolicy(), false, loader);
        return new Resolved(
                method(service, profile.sendAlongside(), void.class, false,
                        String.class, String.class, String.class, long.class),
                method(service, profile.prepareAlongside(), boolean.class, false,
                        String.class, String.class, long.class, String.class, long.class),
                method(service, profile.sendSummary(), boolean.class, false,
                        String.class, String.class, long.class, String.class),
                method(record, profile.recordPrepare(), Object.class, false, callback, continuation),
                method(appLogic, "W", boolean.class, true, params),
                field(params, "b", String.class), field(params, "a", content), field(content, "i", int.class),
                method(appPolicy, "c", boolean.class, true, int.class));
    }

    record TextResolved(Method format, Method byReference, Method byMessage, Method multiForward,
                        Method send, Method build, Field recipient, Method isText, Method content,
                        Method direction, Method talker, Method isGroup, Method forwardBody) {
        String replacement(Route route, Object message) throws ReflectiveOperationException {
            if (route == Route.NATIVE || message == null || !(boolean) isText.invoke(message)) return null;
            // Let the native sender fall back to the body it already prepared.
            if (route == Route.TEXT_PREPARED) return "";
            String body = (String) content.invoke(message);
            int sender = (int) direction.invoke(message);
            boolean group = (boolean) isGroup.invoke(null, talker.invoke(message));
            return (String) forwardBody.invoke(null, body, sender, group);
        }
    }

    static TextResolved resolveText(Profile profile, ClassLoader loader) throws ReflectiveOperationException {
        boolean tablet = profile == TABLET;
        Class<?> service = Class.forName(profile.service(), false, loader);
        Class<?> message = Class.forName("com.tencent.mm.storage.f9", false, loader);
        Class<?> contact = Class.forName("com.tencent.mm.storage.z3", false, loader);
        Class<?> appCompat = Class.forName("androidx.appcompat.app.AppCompatActivity", false, loader);
        Class<?> forward = Class.forName("com.tencent.mm.ui.chatting.f5", false, loader);
        Class<?> callback = Class.forName(tablet ? "eb6.a" : "ob6.a", false, loader);
        Class<?> sendManager = Class.forName(tablet ? "lt5.d5" : "ru5.d5", false, loader);
        Class<?> sendParams = Class.forName(tablet ? "q61.s1" : "w71.s1", false, loader);
        Class<?> sendTask = Class.forName(tablet ? "q61.n1" : "w71.n1", false, loader);
        Class<?> builder = Class.forName(tablet ? "b75.f" : "g85.f", false, loader);
        Class<?> baseMessage = Class.forName(tablet ? "lm.d8" : "ln.d8", false, loader);
        Class<?> editMode = Class.forName("com.tencent.mm.ui.chatting.n3", false, loader);
        return new TextResolved(
                method(service, tablet ? "Ej" : "Hj", String.class, false, message),
                method(service, tablet ? "Fj" : "Ij", String.class, false, String.class, String.class, long.class),
                method(service, tablet ? "Gj" : "Jj", String.class, false, String.class, message),
                method(forward, "a", void.class, false, appCompat, String.class, List.class, String.class,
                        boolean.class, contact, boolean.class, String.class, callback),
                method(sendManager, tablet ? "Rj" : "Uj", void.class, false,
                        String.class, String.class, int.class, int.class, long.class,
                        String.class, String.class, String.class, String.class),
                method(builder, tablet ? "l" : "d", sendTask, false, sendParams),
                field(sendParams, "b", String.class),
                method(message, tablet ? "Z2" : "b3", boolean.class, false),
                method(message, "j", String.class, false),
                method(baseMessage, tablet ? "A0" : "D0", int.class, false),
                method(baseMessage, tablet ? "O0" : "P0", String.class, false),
                method(contact, tablet ? "U4" : "V4", boolean.class, true, String.class),
                method(editMode, "a", String.class, true, String.class, int.class, boolean.class));
    }

    public static void install(Context context, ClassLoader loader, BooleanSupplier enabled, XposedInterface xposed) {
        Scope scope = new Scope(enabled);
        List<XposedInterface.HookHandle> handles = new ArrayList<>(4);
        try {
            WeChatProfileSelector.BuildId build = WeChatProfileSelector.BuildId.ofWeChat(context);
            Profile profile = profile(build.versionName, build.versionCode);
            if (profile == null) return;
            Resolved methods = resolve(profile, loader);
            for (Method caller : new Method[]{ methods.prepareAlongside(), methods.recordPrepare(), methods.appSend() }) {
                if (!xposed.deoptimize(caller)) throw new IllegalStateException("ClawBot summary caller deoptimization failed");
            }
            handles.add(hook(xposed, methods.recordPrepare(),
                    chain -> scope.withRoute(Route.RECORD, chain::proceed)));
            handles.add(hook(xposed, methods.appSend(),
                    chain -> scope.withAppSend(methods, chain.getArg(0), chain::proceed)));
            handles.add(hook(xposed, methods.sendAlongside(), chain -> {
                if (!scope.skipAlongside((String) chain.getArg(0))) return chain.proceed();
                if (BuildConfig.DEBUG) Log.d(TAG, "stage=companion_skipped path=media");
                return null;
            }));
            handles.add(hook(xposed, methods.sendSummary(), chain -> {
                if (!scope.skipAppSummary((String) chain.getArg(0))) return chain.proceed();
                if (BuildConfig.DEBUG) Log.d(TAG, "stage=companion_skipped path=app_message");
                return false;
            }));
            scope.ready = true;
            Log.i(TAG, "stage=ready version=" + build.versionName + "/" + build.versionCode);
            installText(profile, loader, scope, xposed);
        } catch (Throwable failure) {
            XposedBridge.rethrowFrameworkError(failure);
            unhook(handles);
            Log.w(TAG, "stage=unavailable type=" + failure.getClass().getSimpleName());
        }
    }

    private static void installText(Profile profile, ClassLoader loader, Scope scope, XposedInterface xposed) {
        List<XposedInterface.HookHandle> handles = new ArrayList<>(4);
        try {
            TextResolved methods = resolveText(profile, loader);
            for (Method caller : new Method[]{ methods.byReference(), methods.byMessage(), methods.multiForward(),
                    methods.send() }) {
                if (!xposed.deoptimize(caller)) throw new IllegalStateException("ClawBot text caller deoptimization failed");
            }
            handles.add(hook(xposed, methods.multiForward(),
                    chain -> scope.withText((String) chain.getArg(3), Route.TEXT_SOURCE, chain::proceed)));
            handles.add(hook(xposed, methods.send(),
                    chain -> scope.withText((String) chain.getArg(0), Route.TEXT_PREPARED, chain::proceed)));
            handles.add(hook(xposed, methods.build(), chain -> {
                Object params = chain.getArg(0);
                String recipient = params == null ? null : (String) methods.recipient().get(params);
                return scope.withText(recipient, Route.TEXT_PREPARED, chain::proceed);
            }));
            handles.add(hook(xposed, methods.format(), chain -> {
                String body = methods.replacement(scope.textRoute(), chain.getArg(0));
                if (body == null) return chain.proceed();
                if (BuildConfig.DEBUG) Log.d(TAG, "stage=original_text");
                return body;
            }));
            Log.i(TAG, "stage=text_ready");
        } catch (Throwable failure) {
            XposedBridge.rethrowFrameworkError(failure);
            unhook(handles);
            Log.w(TAG, "stage=text_unavailable type=" + failure.getClass().getSimpleName());
        }
    }

    private static void unhook(List<XposedInterface.HookHandle> handles) {
        for (XposedInterface.HookHandle handle : handles) {
            try {
                handle.unhook();
            } catch (Throwable cleanup) {
                XposedBridge.rethrowFrameworkError(cleanup);
                Log.w(TAG, "stage=unhook_failed type=" + cleanup.getClass().getSimpleName());
            }
        }
    }

    enum Route { NATIVE, RECORD, APP_PAYLOAD, TEXT_SOURCE, TEXT_PREPARED }

    @FunctionalInterface
    interface SendOperation {
        Object run() throws Throwable;
    }

    static final class Scope {
        private final ThreadLocal<Route> route = new ThreadLocal<>();
        private final BooleanSupplier enabled;
        volatile boolean ready;

        Scope(BooleanSupplier enabled) {
            this.enabled = enabled;
        }

        Object withRoute(Route next, SendOperation send) throws Throwable {
            Route previous = route.get();
            route.set(previous == Route.RECORD ? previous : next);
            try {
                return send.run();
            } finally {
                if (previous == null) route.remove();
                else route.set(previous);
            }
        }

        Object withText(String recipient, Route textRoute, SendOperation send) throws Throwable {
            return applies(recipient) ? withRoute(textRoute, send) : send.run();
        }

        Object withAppSend(Resolved methods, Object params, SendOperation send) throws Throwable {
            if (!ready || !enabled.getAsBoolean() || !isClawBot((String) methods.appRecipient().get(params)))
                return send.run();
            return withRoute(methods.appRoute(params), send);
        }

        Route textRoute() {
            Route current = route.get();
            return current == Route.TEXT_SOURCE || current == Route.TEXT_PREPARED ? current : Route.NATIVE;
        }

        boolean skipAlongside(String recipient) {
            return route.get() != Route.RECORD && applies(recipient);
        }

        boolean skipAppSummary(String recipient) {
            return route.get() == Route.APP_PAYLOAD && applies(recipient);
        }

        private boolean applies(String recipient) {
            return ready && isClawBot(recipient) && enabled.getAsBoolean();
        }

        private static boolean isClawBot(String recipient) {
            return recipient != null && recipient.endsWith("@weclaw");
        }
    }

    private static XposedInterface.HookHandle hook(XposedInterface xposed, Method method,
                                                   XposedInterface.Hooker callback) {
        return xposed.hook(method).setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE).intercept(callback);
    }

    private static Method method(Class<?> owner, String name, Class<?> returns, boolean isStatic,
                                 Class<?>... parameters) throws NoSuchMethodException {
        Method method = owner.getDeclaredMethod(name, parameters);
        int modifiers = method.getModifiers();
        if (method.getReturnType() != returns || Modifier.isStatic(modifiers) != isStatic
                || Modifier.isAbstract(modifiers)) throw new NoSuchMethodException(method.toString());
        method.setAccessible(true);
        return method;
    }

    private static Field field(Class<?> owner, String name, Class<?> type) throws NoSuchFieldException {
        Field field = owner.getDeclaredField(name);
        if (field.getType() != type || Modifier.isStatic(field.getModifiers()))
            throw new NoSuchFieldException(field.toString());
        field.setAccessible(true);
        return field;
    }
}
