package com.oasisfeng.nevo.decorators.wechat;

import android.os.ParcelFileDescriptor;
import android.util.Log;

import androidx.annotation.Nullable;

import com.oasisfeng.nevo.xposed.BuildConfig;
import com.oasisfeng.nevo.xposed.compat.XposedBridge;

import java.io.IOException;
import java.io.InputStream;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Consumer;
import java.util.function.Supplier;

/** Loads the optional semantic model on the decorator's background executor. */
final class QuickReplyModelStore implements QuickReply.SemanticMatcher {
    static final String REMOTE_FILE_NAME = "quick_reply_semantic.nxqr";
    static final String CLASSPATH_RESOURCE = "com/oasisfeng/nevo/decorators/wechat/quick_reply_semantic.nxqr";
    private static final String TAG = "WeChat.QuickReply";

    private final Supplier<InputStream> remote;
    private final Supplier<InputStream> bundled;
    private final AtomicBoolean preloadScheduled = new AtomicBoolean();
    private volatile QuickReplySemanticModel model;

    QuickReplyModelStore() {
        this(QuickReplyModelStore::openRemote,
                () -> QuickReplySemanticModel.class.getClassLoader().getResourceAsStream(CLASSPATH_RESOURCE));
    }

    QuickReplyModelStore(Supplier<InputStream> remote, Supplier<InputStream> bundled) {
        this.remote = remote;
        this.bundled = bundled;
    }

    void preloadAsync(Consumer<Runnable> backgroundRunner) {
        if (preloadScheduled.compareAndSet(false, true)) backgroundRunner.accept(this::load);
    }

    @Nullable private static InputStream openRemote() {
        ParcelFileDescriptor file = XposedBridge.openRemoteFileOrNull(REMOTE_FILE_NAME);
        return file == null ? null : new ParcelFileDescriptor.AutoCloseInputStream(file);
    }

    private void load() {
        long started = System.nanoTime();
        QuickReplySemanticModel loaded = null;
        try {
            loaded = read(remote);
        } catch (IOException | RuntimeException | LinkageError ignored) {
            // The remote override is optional, including when libxposed is unavailable in host tests.
        }
        String source = "remote";
        if (loaded == null) {
            source = "bundled";
            try {
                loaded = read(bundled);
                if (loaded == null) {
                    unavailable("resource_missing");
                    return;
                }
            } catch (QuickReplySemanticModel.FormatException failure) {
                unavailable("invalid_format");
                return;
            } catch (IOException failure) {
                unavailable("io_error");
                return;
            } catch (RuntimeException failure) {
                unavailable("load_failed");
                return;
            }
        }
        model = loaded;
        Log.i(TAG, "stage=semantic_ready format=nxqr_v1 source=" + source + " vocab=" + loaded.vocabCount()
                + " dim=" + loaded.dim() + " intents=" + loaded.intentCount()
                + " loadMs=" + ((System.nanoTime() - started) / 1_000_000));
    }

    @Nullable private static QuickReplySemanticModel read(Supplier<InputStream> supplier) throws IOException {
        try (InputStream stream = supplier.get()) {
            return stream == null ? null : QuickReplySemanticModel.load(stream);
        }
    }

    private static void unavailable(String reason) {
        Log.w(TAG, "stage=semantic_unavailable reason=" + reason);
    }

    @Nullable @Override public CharSequence[] match(String sentence, boolean groupChat) {
        QuickReplySemanticModel current = model;
        if (current == null) return null;
        QuickReplySemanticModel.Evaluation result = current.evaluate(sentence, groupChat);
        if (BuildConfig.DEBUG) {
            Log.d(TAG, "stage=semantic_eval group=" + groupChat + " hit=" + result.hit() + " sink=" + result.sink()
                    + " intentId=" + result.intentId() + " scoreBucket=" + bucket(result.bestScore())
                    + " marginBucket=" + bucket(result.margin()) + " latencyUs=" + result.latencyUs());
        }
        return result.choices();
    }

    private static String bucket(float value) {
        return Float.isFinite(value) ? Integer.toString((int) Math.floor(value * 10)) : "na";
    }
}
