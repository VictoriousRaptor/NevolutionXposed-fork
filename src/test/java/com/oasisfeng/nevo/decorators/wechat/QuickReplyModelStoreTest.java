package com.oasisfeng.nevo.decorators.wechat;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;
import org.robolectric.shadows.ShadowLog;

import java.io.ByteArrayInputStream;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.List;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 33, manifest = Config.NONE)
public class QuickReplyModelStoreTest {
    private static final String COLLOQUIAL_QUESTION = "走到哪一站啦";
    private static final CharSequence[] TRAVEL = {"马上到", "在路上了", "刚出发", "稍等一下"};

    @Test public void matchNeverLoadsTheModelOnDemand() {
        QuickReplyModelStore store = new QuickReplyModelStore(
                () -> { throw new AssertionError("Unexpected remote load"); },
                () -> { throw new AssertionError("Unexpected bundled load"); });
        assertNull(store.match(COLLOQUIAL_QUESTION, false));
    }

    @Test public void preloadIsIdempotentAndPublishesBundledModelAfterBackgroundTask() {
        QuickReplyModelStore store = new QuickReplyModelStore();
        List<Runnable> scheduled = new ArrayList<>();
        store.preloadAsync(scheduled::add);
        store.preloadAsync(scheduled::add);
        assertEquals(1, scheduled.size());
        assertNull(store.match(COLLOQUIAL_QUESTION, false));
        scheduled.get(0).run();
        assertArrayEquals(TRAVEL, store.match(COLLOQUIAL_QUESTION, false));
        store.preloadAsync(scheduled::add);
        assertEquals(1, scheduled.size());
    }

    @Test public void usesValidRemoteOverrideWithoutOpeningBundledModel() {
        QuickReplyModelStore store = new QuickReplyModelStore(
                () -> new ByteArrayInputStream(QuickReplySemanticModelTest.fixture(0, 50)),
                () -> { throw new AssertionError("Unexpected bundled load"); });
        store.preloadAsync(Runnable::run);
        assertArrayEquals(new CharSequence[]{"测试回复"}, store.match("ab", false));
        assertNull(store.match(COLLOQUIAL_QUESTION, false));
    }

    @Test public void fallsBackToBundledModelIfRemoteIsCorruptOrUnavailable() {
        QuickReplyModelStore corrupt = new QuickReplyModelStore(
                () -> new ByteArrayInputStream(new byte[0]), QuickReplyModelStoreTest::openBundled);
        corrupt.preloadAsync(Runnable::run);
        assertArrayEquals(TRAVEL, corrupt.match(COLLOQUIAL_QUESTION, false));

        QuickReplyModelStore missingFramework = new QuickReplyModelStore(
                () -> { throw new NoClassDefFoundError("synthetic missing framework"); },
                QuickReplyModelStoreTest::openBundled);
        missingFramework.preloadAsync(Runnable::run);
        assertArrayEquals(TRAVEL, missingFramework.match(COLLOQUIAL_QUESTION, false));
    }

    @Test public void missingResourceLogsOneSanitizedFailureAndDegradesGracefully() {
        QuickReplyModelStore store = new QuickReplyModelStore(() -> null, () -> null);
        ShadowLog.clear();
        store.preloadAsync(Runnable::run);
        store.preloadAsync(Runnable::run);
        assertNull(store.match(COLLOQUIAL_QUESTION, true));
        List<ShadowLog.LogItem> logs = ShadowLog.getLogsForTag("WeChat.QuickReply");
        assertEquals(1, logs.size());
        assertEquals("stage=semantic_unavailable reason=resource_missing", logs.get(0).msg);
    }

    private static InputStream openBundled() {
        return QuickReplySemanticModel.class.getClassLoader().getResourceAsStream(QuickReplyModelStore.CLASSPATH_RESOURCE);
    }
}
