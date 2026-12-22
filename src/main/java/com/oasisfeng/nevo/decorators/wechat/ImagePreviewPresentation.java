package com.oasisfeng.nevo.decorators.wechat;

import android.annotation.SuppressLint;
import android.app.Notification;
import android.content.pm.ApplicationInfo;
import android.content.res.Resources;
import android.content.res.XmlResourceParser;
import android.graphics.Typeface;
import android.os.Build;
import android.os.Bundle;
import android.os.Parcelable;
import android.text.SpannableStringBuilder;
import android.text.Spanned;
import android.text.TextUtils;
import android.text.style.StyleSpan;
import android.widget.RemoteViews;

import org.xmlpull.v1.XmlPullParser;
import org.xmlpull.v1.XmlPullParserException;

import java.io.IOException;
import java.lang.reflect.Constructor;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.ConcurrentHashMap;

/** Render-only message data. The original transcript and its placeholder remain available for fallback. */
@SuppressLint("BlockedPrivateApi") // Optional RemoteViews flag is signature-checked; unavailable runtimes keep the placeholder.
final class ImagePreviewPresentation {
    private static final ConcurrentHashMap<Long, Boolean> MESSAGE_DATA_SUPPORT = new ConcurrentHashMap<>();

    private static final class Capabilities {
        static final NotificationAppearanceHookProfile.Image IMAGE = NotificationAppearanceHookProfile.image(
                RemoteViews.class, Bundle.class, messageLayout("com.android.internal.widget.ConversationLayout"),
                messageLayout("com.android.internal.widget.MessagingLayout"));
    }

    private static final class RemoteViewsConstructor {
        static final Constructor<RemoteViews> INSTANCE = resolve();

        private static Constructor<RemoteViews> resolve() {
            try {
                // This constructor is hidden, including on API 26. Do not link a newer SDK overload
                // or retry the String constructor: the host may be unable to query the module package.
                Constructor<RemoteViews> constructor = RemoteViews.class.getDeclaredConstructor(ApplicationInfo.class, int.class);
                constructor.setAccessible(true);
                return constructor;
            } catch (ReflectiveOperationException unavailable) {
                return null;
            }
        }
    }

    /** A preview replaces only its own incoming placeholder in the rendered conversation. */
    record Message(CharSequence text, long serverId, boolean incoming) {}

    record Preview(Bundle throughImage, CharSequence followingText) {}

    static final class ParsedMessages {
        private final Parcelable[] raw;
        private final List<Message> candidates;

        ParsedMessages(Parcelable[] raw, List<Message> candidates) {
            this.raw = raw;
            this.candidates = candidates;
        }

        boolean hasIncomingPlaceholder() {
            for (Message message : candidates)
                if (message.incoming() && isPlaceholder(message.text())) return true;
            return false;
        }

        Preview splitAtImage(Bundle source, long imageServerId) {
            if (raw == null) return null;
            int target = targetPlaceholder(candidates, imageServerId);
            if (target < 0) return null;
            Bundle message = new Bundle((Bundle) raw[target]);
            Bundle metadata = message.getBundle("extras");
            metadata = metadata == null ? new Bundle() : new Bundle(metadata);
            metadata.remove(NotificationMarkdown.RAW_TEXT);
            metadata.remove(NotificationMarkdown.OWNER);
            message.putBundle("extras", metadata);
            message.putCharSequence("text", "");
            // The framework draws this whole block before our ImageView.
            Parcelable[] displayMessages = Arrays.copyOf(raw, target + 1);
            displayMessages[target] = message;
            Bundle display = new Bundle(source);
            display.putParcelableArray(Notification.EXTRA_MESSAGES, displayMessages);
            // The picture is transported by the appended ImageView, not by a second setData bundle.
            display.remove(Notification.EXTRA_PICTURE);
            display.remove("android.pictureIcon"); // Notification.EXTRA_PICTURE_ICON is API 31; this key is optional metadata.
            SpannableStringBuilder following = new SpannableStringBuilder();
            // Continue the sender group already shown above the image.
            CharSequence previous = senderKey(message);
            for (int i = target + 1; i < raw.length; i++) {
                Message row = candidates.get(i);
                if (i > target + 1) following.append('\n');
                Bundle current = (Bundle) raw[i];
                CharSequence sender = row.incoming() ? senderKey(current) : null;
                if (!TextUtils.equals(previous, sender)) {
                    CharSequence name = row.incoming() ? current.getCharSequence("sender")
                            : source.getCharSequence("android.selfDisplayName", "我");
                    following.append(name, new StyleSpan(Typeface.BOLD), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE).append('\n');
                    previous = sender;
                }
                following.append(row.text());
            }
            return new Preview(display, following);
        }
    }

    private static CharSequence senderKey(Bundle message) {
        if (Build.VERSION.SDK_INT >= 28) {
            android.app.Person person = message.getParcelable("sender_person");
            if (person != null && person.getKey() != null) return person.getKey();
        }
        return message.getCharSequence("sender");
    }

    static NotificationAppearanceHookProfile.Image imageCapabilities() { return Capabilities.IMAGE; }

