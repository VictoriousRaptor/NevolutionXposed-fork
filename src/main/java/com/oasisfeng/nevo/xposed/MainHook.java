package com.oasisfeng.nevo.xposed;

import android.app.Application;
import android.app.Notification;
import android.app.NotificationManager;
import android.content.Context;
import android.content.SharedPreferences;
import android.service.notification.NotificationListenerService;
import android.service.notification.NotificationListenerService.RankingMap;
import android.service.notification.StatusBarNotification;
import android.util.Log;

import androidx.annotation.NonNull;

import java.lang.reflect.Method;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.BooleanSupplier;

import com.oasisfeng.nevo.sdk.Decorating;
import com.oasisfeng.nevo.sdk.NevoDecoratorService;
import com.oasisfeng.nevo.sdk.NevoDecoratorService.LocalDecorator;
import com.oasisfeng.nevo.decorators.wechat.NotificationAppearanceHooks;
import com.oasisfeng.nevo.decorators.wechat.NotificationMarkdownHooks;
import com.oasisfeng.nevo.decorators.wechat.WeChatClawBotForward;
import com.oasisfeng.nevo.decorators.wechat.WeChatClawBotSummary;
import com.oasisfeng.nevo.decorators.wechat.WeChatConversationShortcuts;
import com.oasisfeng.nevo.decorators.wechat.WeChatDecorator;
import com.oasisfeng.nevo.decorators.wechat.WeChatEmojiHooks;
import com.oasisfeng.nevo.decorators.wechat.WeChatKeyboardHooks;
import com.oasisfeng.nevo.decorators.wechat.WeChatProfileSelector;
import com.oasisfeng.nevo.decorators.wechat.WeChatReplyRuntime;
import com.oasisfeng.nevo.xposed.compat.XC_MethodHook;
import com.oasisfeng.nevo.xposed.compat.XposedBridge;
import com.oasisfeng.nevo.xposed.compat.XposedHelpers;

import io.github.libxposed.api.XposedModule;

/**
 * hook and manupinate notifications.
 *
 * @author notXX
 */
public class MainHook extends XposedModule {
	private static final String TAG = "MainHook";

	private SharedPreferences pref;
	private String processName;
	private final WeChatDecorator.Local wechat = new WeChatDecorator.Local(WeChatDecorator.class.getSimpleName());

	@Override
	public void onModuleLoaded(@NonNull ModuleLoadedParam param) {
		XposedBridge.attach(this);
		processName = param.getProcessName();
		// Single line per process: proves whether the framework injected this module and lets the
		// device smoke test tell "not injected" apart from "injected but no notification yet".
		if (BuildConfig.DEBUG) Log.d(TAG, "onModuleLoaded: " + processName);
		if (!"com.android.systemui".equals(processName) && !WeChatDecorator.WECHAT_PACKAGE.equals(processName)) {
			detach();
			return;
		}
		pref = getRemotePreferences(RemotePreferenceStore.GROUP);
		log(Log.INFO, TAG, "Loaded in " + processName + " with " + getFrameworkName()
				+ " " + getFrameworkVersion() + " API " + getApiVersion());
	}

	@Override
	public void onPackageReady(@NonNull PackageReadyParam param) {
		if (!param.isFirstPackage()) return;
		String packageName = param.getPackageName();
		ClassLoader classLoader = param.getClassLoader();
		RemotePreferenceStore.StartupFlags flags = RemotePreferenceStore.readStartupFlags(pref);
		if (flags.markdown()) {
			NotificationMarkdownHooks.install(classLoader,
					() -> RemotePreferenceStore.readBoolean(pref, RemotePreferenceStore.KEY_ENABLED)
							&& RemotePreferenceStore.readBoolean(pref, RemotePreferenceStore.KEY_MARKDOWN),
					processName, this::deoptimize);
		}
		if (flags.notification()) {
			NotificationAppearanceHooks.install(
					() -> RemotePreferenceStore.readBoolean(pref, RemotePreferenceStore.KEY_ENABLED),
					processName, this::deoptimize);
		}
		switch (packageName) {
			case "com.android.systemui":
				if (!"com.android.systemui".equals(processName) || !flags.notification()) return;
				hookSystemUI(packageName, classLoader);
				break;
			case WeChatDecorator.WECHAT_PACKAGE:
				if (!WeChatDecorator.WECHAT_PACKAGE.equals(processName)) return;
				hookWeChat(classLoader, flags);
				break;
		}
	}

