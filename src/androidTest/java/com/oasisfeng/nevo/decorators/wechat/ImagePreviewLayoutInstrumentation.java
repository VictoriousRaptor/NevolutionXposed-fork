package com.oasisfeng.nevo.decorators.wechat;

import android.app.Instrumentation;
import android.app.Notification;
import android.app.PendingIntent;
import android.app.Person;
import android.app.RemoteInput;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageManager;
import android.graphics.Bitmap;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.drawable.Icon;
import android.os.Parcel;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.RemoteViews;
import android.widget.TextView;

import com.oasisfeng.nevo.xposed.R;

import java.util.concurrent.atomic.AtomicReference;

/** Framework/resource checks of the production layout, without sending WeChat messages. */
@androidx.annotation.RequiresApi(28)
final class ImagePreviewLayoutInstrumentation {
    static void pictureAndPlaceholderAreExclusive(Instrumentation instrumentation) {
        Context module = instrumentation.getTargetContext();
        Person peer = new Person.Builder().setName("Synthetic peer").build();
        Notification.MessagingStyle.Message imageMessage = new Notification.MessagingStyle.Message("[图片]", 100, peer);
        imageMessage.getExtras().putLong(NotificationMessages.SERVER_ID, 9001);
        Notification current = new Notification.Builder(module, "synthetic-picture-placeholder")
                .setSmallIcon(android.R.drawable.ic_dialog_info)
                .setStyle(new Notification.MessagingStyle(new Person.Builder().setName("Synthetic self").build())
                        .setConversationTitle("Synthetic chat").addMessage(imageMessage)).build();
        current.extras.putLong(ImagePreviewLoader.TOKEN, 92);
        // recoverBuilder/build may reuse current: keep the pending phase independent of the ready preview.
        Notification pendingSource = roundTrip(current);
        Notification preview = roundTrip(ImagePreviewLoader.buildPreviewNotification(module, module.getApplicationInfo(),
                current, Bitmap.createBitmap(40, 80, Bitmap.Config.ARGB_8888), 92, 9001));
        Notification withoutPicture = roundTrip(preview);
        withoutPicture.extras.remove(Notification.EXTRA_PICTURE);
        withoutPicture.extras.remove(Notification.EXTRA_PICTURE_ICON);
        AtomicReference<Throwable> failure = new AtomicReference<>();
        instrumentation.runOnMainSync(() -> {
            try {
                RemoteViews pending = Notification.Builder.recoverBuilder(module, pendingSource).createBigContentView();
                RemoteViews pendingView = WeChatNotificationAppearance.withImagePreview(pending, module.getResources(),
                        module.getApplicationInfo(), pendingSource);
                boolean pendingReinflate = ImagePreviewPresentation.hasReapplyDisallowed(pendingView);
                View pendingRoot = applyAndLayout(pendingView, module);
                check(hasText(pendingRoot, "[图片]"), "pending image lost its text fallback");
                RemoteViews nativePreview = Notification.Builder.recoverBuilder(module, preview).createBigContentView();
                RemoteViews expanded = WeChatNotificationAppearance.withImagePreview(nativePreview, module.getResources(),
                        module.getApplicationInfo(), preview);
                View root = applyAndLayout(expanded, module);
                int rootId = module.getResources().getIdentifier("status_bar_latest_event_content", "id", "android");
                boolean supported = ImagePreviewPresentation.supportsMessageData(module.getResources(), nativePreview.getLayoutId(), rootId)
                        && pendingReinflate && ImagePreviewPresentation.hasReapplyDisallowed(expanded);
                check(supported ? root.findViewById(R.id.wechat_preview_image) != null && !hasText(root, "[图片]")
                        : root.findViewById(R.id.wechat_preview_image) == null && hasText(root, "[图片]"),
                        "picture and its placeholder were displayed together, or both were lost");
                RemoteViews nativeFallback = Notification.Builder.recoverBuilder(module, withoutPicture).createBigContentView();
                RemoteViews fallbackView = WeChatNotificationAppearance.withImagePreview(nativeFallback, module.getResources(),
                        module.getApplicationInfo(), withoutPicture);
                View fallbackRoot = applyAndLayout(fallbackView, module);
                check(fallbackRoot.findViewById(R.id.wechat_preview_image) == null && hasText(fallbackRoot, "[图片]"),
                        "picture removal did not restore the source placeholder");
                check("[图片]".contentEquals(((android.os.Bundle) preview.extras.getParcelableArray(
                        Notification.EXTRA_MESSAGES)[0]).getCharSequence("text")), "rendering mutated the stored transcript");
            } catch (Throwable error) { failure.set(error); }
        });
        if (failure.get() != null) throw new AssertionError("Picture/placeholder transition failed", failure.get());
    }