    /** Creates module-owned layouts without querying the module package from the host process. */
    static RemoteViews createModuleViews(ApplicationInfo moduleInfo, int layout) {
        Objects.requireNonNull(moduleInfo, "Module ApplicationInfo is required");
        Constructor<RemoteViews> constructor = RemoteViewsConstructor.INSTANCE;
        if (constructor == null) throw new IllegalStateException("Module image layout constructor unavailable");
        try {
            return constructor.newInstance(moduleInfo, layout);
        } catch (ReflectiveOperationException unavailable) {
            throw new IllegalStateException("Module image layout constructor unavailable", unavailable);
        }
    }

    static <T, A> T createModuleViews(Class<T> viewsType, Class<A> infoType, A moduleInfo, int layout)
            throws ReflectiveOperationException {
        Objects.requireNonNull(moduleInfo, "Module ApplicationInfo is required");
        Constructor<T> constructor = viewsType.getDeclaredConstructor(infoType, int.class);
        constructor.setAccessible(true);
        return constructor.newInstance(moduleInfo, layout);
    }

    private static Class<?> messageLayout(String name) {
        try { return Class.forName(name, false, RemoteViews.class.getClassLoader()); }
        catch (ClassNotFoundException | RuntimeException unavailable) { return null; }
    }

    static boolean isPlaceholder(CharSequence text) {
        return text != null && ("[图片]".contentEquals(text) || "图片".contentEquals(text));
    }

    static int targetPlaceholder(List<Message> messages, long serverId) {
        int target = -1;
        for (int i = 0; i < messages.size(); i++) {
            Message message = messages.get(i);
            boolean placeholder = isPlaceholder(message.text());
            if (serverId > 0 ? message.serverId() != serverId : !message.incoming() || !placeholder) continue;
            if (target >= 0 || !message.incoming() || !placeholder) return -1;
            target = i;
        }
        return target;
    }

    static ParsedMessages parseMessages(Bundle source) {
        Parcelable[] messages = source.getParcelableArray(Notification.EXTRA_MESSAGES);
        if (messages == null) return new ParsedMessages(null, Collections.emptyList());
        List<Message> candidates = new ArrayList<>(messages.length);
        Parcelable user = source.getParcelable("android.messagingUser");
        CharSequence selfName = source.getCharSequence("android.selfDisplayName");
        for (Parcelable value : messages) {
            Bundle message = value instanceof Bundle ? (Bundle) value : null;
            Bundle metadata = message == null ? null : message.getBundle("extras");
            Parcelable senderValue = message == null ? null : message.getParcelable("sender_person");
            CharSequence senderName = message == null ? null : message.getCharSequence("sender");
            boolean incoming = senderValue != null ? user == null || !user.equals(senderValue)
                    : senderName != null && (selfName == null || !selfName.toString().contentEquals(senderName));
            candidates.add(new Message(message == null ? null : message.getCharSequence("text"),
                    metadata == null ? 0 : metadata.getLong(NotificationMessages.SERVER_ID), incoming));
        }
        return new ParsedMessages(messages, candidates);
    }

    /** Mark the old expanded hierarchy so SystemUI inflates the image update instead of reapplying it. */
    static boolean disallowReapply(RemoteViews views) {
        NotificationAppearanceHookProfile.Reapply capability = imageCapabilities().reapply;
        if (capability == null) return false;
        try {
            capability.addFlags.invoke(views, capability.disallowedFlag);
            return hasReapplyDisallowed(views);
        } catch (ReflectiveOperationException | RuntimeException unavailable) {
            return false;
        }
    }

    static boolean hasReapplyDisallowed(RemoteViews views) {
        NotificationAppearanceHookProfile.Reapply capability = imageCapabilities().reapply;
        if (capability == null) return false;
        try {
            return (Boolean) capability.hasFlags.invoke(views, capability.disallowedFlag);
        } catch (ReflectiveOperationException | RuntimeException unavailable) {
            return false;
        }
    }

    static boolean supportsMessageData(Resources resources, int layout, int rootId) {
        if (rootId == 0) return false;
        long key = (((long) layout) << 32) | (rootId & 0xFFFFFFFFL);
        return MESSAGE_DATA_SUPPORT.computeIfAbsent(key, ignored -> probeMessageData(resources, layout, rootId));
    }

    private static boolean probeMessageData(Resources resources, int layout, int rootId) {
        try (XmlResourceParser parser = resources.getLayout(layout)) {
            int event;
            do { event = parser.next(); } while (event != XmlPullParser.START_TAG && event != XmlPullParser.END_DOCUMENT);
            String name = parser.getName();
            if (!("com.android.internal.widget.ConversationLayout".equals(name)
                    || "com.android.internal.widget.MessagingLayout".equals(name))
                    || parser.getAttributeResourceValue("http://schemas.android.com/apk/res/android", "id", 0) != rootId)
                return false;
            NotificationAppearanceHookProfile.Image capabilities = imageCapabilities();
            return "com.android.internal.widget.ConversationLayout".equals(name)
                    ? capabilities.conversationData != null : capabilities.messagingData != null;
        } catch (Resources.NotFoundException | XmlPullParserException | IOException unavailable) {
            return false;
        }
    }

    private ImagePreviewPresentation() {}
}
