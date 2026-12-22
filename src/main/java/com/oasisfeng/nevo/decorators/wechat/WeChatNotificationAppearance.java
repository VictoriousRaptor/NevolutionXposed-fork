package com.oasisfeng.nevo.decorators.wechat;

import android.annotation.SuppressLint;
import android.app.Notification;
import android.content.pm.ApplicationInfo;
import android.content.res.Resources;
import android.graphics.Bitmap;
import android.graphics.drawable.Icon;
import android.text.TextUtils;
import android.view.View;
import android.widget.RemoteViews;

import androidx.core.app.NotificationCompat;

import com.oasisfeng.nevo.xposed.R;

import java.util.List;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.ToIntFunction;

import static com.oasisfeng.nevo.sdk.NevoDecoratorService.TEMPLATE_MESSAGING;

/** Presentation metadata is separate from transcript identity and reply eligibility. */
final class WeChatNotificationAppearance {
    static final String OWNER = "nevo.wechat.appearance";
    private static final String[] COLLAPSED_DIVIDERS = { "app_name_divider", "app_name_text_divider" };
    private static final String[] COMPACT_HEADER_FIELDS = {
            "app_name_text", "header_text", "app_name_divider",
            "header_text_divider", "header_text_secondary_divider"
    };
    private static final ConcurrentHashMap<String, Integer> ANDROID_IDS = new ConcurrentHashMap<>();

    /** Parent receiving the appended picture, and the framework dimension of the message start in that template. */
    record ImageTemplate(String layout, String parent, String inset) {}
    private static final ImageTemplate DEFAULT_IMAGE_TEMPLATE = new ImageTemplate(null, "notification_main_column", null);
    // Each inset is the width of the template's own message icon column, so OEM dimensions and density follow it.
    private static final List<ImageTemplate> IMAGE_TEMPLATES = List.of(
            // Material ConversationLayout keeps the message list directly in the action margin container.
            new ImageTemplate("notification_template_material_conversation",
                    "notification_action_list_margin_target", "conversation_content_start"),
            new ImageTemplate("notification_2025_template_expanded_conversation",
                    "notification_main_column", "notification_2025_content_margin_start"),
            new ImageTemplate("notification_2025_template_expanded_messaging",
                    "notification_main_column", "notification_2025_content_margin_start"),
            // Android 17 dropped the 2025 prefix from the redesigned templates and their dimensions.
            new ImageTemplate("notification_template_expanded_conversation",
                    "notification_main_column", "notification_content_margin_start"),
            new ImageTemplate("notification_template_expanded_messaging",
                    "notification_main_column", "notification_content_margin_start"));

    static ImageTemplate imageTemplate(int layout, ToIntFunction<String> layoutId) {
        if (layout == 0) return DEFAULT_IMAGE_TEMPLATE;
        for (ImageTemplate template : IMAGE_TEMPLATES)
            if (layout == layoutId.applyAsInt(template.layout())) return template;
        return DEFAULT_IMAGE_TEMPLATE;
    }

    @SuppressLint("DiscouragedApi") // Framework notification resource IDs are private and invariant per process.
    private static int androidId(Resources resources, String type, String name) {
        String key = type + '/' + name;
        Integer cached = ANDROID_IDS.get(key);
        if (cached != null) return cached;
        int id = resources.getIdentifier(name, type, "android");
        ANDROID_IDS.put(key, id);
        return id;
    }

    static void mark(Notification notification) {
        if (NotificationMessages.isChat(notification.tickerText) || notification.extras.getBoolean(NotificationMessages.STORED))
            notification.extras.putString(OWNER, WeChatDecorator.WECHAT_PACKAGE);
    }

    static boolean owned(String packageName, Notification notification) {
        return owns(packageName, notification.extras.getString(OWNER))
                && (notification.flags & Notification.FLAG_GROUP_SUMMARY) == 0;
    }

    static boolean owns(String packageName, String owner) {
        return WeChatDecorator.WECHAT_PACKAGE.equals(packageName) && WeChatDecorator.WECHAT_PACKAGE.equals(owner);
    }