    static void imageMessageIdentitySurvivesLaterText(Instrumentation instrumentation) {
        Context module = instrumentation.getTargetContext();
        Person peer = new Person.Builder().setName("Synthetic peer").build();
        Notification.MessagingStyle.Message image = new Notification.MessagingStyle.Message("[图片]", 100, peer);
        image.getExtras().putLong(NotificationMessages.SERVER_ID, 9001);
        Notification.MessagingStyle.Message text = new Notification.MessagingStyle.Message("Synthetic later text", 101, peer);
        text.getExtras().putLong(NotificationMessages.SERVER_ID, 9002);
        Notification current = new Notification.Builder(module, "synthetic-picture-followed-by-text")
                .setSmallIcon(android.R.drawable.ic_dialog_info)
                .setStyle(new Notification.MessagingStyle(new Person.Builder().setName("Synthetic self").build())
                        .addMessage(image).addMessage(text)).build();
        current.extras.putLong(NotificationMessages.SERVER_ID, 9002);
        Notification preview = roundTrip(ImagePreviewLoader.buildPreviewNotification(module, module.getApplicationInfo(),
                current, Bitmap.createBitmap(20, 20, Bitmap.Config.ARGB_8888), 93, 9001));
        ImagePreviewPresentation.Preview display = ImagePreviewPresentation.parseMessages(preview.extras)
                .splitAtImage(preview.extras, preview.extras.getLong(ImagePreviewLoader.IMAGE_MESSAGE_ID));
        check(display != null && preview.extras.getLong(ImagePreviewLoader.IMAGE_MESSAGE_ID) == 9001,
                "later text changed the displayed image identity");
        android.os.Parcelable[] messages = display.throughImage().getParcelableArray(Notification.EXTRA_MESSAGES);
        check(messages.length == 1 && "".contentEquals(((android.os.Bundle) messages[0]).getCharSequence("text"))
                && "Synthetic later text".contentEquals(display.followingText()),
                "presentation suppressed the wrong message");
        check("[图片]".contentEquals(((android.os.Bundle) preview.extras.getParcelableArray(
                Notification.EXTRA_MESSAGES)[0]).getCharSequence("text")), "presentation changed the source message");
        AtomicReference<Throwable> failure = new AtomicReference<>();
        instrumentation.runOnMainSync(() -> {
            try {
                RemoteViews original = Notification.Builder.recoverBuilder(module, preview).createBigContentView();
                RemoteViews expanded = WeChatNotificationAppearance.withImagePreview(original, module.getResources(),
                        module.getApplicationInfo(), preview);
                View root = applyAndLayout(expanded, module);
                ImageView picture = root.findViewById(R.id.wechat_preview_image);
                TextView later = root.findViewById(R.id.wechat_preview_following);
                check(picture != null && picture.getHeight() > 0 && later != null && later.getHeight() > 0
                        && later.getTop() >= picture.getBottom() && "Synthetic later text".contentEquals(later.getText()),
                        "later text was not rendered below the image");
            } catch (ReflectiveOperationException | RuntimeException | AssertionError error) { failure.set(error); }
        });
        if (failure.get() != null) throw new AssertionError("Image order failed", failure.get());
    }

    private static boolean hasText(View root, String expected) {
        if (root instanceof TextView && expected.contentEquals(((TextView) root).getText())) return true;
        if (root instanceof android.view.ViewGroup) {
            android.view.ViewGroup group = (android.view.ViewGroup) root;
            for (int i = 0; i < group.getChildCount(); i++) if (hasText(group.getChildAt(i), expected)) return true;
        }
        return false;
    }