	private void hookSystemUI(String packageName, ClassLoader classLoader) {
		final NotificationRemovalHooks removalHooks = new NotificationRemovalHooks();
		final XC_MethodHook onNotificationRemoved = new XC_MethodHook() { // 捕获通知移除
			@Override
			protected void beforeHookedMethod(MethodHookParam param) {
				StatusBarNotification sbn = (StatusBarNotification) param.args[0];
				// Both 3-arg (sbn, rankingMap, reason) and 4-arg (..., stats, reason) end with int reason.
				int lastIndex = param.args.length - 1;
				int reason = lastIndex >= 2 && param.args[lastIndex] instanceof Integer ? (int) param.args[lastIndex] : 0;
				if (BuildConfig.DEBUG) Log.d(TAG, "onNotificationRemoved");
				notifyWeChatRoundRemoved(sbn, reason);
			}
		}, nls = new XC_MethodHook() { // 捕获NotificationListenerService的具体实现
			@Override
			protected void afterHookedMethod(MethodHookParam param) {
				NotificationListenerService nls = (NotificationListenerService) param.thisObject;
				try {
					final Class<?> clazz = nls.getClass();
					if (BuildConfig.DEBUG) Log.d(TAG, "NL clazz: " + clazz + " " + packageName);
					Class<?> stats = null;
					try { stats = XposedHelpers.findClass("android.service.notification.NotificationStats", classLoader); }
					catch (XposedHelpers.ClassNotFoundError unavailable) { /* Three-argument callback remains eligible. */ }
					Method method = NotificationRemovalHooks.findMethod(clazz, StatusBarNotification.class, RankingMap.class, stats);
					removalHooks.installOnce(method, selected -> XposedBridge.hookMethod(selected, onNotificationRemoved));
				} catch (Throwable e) {
					XposedBridge.rethrowFrameworkError(e);
					XposedBridge.log("NL hook failed: " + e.getMessage());
				}
			}
		};
		try {
			XposedBridge.hookAllConstructors(NotificationListenerService.class, nls);
		} catch (Throwable e) {
			XposedBridge.rethrowFrameworkError(e);
			XposedBridge.log("NotificationListenerService hook failed: " + e.getMessage());
		}
		try {
			final Class<?> clazz = XposedHelpers.findClass("android.app.ContextImpl", classLoader);
			AtomicReference<Context> ref = new AtomicReference<>();
			XposedBridge.hookAllMethods(clazz, "createAppContext", new XC_MethodHook() {
				@Override
				protected void afterHookedMethod(MethodHookParam param) {
					Context context = (Context) param.getResult();
					if (ref.compareAndSet(null, context)) {
						if (BuildConfig.DEBUG) Log.d(TAG, "onCreate " + context);
						NevoDecoratorService.setAppContext(context);
					}
				}
			});
		} catch (XposedHelpers.ClassNotFoundError e) { XposedBridge.log("ContextImpl hook failed"); }
	}

	private static void notifyWeChatRoundRemoved(final StatusBarNotification sbn, final int reason) {
		if (sbn == null || !WeChatDecorator.WECHAT_PACKAGE.equals(sbn.getPackageName())) return;
		NotificationRemovalRead.handleRemoved(NevoDecoratorService.getAppContext(), sbn, reason);
	}

	private static void imageNotificationTrace(String stage, int id, Notification notification) {
		if (!BuildConfig.DEBUG || notification == null || notification.extras == null) return;
		Log.i("WeChatDecorator", "NX_IMAGE stage=" + stage + " id=" + id
				+ " token=" + notification.extras.getLong("nevo.wechat.imageRequest")
				+ " ready=" + notification.extras.getBoolean("nevo.wechat.imageReady"));
	}

	private static WeChatProfileSelector.Cache openProfileCache(Context context) {
		try {
			return WeChatProfileSelector.sharedPreferencesCache(
					context.getSharedPreferences(WeChatProfileSelector.CACHE_GROUP, Context.MODE_PRIVATE));
		} catch (RuntimeException failure) {
			Log.w("WeChat.ProfileCache", "stage=open type=" + failure.getClass().getSimpleName());
			return null;
		}
	}