    static RemoteViews hideCollapsedAppName(RemoteViews original, Resources resources) {
        int appName = androidId(resources, "id", "app_name_text");
        if (appName == 0) return original;
        RemoteViews result = original.clone();
        result.setViewVisibility(appName, View.GONE);
        for (String name : COLLAPSED_DIVIDERS) {
            int divider = androidId(resources, "id", name);
            if (divider != 0) result.setViewVisibility(divider, View.GONE);
        }
        return result;
    }

    static void clearNativeContentViews(Notification notification) {
        notification.contentView = null;
        notification.bigContentView = null;
        notification.headsUpContentView = null;
    }

    static RemoteViews privateCompactHeadsUp(RemoteViews original, Resources resources, Notification notification) {
        if (!isMessaging(notification) || !notification.extras.getBoolean(NotificationMessages.STORED)
                || notification.fullScreenIntent != null
                || notification.extras.getBoolean(NotificationCompat.EXTRA_IS_GROUP_CONVERSATION)
                || notification.extras.getInt(ConversationClassification.TYPE) == ConversationManager.Conversation.TYPE_BOT)
            return original;
        int layout = original.getLayoutId();
        int messagingLayout = androidId(resources, "layout", "notification_template_material_messaging_compact_heads_up");
        int baseLayout = androidId(resources, "layout", "notification_template_material_compact_heads_up_base");
        if (layout == 0 || (layout != messagingLayout && layout != baseLayout)) return original;

        NotificationCompat.MessagingStyle style = NotificationCompat.MessagingStyle.extractMessagingStyleFromNotification(notification);
        if (style == null || style.getMessages().isEmpty()) return original;
        // Match the framework's compact heads-up choice: last incoming, or last reply if no incoming remains.
        java.util.List<NotificationCompat.MessagingStyle.Message> messages = style.getMessages();
        NotificationCompat.MessagingStyle.Message message = messages.get(messages.size() - 1);
        for (int i = messages.size() - 1; i >= 0; i--) {
            NotificationCompat.MessagingStyle.Message candidate = messages.get(i);
            if (candidate.getPerson() != null && !TextUtils.isEmpty(candidate.getPerson().getName())) {
                message = candidate;
                break;
            }
        }
        CharSequence peer = notification.extras.getCharSequence(NotificationMessages.TITLE);
        if (TextUtils.isEmpty(peer) && message.getPerson() != null) peer = message.getPerson().getName();
        if (TextUtils.isEmpty(peer) || TextUtils.isEmpty(message.getText())) return original;
        int title = androidId(resources, "id", "title");
        int body = androidId(resources, "id", "header_text_secondary");
        int titleFormat = androidId(resources, "string", "notification_messaging_title_template");
        if (title == 0 || body == 0 || titleFormat == 0) return original;

        if (com.oasisfeng.nevo.xposed.BuildConfig.DEBUG) android.util.Log.i("WeChat.Appearance",
                "source=compact_payload messages=" + messages.size() + " incoming=" + (message.getPerson() != null)
                        + " bodyStartsWithPeer=" + message.getText().toString().startsWith(peer.toString())
                        + " conversationTitle=" + !TextUtils.isEmpty(style.getConversationTitle()));

        RemoteViews result = original.clone();
        android.text.BidiFormatter bidi = android.text.BidiFormatter.getInstance();
        result.setTextViewText(title, resources.getString(titleFormat, bidi.unicodeWrap(peer), ""));
        result.setViewVisibility(title, View.VISIBLE);
        result.setTextViewText(body, message.getText());
        result.setViewVisibility(body, View.VISIBLE);
        // Compact templates put these header fields on the same line. Keep just the title and body.
        for (String name : COMPACT_HEADER_FIELDS) {
            int id = androidId(resources, "id", name);
            if (id != 0) result.setViewVisibility(id, View.GONE);
        }
        return result;
    }

