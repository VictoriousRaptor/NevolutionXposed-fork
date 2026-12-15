package com.oasisfeng.nevo.decorators.wechat;

import java.lang.reflect.Array;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.List;

/** Exact framework cleanup signatures, kept together so callers from different layouts cannot mix. */
final class NotificationMarkdownHookProfile {
    final Method cleanup;
    final Method[] callers;
    final Field textField;

    private NotificationMarkdownHookProfile(Method cleanup, Method[] callers, Field textField) {
        this.cleanup = cleanup;
        this.callers = callers;
        this.textField = textField;
    }

    static NotificationMarkdownHookProfile resolve(Class<?> message, Class<?> style,
                                                    Class<?> bundle, Class<?> remoteViews)
            throws ReflectiveOperationException {
        try { return legacy(message, style, bundle, remoteViews); }
        catch (NoSuchMethodException unavailable) { /* Resolve the newer layout as a complete chain. */ }

        Method cleanup = WeChatReflect.declaredMethod(message, "stripNonStyleSpans", void.class, false);
        Field text = WeChatReflect.declaredField(message, "mText", CharSequence.class);
        if (Modifier.isFinal(text.getModifiers()))
            throw new NoSuchFieldException("Unsupported message text field");
        Method[] callers = {
                WeChatReflect.declaredMethod(style, "getBundleArrayForMessages", Array.newInstance(bundle, 0).getClass(),
                        true, List.class, boolean.class),
                WeChatReflect.declaredMethod(style, "addExtras", void.class, false, bundle, boolean.class),
                WeChatReflect.declaredMethod(style, "makeMessagingView", remoteViews, false, int.class)
        };
        return new NotificationMarkdownHookProfile(cleanup, callers, text);
    }

    private static NotificationMarkdownHookProfile legacy(Class<?> message, Class<?> style,
                                                           Class<?> bundle, Class<?> remoteViews)
            throws NoSuchMethodException {
        Method cleanup = WeChatReflect.declaredMethod(message, "stripNonStyleSpans", CharSequence.class, false,
                CharSequence.class);
        Method[] callers = {
                WeChatReflect.declaredMethod(message, "ensureColorContrastOrStripStyling", void.class, false, int.class),
                WeChatReflect.declaredMethod(style, "getBundleArrayForMessages", Array.newInstance(bundle, 0).getClass(),
                        true, List.class, boolean.class, int.class),
                WeChatReflect.declaredMethod(style, "addExtras", void.class, false, bundle, boolean.class, int.class),
                WeChatReflect.declaredMethod(style, "makeMessagingView", remoteViews, false, int.class)
        };
        return new NotificationMarkdownHookProfile(cleanup, callers, null);
    }
}