	private void hookWeChat(ClassLoader classLoader, RemotePreferenceStore.StartupFlags flags) {
		if (!flags.anyWeChatHook()) return;
		final boolean cancellationObserved = flags.notification() && hookWeChatCancellation();
		if (flags.notification()) try {
			Method method = XposedHelpers.findMethodExact(NotificationManager.class, "notify", String.class, int.class, Notification.class);
			if (BuildConfig.DEBUG) Log.d(TAG, "NM.notify: " + method);
			XposedBridge.hookMethod(method, new XC_MethodHook() {
				@Override
				protected void beforeHookedMethod(MethodHookParam param) {
					Notification n = (Notification) param.args[2];
					if (n == null || n.extras == null) return;
					if (n.extras.getBoolean(WeChatDecorator.EXTRA_SUPPRESSED_RECALL)) {
						param.setResult(null);
						return;
					}
					final Context ctx = NevoDecoratorService.getAppContext();
					if (ctx == null) {
						if (BuildConfig.DEBUG) Log.d(TAG, "NM.notify: application context is not ready; skipping notification");
						return;
					}
					// One transaction with the deferred queue: no newer apply may interleave with beforePost.
					synchronized (wechat) {
						NotificationManager nm = (NotificationManager) param.thisObject;
						String tag = (String) param.args[0];
						int id = (int) param.args[1];
						imageNotificationTrace("notify_before", id, n);
						if (BuildConfig.DEBUG) Log.d(TAG, "before apply " + nm + " " + tag + " " + id);
						if (applyLocally(wechat, nm, tag, id, n) == Decorating.StopPost) {
							param.setResult(null);
							return;
						}
						imageNotificationTrace("notify_decorated", id, n);
						// 用 Notification.Builder 重建通知，确保 actions 被序列化或会话 shortcut/locus 被写入
						if (BuildConfig.DEBUG) Log.d(TAG, "after apply, actions=" + (n.actions != null ? n.actions.length : "null"));
						// Rebuilding costs a full notification teardown/rebuild, so only run it when free-form
						// RemoteInput actions need serialization or a desired conversation shortcut/locus is missing.
						try {
							String desiredShortcutId = WeChatConversationShortcuts.desiredShortcutId(n);
							boolean hasReply = hasFreeFormRemoteInput(n);
							boolean needActionRebuild = !LocalDecorator.hasSerializedActions(n) && hasReply;
							boolean needShortcutRebuild = WeChatConversationShortcuts.needsNotificationApply(n, desiredShortcutId);
							if (needActionRebuild || needShortcutRebuild) {
								Notification.Builder builder = Notification.Builder.recoverBuilder(ctx, n);
								if (needShortcutRebuild) WeChatConversationShortcuts.applyToBuilder(builder, desiredShortcutId);
								Notification rebuilt = builder.build();
								boolean actionsOk = !hasReply || hasFreeFormRemoteInput(rebuilt);
								boolean shortcutOk = !needShortcutRebuild
										|| !WeChatConversationShortcuts.needsNotificationApply(rebuilt, desiredShortcutId);
								if (actionsOk && shortcutOk) {
									if (hasFreeFormRemoteInput(rebuilt)) LocalDecorator.markActionsSerialized(rebuilt);
									LocalDecorator.replaceCachedNotification(id, n, rebuilt);
									param.args[2] = rebuilt;
									if (BuildConfig.DEBUG) Log.d(TAG, "Rebuilt notification actions=" + needActionRebuild + " shortcut=" + needShortcutRebuild);
								}
							}
						} catch (Exception e) {
							Log.w(TAG, "Failed to rebuild: " + e.getMessage());
						}
						imageNotificationTrace("notify_outgoing", id, (Notification) param.args[2]);
						if (wechat.beforePost(nm, tag, id, (Notification) param.args[2], cancellationObserved)) param.setResult(null);
					}
				}
			});
		} catch (Throwable e) {
			XposedBridge.rethrowFrameworkError(e);
			XposedBridge.log(this.wechat + " NotificationManager hook failed: " + e.getMessage());
		}
		try {
			AtomicReference<Context> ref = new AtomicReference<>();
			XposedHelpers.findAndHookMethod(Application.class, "onCreate", new XC_MethodHook() {
				@Override
				protected void afterHookedMethod(MethodHookParam param) {
					Application app = (Application) param.thisObject;
					Context context = app.getApplicationContext();
					if (context != null && ref.compareAndSet(null, context)) {
						if (BuildConfig.DEBUG) Log.d(TAG, "Application.onCreate context=" + context);
						ClassLoader wechatLoader = context.getClassLoader() != null
								? context.getClassLoader() : classLoader;
						if (flags.notification()) {
							NevoDecoratorService.setAppContext(context);
							WeChatProfileSelector.Cache profileCache = openProfileCache(context);
							if (flags.preserveEmoji()) {
								WeChatEmojiHooks.install(context, wechatLoader,
										() -> RemotePreferenceStore.readBoolean(pref, RemotePreferenceStore.KEY_ENABLED)
												&& RemotePreferenceStore.readBoolean(pref, RemotePreferenceStore.KEY_PRESERVE_EMOJI),
										MainHook.this::deoptimize, WeChatDecorator.Local.profileSelector(), profileCache);
							}
							WeChatReplyRuntime.install(context, wechatLoader, WeChatDecorator.Local.profileSelector(), profileCache);
							wechat.configureProfileCache(profileCache);
							wechat.onCreate(pref);
							if (!wechat.isDisabled()) wechat.onPackageReady(wechatLoader);
						}
						if (flags.clawBot()) {
							BooleanSupplier clawBotEnabled = () -> RemotePreferenceStore.readBoolean(pref, RemotePreferenceStore.KEY_CLAWBOT_FORWARD);
							WeChatClawBotForward.install(context, wechatLoader, clawBotEnabled, MainHook.this);
							WeChatClawBotSummary.install(context, wechatLoader, clawBotEnabled, MainHook.this);
						}
						if (flags.keyboard()) {
							WeChatKeyboardHooks.install(wechatLoader,
									() -> RemotePreferenceStore.readBoolean(pref, RemotePreferenceStore.KEY_PHYSICAL_KEYBOARD_ENTER_IME),
									processName);
						}
					}
				}
			});
		} catch (Throwable e) {
			XposedBridge.rethrowFrameworkError(e);
			XposedBridge.log(this.wechat + " Application.onCreate hook failed: " + e.getMessage());
		}
	}