    static void useNativeAvatar(NotificationAppearanceHookProfile.Avatar profile, Object style, Notification notification)
            throws IllegalAccessException {
        if (!TEMPLATE_MESSAGING.equals(notification.extras.getString(Notification.EXTRA_TEMPLATE))
                || notification.extras.getInt(ConversationClassification.TYPE) == ConversationManager.Conversation.TYPE_BOT) return;
        Icon icon = notification.getLargeIcon();
        boolean normalizedPrivate = notification.extras.getBoolean(NotificationMessages.STORED)
                && notification.extras.containsKey(NotificationCompat.EXTRA_IS_GROUP_CONVERSATION)
                && !notification.extras.getBoolean(NotificationCompat.EXTRA_IS_GROUP_CONVERSATION);
        if (icon == null && !normalizedPrivate) return;
        // ConversationLayout supplies the app badge. Use WeChat's icon instead of a last-sender fallback.
        if (icon != null) profile.shortcutIcon.set(style, icon);
        // Per-contact avatar loading must not select the legacy per-sender layout for private messages.
        if (profile.conversationType.getInt(style) == 0) profile.conversationType.setInt(style, 1);
    }

    static boolean isMessaging(Notification notification) {
        return TEMPLATE_MESSAGING.equals(notification.extras.getString(Notification.EXTRA_TEMPLATE));
    }

    @SuppressLint("BlockedPrivateApi") // Optional Xposed renderer uses private framework APIs and view IDs.
    static RemoteViews withImagePreview(RemoteViews original, Resources resources,
                                             ApplicationInfo moduleInfo, Notification notification)
            throws ReflectiveOperationException {
        if (!isMessaging(notification)) return original;
        ImageTemplate template = imageTemplate(original.getLayoutId(), name -> androidId(resources, "layout", name));
        int column = androidId(resources, "id", template.parent());
        if (column == 0) return original;
        RemoteViews result = original.clone();
        // SystemUI may reapply onto the previous view tree: remove our old image before adding one.
        java.lang.reflect.Method remove = ImagePreviewPresentation.imageCapabilities().removeFromParent;
        if (remove == null) throw new NoSuchMethodException("Unsupported RemoteViews.removeFromParent signature");
        remove.invoke(result, R.id.wechat_preview_block);
        boolean tracked = ImagePreviewLoader.isTracked(notification);
        boolean preview = ImagePreviewLoader.isPreview(notification);
        if (!tracked && !preview) return result;
        ImagePreviewPresentation.ParsedMessages parsed = ImagePreviewPresentation.parseMessages(notification.extras);
        if (tracked && parsed.hasIncomingPlaceholder() && !ImagePreviewPresentation.disallowReapply(result)) return result;
        if (!preview) return result;
        Bitmap bitmap = notification.extras.getParcelable(Notification.EXTRA_PICTURE);
        Icon pictureIcon = notification.extras.getParcelable(Notification.EXTRA_PICTURE_ICON);
        if (bitmap == null && pictureIcon == null) return result;
        int messagingRoot = androidId(resources, "id", "status_bar_latest_event_content");
        if (!ImagePreviewPresentation.supportsMessageData(resources, original.getLayoutId(), messagingRoot)) return result;
        ImagePreviewPresentation.Preview display = parsed.splitAtImage(notification.extras,
                notification.extras.getLong(ImagePreviewLoader.IMAGE_MESSAGE_ID));
        if (display == null) return result;
        RemoteViews image = ImagePreviewPresentation.createModuleViews(moduleInfo, R.layout.wechat_group_image_preview);
        if (display.followingText().length() > 0) {
            image.setTextViewText(R.id.wechat_preview_following, display.followingText());
            image.setViewVisibility(R.id.wechat_preview_following, View.VISIBLE);
        }
        // NotificationManager may offload the bitmap and retain only a URI-backed picture icon.
        if (bitmap != null) image.setImageViewBitmap(R.id.wechat_preview_image, bitmap);
        else image.setImageViewIcon(R.id.wechat_preview_image, pictureIcon);
        // The message body is inset by its own icon column; children appended to the parent are not.
        int insetId = template.inset() == null ? 0 : androidId(resources, "dimen", template.inset());
        if (insetId != 0) {
            int inset = resources.getDimensionPixelSize(insetId);
            boolean rtl = resources.getConfiguration().getLayoutDirection() == View.LAYOUT_DIRECTION_RTL;
            image.setViewPadding(R.id.wechat_preview_block, rtl ? 0 : inset, 0, rtl ? inset : 0, 0);
        }
        // Apply text replacement and picture addition together; never alter the source notification while a worker resolves.
        result.setBundle(messagingRoot, "setData", display.throughImage());
        result.addView(column, image);
        return result;
    }

    private WeChatNotificationAppearance() {}
}
