package com.oasisfeng.nevo.decorators.wechat;

import android.content.Context;
import android.content.pm.PackageInfo;
import android.graphics.Bitmap;
import android.os.Build;

/** Loads the installed WeChat code without initialization, hooks, database access or message sends. */
final class WeChatDescriptorChecks {
    private final ClassLoader loader;
    private int checks;
    private WeChatDescriptorChecks(ClassLoader loader) { this.loader = loader; }

    @SuppressWarnings("deprecation")
    static int verify(Context context) throws Exception {
        PackageInfo info = context.getPackageManager().getPackageInfo("com.tencent.mm", 0);
        long versionCode = Build.VERSION.SDK_INT >= 28 ? info.getLongVersionCode() : info.versionCode;
        WeChatImageProfile p = WeChatImageProfile.forVersion(info.versionName, versionCode);
        if (p == null) throw new AssertionError("No exact installed image profile");
        Context wechat = context.createPackageContext("com.tencent.mm",
                Context.CONTEXT_INCLUDE_CODE | Context.CONTEXT_IGNORE_SECURITY);
        WeChatDescriptorChecks v = new WeChatDescriptorChecks(wechat.getClassLoader());
        WeChatVoiceAdapter.Profile voice = WeChatVoiceAdapter.profile(info.versionName, versionCode);
        if (voice != null) {
            new WeChatVoiceAdapter.Resolved(voice, v.loader);
            v.checks++; // Complete voice profile validation; does not publish an event or read a database.
        }
        if (WeChatAvatar.supported(info.versionName, versionCode)) {
            WeChatAvatar.resolve(v.type("com.tencent.mm.modelavatar.g"), Bitmap.class);
            v.checks++;
        }
        WeChatImageEvents.Resolved images = WeChatImageEvents.resolve(p, v::type);
        v.checks++;
        if (p.resourcePackage != null) {
            WeChatImageEvents.resolveMidImage(v.loader, images, p);
            v.checks++;
        }
        WeChatImageDownloader.resolve(p, v::type); v.checks++;
        if (WeChatReadEvents.supports(info.versionName, versionCode)) {
            WeChatReadEvents.resolve(info.versionName, v::type);
            v.checks++;
        }
        WeChatRecallEvents.Profile recall = WeChatRecallEvents.Profile.forVersion(info.versionName, versionCode);
        if (recall == null) throw new AssertionError("No exact recall profile");
        WeChatRecallEvents.resolve(recall, v.loader); v.checks++;
        WeChatReplyProfile.Resolved reply = WeChatReplyProfile.forPackage(info.versionName, versionCode)
                .resolve(v.loader, info.versionName, versionCode);
        if (!reply.isUsable() || reply.helperClass == null || reply.gateMethods.size() != 3)
            throw new AssertionError("Reply profile did not resolve");
        v.checks++;
        if (WeChatEmojiHooks.supports(info.versionName, versionCode)) {
            if (!WeChatEmojiHooks.selectCandidate(WeChatProfileSelector.BuildId.fromPackageInfo(info),
                    WeChatDecorator.Local.profileSelector(), null,
                    v.type("com.tencent.mm.smiley.g"), v.type(WeChatEmojiHooks.notificationClass(info.versionName)), v.type(p.message)))
                throw new AssertionError("Emoji production profile did not resolve");
            v.checks++;
        }
        WeChatKeyboardHooks.resolveOnKeyPreIme(v.type(WeChatKeyboardHooks.MM_EDIT_TEXT_CLASS));
        v.checks++;
        WeChatClawBotForward.Profile clawBot = WeChatClawBotForward.profile(info.versionName, versionCode);
        if (clawBot != null) {
            WeChatClawBotForward.resolve(clawBot, v.loader);
            v.checks++;
        }
        WeChatClawBotSummary.Profile summary = WeChatClawBotSummary.profile(info.versionName, versionCode);
        if (summary != null) {
            WeChatClawBotSummary.resolve(summary, v.loader);
            WeChatClawBotSummary.resolveText(summary, v.loader);
            v.checks += 2;
        }
        Class<?> customEditText = v.type(WeChatKeyboardHooks.MM_CUSTOM_EDIT_TEXT_CLASS);
        WeChatKeyboardHooks.resolveOnKeyPreIme(customEditText);
        if (WeChatKeyboardHooks.resolveGetInputExtras(customEditText) == null)
            throw new AssertionError("MMCustomEditText.getInputExtras(boolean) did not resolve");
        v.checks++;
        if ("8.0.80".equals(info.versionName) && versionCode == 3204
                && (voice == null || p.resourcePackage == null || clawBot == null || summary == null
                || !WeChatAvatar.supported(info.versionName, versionCode)
                || !WeChatReadEvents.supports(info.versionName, versionCode)
                || !WeChatEmojiHooks.supports(info.versionName, versionCode)))
            throw new AssertionError("Incomplete 8.0.80/3204 profile coverage");
        return v.checks;
    }

    private Class<?> type(String name) throws ClassNotFoundException { return Class.forName(name, false, loader); }
}