	private boolean hookWeChatCancellation() {
		try {
			Method cancel = NotificationManager.class.getDeclaredMethod("cancel", String.class, int.class);
			Method all = NotificationManager.class.getDeclaredMethod("cancelAll");
			XposedBridge.hookMethod(cancel, new XC_MethodHook() {
				@Override protected void beforeHookedMethod(MethodHookParam param) {
					if (NevoDecoratorService.getAppContext() != null)
						wechat.onCancel((String) param.args[0], (int) param.args[1]);
				}
			});
			XposedBridge.hookMethod(all, new XC_MethodHook() {
				@Override protected void beforeHookedMethod(MethodHookParam param) {
					if (NevoDecoratorService.getAppContext() != null)
						wechat.onCancelAll();
				}
			});
			Log.i("WeChat.Avatar", "source=cancel_hooks_ready");
			return true;
		} catch (Throwable failure) {
			XposedBridge.rethrowFrameworkError(failure);
			Log.w("WeChat.Avatar", "source=cancel_hooks_unavailable type=" + failure.getClass().getSimpleName());
			return false;
		}
	}

	private Decorating applyLocally(LocalDecorator local, NotificationManager nm, String tag, int id, Notification n) {
		if (XposedHelpers.getAdditionalInstanceField(n, "pre-applied") != null) {
			if (BuildConfig.DEBUG) Log.d(TAG, "skip " + n);
			return Decorating.Unprocessed;
		}
		XposedHelpers.setAdditionalInstanceField(n, "pre-applied", true);
		return local.isDisabled() ? Decorating.Unprocessed : local.apply(nm, tag, id, n);
	}

	/** True when the notification carries an inline reply input requiring action serialization. */
	private static boolean hasFreeFormRemoteInput(Notification n) {
		if (n == null) return false;
		final Notification.Action[] actions = n.actions;
		if (actions == null) return false;
		for (final Notification.Action action : actions) {
			if (action == null) continue;
			final android.app.RemoteInput[] inputs = action.getRemoteInputs();
			if (inputs == null) continue;
			for (final android.app.RemoteInput input : inputs)
				if (input != null && input.getAllowFreeFormInput()) return true;
		}
		return false;
	}
}