    private static View applyAndLayout(RemoteViews views, Context context) {
        View root = views.apply(context, new FrameLayout(context));
        float density = context.getResources().getDisplayMetrics().density;
        root.measure(View.MeasureSpec.makeMeasureSpec(Math.round(320 * density), View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(Math.round(1000 * density), View.MeasureSpec.AT_MOST));
        root.layout(0, 0, root.getMeasuredWidth(), root.getMeasuredHeight());
        return root;
    }

	static void verifiedImageIdentitySurvivesPreviewRoundTrip(Instrumentation instrumentation) {
		Context module = instrumentation.getTargetContext();
		Notification current = new Notification.Builder(module, "synthetic-image-identity")
				.setSmallIcon(android.R.drawable.ic_dialog_info).setContentText("[图片]").build();
		current.extras.putBoolean(WeChatRecallEvents.VERIFIED_KEY, true);
		current.extras.putString(NotificationMessages.KEY, "synthetic-chat");
		current.extras.putLong(NotificationMessages.SERVER_ID, 9001);
		ImagePreviewLoader.Identity captured = ImagePreviewLoader.notificationIdentity(current);
		check(captured != null, "verified source identity was not captured");
		Notification preview = roundTrip(ImagePreviewLoader.buildPreviewNotification(module, module.getApplicationInfo(),
				current, Bitmap.createBitmap(20, 20, Bitmap.Config.ARGB_8888), 91));
		check(captured.equals(ImagePreviewLoader.notificationIdentity(preview)), "preview lost verified source identity");
		current.extras.putString(NotificationMessages.KEY, "synthetic-other-chat");
		current.extras.putLong(NotificationMessages.SERVER_ID, 9002);
		check("synthetic-chat".equals(captured.talker()) && captured.serverId() == 9001,
				"notification mutation changed the captured image identity");
		preview.extras.remove(WeChatRecallEvents.VERIFIED_KEY);
		check(ImagePreviewLoader.notificationIdentity(preview) == null, "unverified extras supplied an image identity");
	}

    /** Message start of each known expanded template, from the framework dimension its message icon column uses. */
    private static int expectedImageInset(android.content.res.Resources resources, int layoutId) {
        String layout = resources.getResourceEntryName(layoutId);
        String dimen = switch (layout) {
            case "notification_template_material_conversation" -> "conversation_content_start";
            case "notification_2025_template_expanded_conversation", "notification_2025_template_expanded_messaging" ->
                    "notification_2025_content_margin_start";
            case "notification_template_expanded_conversation", "notification_template_expanded_messaging" ->
                    "notification_content_margin_start";
            case "notification_template_material_big_messaging", "notification_template_material_messaging" -> null;
            default -> throw new AssertionError("unknown expanded messaging template " + layout);
        };
        if (dimen == null) return 0;
        int id = resources.getIdentifier(dimen, "dimen", "android");
        check(id != 0, "missing inset dimen " + dimen + " for " + layout);
        return resources.getDimensionPixelSize(id);
    }

    /** Picture start in card coordinates; templates without an inset contract only check padding elsewhere. */
    private static void checkImageStart(View root, View image, int expected) {
        if (expected == 0) return;
        Rect bounds = new Rect();
        image.getDrawingRect(bounds);
        ((android.view.ViewGroup) root).offsetDescendantRectToMyCoords(image, bounds);
        int start = root.getLayoutDirection() == View.LAYOUT_DIRECTION_RTL ? root.getWidth() - bounds.right : bounds.left;
        check(start == expected, "image start=" + start + " expected=" + expected);
    }

    static void fitStartAndActions(Instrumentation instrumentation) {
        Context module = instrumentation.getTargetContext();
        verify(instrumentation, module, module);
        verifyGroup(instrumentation, module);
        try {
            Context wechat = module.createPackageContext("com.tencent.mm", Context.CONTEXT_IGNORE_SECURITY);
            verify(instrumentation, wechat, module);
        } catch (android.content.pm.PackageManager.NameNotFoundException absent) {
            throw new AssertionError("Installed WeChat context required for cross-package resource check", absent);
        }
    }

    static void messagingImageUsesSystemContentInset(Instrumentation instrumentation) {
        Context module = instrumentation.getTargetContext();
        for (boolean group : new boolean[]{false, true}) {
            Notification current = new Notification.Builder(module, "synthetic-image-alignment")
                    .setSmallIcon(android.R.drawable.ic_dialog_info)
                    .setStyle(new Notification.MessagingStyle(new Person.Builder().setName("Synthetic self").build())
                            .setConversationTitle("Synthetic chat").setGroupConversation(group)
                            .addMessage("[图片]", 100, new Person.Builder().setName("Synthetic peer").build()))
                    .build();
            Notification preview = ImagePreviewLoader.buildPreviewNotification(module, module.getApplicationInfo(),
                    current, Bitmap.createBitmap(40, 80, Bitmap.Config.ARGB_8888), group ? 83 : 82);
            AtomicReference<Throwable> failure = new AtomicReference<>();
            instrumentation.runOnMainSync(() -> {
                try {
                    RemoteViews original = Notification.Builder.recoverBuilder(module, preview).createBigContentView();
                    int expectedInset = expectedImageInset(module.getResources(), original.getLayoutId());
                    RemoteViews expanded = WeChatNotificationAppearance.withImagePreview(original, module.getResources(),
                            module.getApplicationInfo(), preview);
                    View root = applyAndLayout(expanded, module);
                    View image = root.findViewById(R.id.wechat_preview_block);
                    check(image != null && image.getPaddingStart() == expectedInset && image.getPaddingEnd() == 0,
                            "image did not align to the system content inset: expected=" + expectedInset
                                    + " actual=" + (image == null ? "missing" : image.getPaddingStart()));
                    checkImageStart(root, root.findViewById(R.id.wechat_preview_image), expectedInset);
                } catch (Throwable error) { failure.set(error); }
            });
            if (failure.get() != null) throw new AssertionError("Messaging image alignment failed", failure.get());
        }
        Notification fallback = ImagePreviewLoader.buildPreviewNotification(module, module.getApplicationInfo(),
                new Notification.Builder(module, "synthetic-image-alignment")
                        .setSmallIcon(android.R.drawable.ic_dialog_info).setContentTitle("Synthetic chat").build(),
                Bitmap.createBitmap(40, 80, Bitmap.Config.ARGB_8888), 84);
        check(fallback.bigContentView != null && fallback.bigContentView.getLayoutId() == R.layout.wechat_image_preview,
                "non-MessagingStyle fallback layout changed");
    }

    static void offloadedPictureIconStillRenders(Instrumentation instrumentation) {
        Context module = instrumentation.getTargetContext();
        Bitmap bitmap = Bitmap.createBitmap(40, 80, Bitmap.Config.ARGB_8888);
        Notification current = new Notification.Builder(module, "synthetic-offloaded-preview")
                .setSmallIcon(android.R.drawable.ic_dialog_info)
                .setStyle(new Notification.MessagingStyle(new Person.Builder().setName("Synthetic self").build())
                        .setConversationTitle("Synthetic chat").setGroupConversation(false)
                        .addMessage("[图片]", 100, new Person.Builder().setName("Synthetic peer").build()))
                .build();
        Notification preview = ImagePreviewLoader.buildPreviewNotification(module, module.getApplicationInfo(), current, bitmap, 81);
        preview.extras.remove(Notification.EXTRA_PICTURE);
        preview.extras.putParcelable(Notification.EXTRA_PICTURE_ICON, Icon.createWithBitmap(bitmap));
        preview = roundTrip(preview);
        Notification offloaded = preview;
        AtomicReference<Throwable> failure = new AtomicReference<>();
        instrumentation.runOnMainSync(() -> {
            try {
                RemoteViews original = Notification.Builder.recoverBuilder(module, offloaded).createBigContentView();
                RemoteViews expanded = WeChatNotificationAppearance.withImagePreview(original, module.getResources(),
                        module.getApplicationInfo(), offloaded);
                View root = expanded.apply(module, new FrameLayout(module));
                ImageView image = root.findViewById(R.id.wechat_preview_image);
                check(image != null && image.getDrawable() != null, "offloaded picture icon was omitted");
            } catch (Throwable error) { failure.set(error); }
        });
        if (failure.get() != null) throw new AssertionError("Offloaded picture rendering failed", failure.get());
    }

    private static void verifyGroup(Instrumentation instrumentation, Context module) {
        Notification.MessagingStyle style = new Notification.MessagingStyle(new Person.Builder().setName("Synthetic self").build())
                .setConversationTitle("Synthetic group").setGroupConversation(true)
                .addMessage("Synthetic first", 97, new Person.Builder().setName("Synthetic sender A").build())
                .addMessage("Synthetic second", 98, new Person.Builder().setName("Synthetic sender B").build())
                .addMessage("Synthetic third", 99, new Person.Builder().setName("Synthetic sender C").build())
                .addMessage("[图片]", 100, new Person.Builder().setName("Synthetic sender").build());
        Notification current = new Notification.Builder(module, "synthetic-group-preview")
                .setSmallIcon(android.R.drawable.ic_dialog_info)
                .setLargeIcon(Icon.createWithBitmap(Bitmap.createBitmap(24, 24, Bitmap.Config.ARGB_8888)))
                .setStyle(style).build();
        Notification preview = roundTrip(ImagePreviewLoader.buildPreviewNotification(module, module.getApplicationInfo(), current,
                Bitmap.createBitmap(40, 80, Bitmap.Config.ARGB_8888), 80));
        check(WeChatNotificationAppearance.isMessaging(preview), "group preview lost messaging template");
        check(preview.extras.getBoolean("android.isGroupConversation"), "group preview lost group marker");
        AtomicReference<Throwable> failure = new AtomicReference<>();
        instrumentation.runOnMainSync(() -> {
            try {
                Notification.Builder builder = Notification.Builder.recoverBuilder(module, preview).setStyle(style);
                NotificationAppearanceHookProfile.Avatar avatar = NotificationAppearanceHookProfile.avatar(
                        Notification.MessagingStyle.class, Notification.Style.class, Notification.Builder.class,
                        Context.class, Notification.class, Icon.class, RemoteViews.class);
                WeChatNotificationAppearance.useNativeAvatar(avatar, style, preview);
                check(avatar.conversationType.getInt(style) == 1, "group picture did not use conversation layout");
                RemoteViews original = builder.createBigContentView();
                RemoteViews expanded = WeChatNotificationAppearance.withImagePreview(original, module.getResources(),
                        module.getApplicationInfo(), preview);
                check(expanded != original, "group image mutated the original template");
                View root = expanded.apply(module, new FrameLayout(module));
                ImageView image = root.findViewById(R.id.wechat_preview_image);
                check(image != null && image.getScaleType() == ImageView.ScaleType.FIT_START, "group preview lost fitStart");
                float density = module.getResources().getDisplayMetrics().density;
                root.measure(View.MeasureSpec.makeMeasureSpec(Math.round(320 * density), View.MeasureSpec.EXACTLY),
                        View.MeasureSpec.makeMeasureSpec(Math.round(480 * density), View.MeasureSpec.AT_MOST));
                root.layout(0, 0, root.getMeasuredWidth(), root.getMeasuredHeight());
                checkImageStart(root, image, expectedImageInset(module.getResources(), original.getLayoutId()));
                Rect imageBounds = new Rect();
                image.getDrawingRect(imageBounds);
                ((android.view.ViewGroup) root).offsetDescendantRectToMyCoords(image, imageBounds);
                check(image.getHeight() > 0 && imageBounds.bottom <= root.getHeight(), "group history clipped picture");
                check(root.findViewById(R.id.wechat_preview_title) == null, "group preview added a custom title");
                check(hasText(root, "Synthetic group"), "group conversation title changed");
                check(original.apply(module, new FrameLayout(module)).findViewById(R.id.wechat_preview_image) == null,
                        "cached messaging template retained image");
                expanded.reapply(module, root);
                android.view.ViewGroup column = (android.view.ViewGroup)
                        root.findViewById(R.id.wechat_preview_block).getParent();
                int images = 0;
                for (int i = 0; i < column.getChildCount(); i++)
                    if (column.getChildAt(i).getId() == R.id.wechat_preview_block) images++;
                check(images == 1, "reapply duplicated the group picture");
                new ImagePreviewLoader(null).discard("synthetic-group", 780, preview);
                RemoteViews cleared = WeChatNotificationAppearance.withImagePreview(original, module.getResources(),
                        module.getApplicationInfo(), preview);
                cleared.reapply(module, root);
                check(root.findViewById(R.id.wechat_preview_image) == null, "discarded group preview returned");
            } catch (Throwable error) { failure.set(error); }
        });
        if (failure.get() != null) throw new AssertionError("Group messaging image rendering failed", failure.get());
    }

    private static void verify(Instrumentation instrumentation, Context owner, Context module) {
        PendingIntent reply = PendingIntent.getBroadcast(module, 777,
                new Intent("synthetic.preview.reply").setPackage(module.getPackageName()),
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_MUTABLE);
        Notification current = new Notification.Builder(owner, "synthetic-preview")
                .setSmallIcon(android.R.drawable.ic_dialog_info).setContentTitle("Synthetic chat")
                .setContentText("[图片]").setWhen(100)
                .setLargeIcon(Icon.createWithBitmap(Bitmap.createBitmap(24, 24, Bitmap.Config.ARGB_8888)))
                .setStyle(new Notification.MessagingStyle(new Person.Builder().setName("Synthetic self").build())
                        .setConversationTitle("Synthetic chat").setGroupConversation(false)
                        .addMessage("[图片]", 100, new Person.Builder().setName("Synthetic peer").build()))
                .addAction(new Notification.Action.Builder(null, "Reply", reply)
                        .addRemoteInput(new RemoteInput.Builder("synthetic-input").build()).build()).build();
        current.extras.putString(NotificationMessages.KEY, "synthetic-chat");
        Bitmap bitmap = Bitmap.createBitmap(40, 80, Bitmap.Config.ARGB_8888);
        Notification preview = roundTrip(ImagePreviewLoader.buildPreviewNotification(owner, module.getApplicationInfo(), current, bitmap, 77));
        check(ImagePreviewLoader.isPreview(preview), "preview marker lost");
        check("[图片]".contentEquals(preview.extras.getCharSequence(Notification.EXTRA_TEXT)), "placeholder changed");
        check("synthetic-chat".equals(preview.extras.getString(NotificationMessages.KEY)), "identity lost");
        check((preview.flags & Notification.FLAG_ONLY_ALERT_ONCE) != 0, "preview update would alert again");
        check(preview.actions != null && preview.actions.length == 1
                && preview.actions[0].actionIntent.equals(reply)
                && "synthetic-input".equals(preview.actions[0].getRemoteInputs()[0].getResultKey()), "reply action changed");
        check("android.app.Notification$MessagingStyle".equals(preview.extras.getString(Notification.EXTRA_TEMPLATE)),
                "private image replaced the messaging template");
        check(preview.bigContentView == null, "private image installed a custom title layout");
        AtomicReference<Throwable> failure = new AtomicReference<>();
        instrumentation.runOnMainSync(() -> {
            try {
                Notification.MessagingStyle style = new Notification.MessagingStyle(
                        new Person.Builder().setName("Synthetic self").build())
                        .setConversationTitle("Synthetic chat").setGroupConversation(false)
                        .addMessage("[图片]", 100, new Person.Builder().setName("Synthetic peer").build());
                NotificationAppearanceHookProfile.Avatar avatar = NotificationAppearanceHookProfile.avatar(
                        Notification.MessagingStyle.class, Notification.Style.class, Notification.Builder.class,
                        Context.class, Notification.class, Icon.class, RemoteViews.class);
                WeChatNotificationAppearance.useNativeAvatar(avatar, style, preview);
                check(avatar.conversationType.getInt(style) == 1, "private picture lost native avatar badge layout");
                RemoteViews original = Notification.Builder.recoverBuilder(owner, preview).setStyle(style).createBigContentView();
                View root = WeChatNotificationAppearance.withImagePreview(original, module.getResources(),
                        module.getApplicationInfo(), preview).apply(module, new FrameLayout(module));
                int width = Math.round(320 * module.getResources().getDisplayMetrics().density);
                root.measure(View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
                        View.MeasureSpec.makeMeasureSpec(width * 2, View.MeasureSpec.AT_MOST));
                root.layout(0, 0, root.getMeasuredWidth(), root.getMeasuredHeight());
                ImageView image = root.findViewById(R.id.wechat_preview_image);
                check(image != null && image.getScaleType() == ImageView.ScaleType.FIT_START, "fitStart missing");
                checkImageStart(root, image, expectedImageInset(module.getResources(), original.getLayoutId()));
                RectF area = new RectF(image.getDrawable().getBounds());
                image.getImageMatrix().mapRect(area);
                check(Math.abs(area.left) < 1 && Math.abs(area.top) < 1, "image is not top-left aligned");
                check(area.right <= image.getWidth() + 1 && area.bottom <= image.getHeight() + 1, "image cropped");
                check(Math.abs(area.width() / area.height() - .5f) < .01f, "aspect ratio changed");
            } catch (Throwable error) { failure.set(error); }
        });
        if (failure.get() != null) throw new AssertionError("Production expanded layout failed", failure.get());
    }

    static void discardClearsLayout(Context context) {
        Notification current = new Notification.Builder(context, "synthetic-preview")
                .setSmallIcon(android.R.drawable.ic_dialog_info).setContentTitle("Synthetic chat")
                .setContentText("[图片]").build();
        Notification preview = ImagePreviewLoader.buildPreviewNotification(context, context.getApplicationInfo(), current,
                Bitmap.createBitmap(40, 80, Bitmap.Config.ARGB_8888), 78);
        preview.extras.putParcelable(Notification.EXTRA_PICTURE_ICON,
                Icon.createWithBitmap(Bitmap.createBitmap(40, 80, Bitmap.Config.ARGB_8888)));
        new ImagePreviewLoader(null).discard("synthetic", 778, preview);
        check(!ImagePreviewLoader.isPreview(preview), "discard kept preview marker");
        check(preview.bigContentView == null, "discard kept image layout");
        check(!preview.extras.containsKey(Notification.EXTRA_PICTURE), "discard kept picture");
        check(!preview.extras.containsKey(Notification.EXTRA_PICTURE_ICON), "discard kept offloaded picture icon");
        check(!preview.extras.containsKey(ImagePreviewLoader.IMAGE_MESSAGE_ID), "discard kept displayed image identity");
    }

    static void modulePackageLookupUnavailable(Context context) {
        // A nonexistent package guarantees lookup denial even though this runner uses the module UID.
        ApplicationInfo hidden = new ApplicationInfo(context.getApplicationInfo());
        hidden.packageName = "synthetic.hidden.preview";
        try {
            context.getPackageManager().getApplicationInfo(hidden.packageName, 0);
            throw new AssertionError("Synthetic hidden package unexpectedly exists");
        } catch (PackageManager.NameNotFoundException expected) { /* Reproduce the failed lookup. */ }
        try {
            new RemoteViews(hidden.packageName, R.layout.wechat_image_preview);
            throw new AssertionError("Package-name constructor should fail in this environment");
        } catch (IllegalArgumentException expected) { /* The production bug used this constructor. */ }
        Notification current = new Notification.Builder(context, "synthetic-preview")
                .setSmallIcon(android.R.drawable.ic_dialog_info).setContentText("[图片]").build();
        Notification preview = roundTrip(ImagePreviewLoader.buildPreviewNotification(context, hidden, current,
                Bitmap.createBitmap(40, 80, Bitmap.Config.ARGB_8888), 79));
        check(ImagePreviewLoader.isPreview(preview), "blocked lookup prevented image preview creation");
        check(preview.bigContentView != null && hidden.packageName.equals(preview.bigContentView.getPackage()),
                "explicit ApplicationInfo was not preserved");
        check(preview.bigContentView.getLayoutId() == R.layout.wechat_image_preview, "layout id changed");
        check(preview.extras.containsKey(Notification.EXTRA_PICTURE), "blocked lookup lost picture");
    }

    private static Notification roundTrip(Notification notification) {
        Parcel parcel = Parcel.obtain();
        try {
            notification.writeToParcel(parcel, 0);
            parcel.setDataPosition(0);
            return Notification.CREATOR.createFromParcel(parcel);
        } finally { parcel.recycle(); }
    }

    private static void check(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }
}
