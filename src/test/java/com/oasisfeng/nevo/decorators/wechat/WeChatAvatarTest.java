package com.oasisfeng.nevo.decorators.wechat;

import android.graphics.Bitmap;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.TreeMap;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Supplier;

import static org.junit.Assert.*;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 28, manifest = Config.NONE)
public class WeChatAvatarTest {
    public static class RecordingAvatar {
        static String requested;
        public static android.graphics.Bitmap a(String key) { requested = key; return null; }
    }

    @Test public void verifiedGroupIdentityCanWarmItsAvatar() throws Exception {
        WeChatAvatar avatar = new WeChatAvatar();
        java.lang.reflect.Field lookup = WeChatAvatar.class.getDeclaredField("lookup");
        lookup.setAccessible(true);
        lookup.set(avatar, RecordingAvatar.class.getMethod("a", String.class));
        RecordingAvatar.requested = null;
        avatar.load("synthetic-room@chatroom");
        assertEquals("synthetic-room@chatroom", RecordingAvatar.requested);
        RecordingAvatar.requested = null;
        avatar.load("synthetic-service@unknown");
        assertNull(RecordingAvatar.requested);
    }
    public static class Avatar { public static Object a(String key) { return null; } }
    public static class Instance { public Object a(String key) { return null; } }
    public static class WrongResult { public static String a(String key) { return null; } }
    public static class WrongArgument { public static Object a(Object key) { return null; } }

    @Test public void onlyVerifiedVersionPairsEnableLookup() {
        assertTrue(WeChatAvatar.supported("8.0.79", 3182));
        assertTrue(WeChatAvatar.supported("8.0.79", 3183));
        assertFalse(WeChatAvatar.supported("8.0.79", 3200));
        assertFalse(WeChatAvatar.supported("8.0.80", 3183));
        assertFalse(WeChatAvatar.supported(null, 3182));
    }

    @Test public void exactStaticSignatureRequired() throws Exception {
        assertEquals(Avatar.class, WeChatAvatar.resolve(Avatar.class, Object.class).getDeclaringClass());
        for (Class<?> invalid : new Class<?>[]{Instance.class, WrongResult.class, WrongArgument.class}) {
            try {
                WeChatAvatar.resolve(invalid, Object.class);
                fail("Accepted invalid avatar lookup");
            } catch (NoSuchMethodException expected) { }
        }
    }

    public static class FlakyAvatar {
        static int calls;
        static Bitmap next;
        public static Bitmap a(String key) {
            if (++calls == 1) throw new IllegalStateException("transient storage error");
            return next;
        }
    }

    public static class ContractBrokenAvatar {
        private static Bitmap hidden(String key) { return null; }
        public static Bitmap wrongArg(Integer key) { return null; }
    }

    @Test public void transientInvocationFailureKeepsLookupEnabled() throws Exception {
        WeChatAvatar avatar = new WeChatAvatar();
        setLookup(avatar, FlakyAvatar.class.getMethod("a", String.class));
        FlakyAvatar.calls = 0;
        Bitmap source = Bitmap.createBitmap(4, 4, Bitmap.Config.ARGB_8888);
        FlakyAvatar.next = source;
        try {
            assertNull(avatar.load("synthetic-user"));
            assertTrue("Transient InvocationTargetException must not disable lookup", avatar.available());
            Bitmap loaded = avatar.load("synthetic-user");
            assertNotNull(loaded);
            assertNotSame(source, loaded);
            loaded.recycle();
            assertTrue(avatar.available());
        } finally {
            source.recycle();
        }
    }

    @Test public void contractBreakingReflectionFailuresDisableLookup() throws Exception {
        WeChatAvatar illegalAccess = new WeChatAvatar();
        Method hidden = ContractBrokenAvatar.class.getDeclaredMethod("hidden", String.class);
        setLookup(illegalAccess, hidden);
        assertNull(illegalAccess.load("synthetic-user"));
        assertFalse("IllegalAccessException must permanently disable lookup", illegalAccess.available());

        WeChatAvatar illegalArg = new WeChatAvatar();
        setLookup(illegalArg, ContractBrokenAvatar.class.getMethod("wrongArg", Integer.class));
        assertNull(illegalArg.load("synthetic-user"));
        assertFalse("IllegalArgumentException must permanently disable lookup", illegalArg.available());
    }

    private static void setLookup(WeChatAvatar avatar, Method method) throws Exception {
        Field lookup = WeChatAvatar.class.getDeclaredField("lookup");
        lookup.setAccessible(true);
        lookup.set(avatar, method);
    }

    // --- Deferred avatar loading tests (migrated from DeferredAvatarTest) ---

    @Test public void coldAvatarRefreshesWithoutASecondMessage() {
        ArrayDeque<Runnable> pending = new ArrayDeque<>();
        List<String> rendered = new ArrayList<>();
        AtomicInteger reads = new AtomicInteger();
        Bitmap icon = Bitmap.createBitmap(4, 4, Bitmap.Config.ARGB_8888);
        WeChatAvatar.startDeferred((task, delay) -> pending.add(task), () -> "target",
                target -> reads.incrementAndGet() < 3 ? null : icon,
                (target, bitmap) -> rendered.add(target + ":" + (bitmap == icon)));
        assertEquals(0, reads.get()); // Never block the original notification post.
        while (!pending.isEmpty()) pending.remove().run();
        assertEquals(3, reads.get());
        assertEquals(Collections.singletonList("target:true"), rendered);
        icon.recycle();
    }

    @Test public void removedOrReplacedNotificationStopsLoading() {
        ArrayDeque<Runnable> pending = new ArrayDeque<>();
        List<Bitmap> rendered = new ArrayList<>();
        AtomicBoolean active = new AtomicBoolean(true);
        AtomicInteger reads = new AtomicInteger();
        WeChatAvatar.startDeferred((task, delay) -> pending.add(task), () -> active.get() ? "target" : null,
                target -> { reads.incrementAndGet(); return null; },
                (target, bitmap) -> rendered.add(bitmap));
        pending.remove().run();
        active.set(false);
        while (!pending.isEmpty()) pending.remove().run();
        assertEquals(1, reads.get());
        assertTrue(rendered.isEmpty());
    }

    @Test public void removalDuringLoadingDoesNotResurrectNotificationAndRecyclesBitmap() {
        ArrayDeque<Runnable> pending = new ArrayDeque<>();
        List<Bitmap> rendered = new ArrayList<>();
        AtomicBoolean active = new AtomicBoolean(true);
        Bitmap icon = Bitmap.createBitmap(4, 4, Bitmap.Config.ARGB_8888);
        WeChatAvatar.startDeferred((task, delay) -> pending.add(task), () -> active.get() ? "target" : null,
                target -> { active.set(false); return icon; },
                (target, bitmap) -> rendered.add(bitmap));
        while (!pending.isEmpty()) pending.remove().run();
        assertTrue(rendered.isEmpty());
        assertTrue(icon.isRecycled());
    }

    @Test public void missingAvatarHasAFiniteRetryBudget() {
        ArrayDeque<Runnable> pending = new ArrayDeque<>();
        List<Bitmap> rendered = new ArrayList<>();
        AtomicInteger reads = new AtomicInteger();
        WeChatAvatar.startDeferred((task, delay) -> pending.add(task), () -> "target",
                target -> { reads.incrementAndGet(); return null; },
                (target, bitmap) -> rendered.add(bitmap));
        while (!pending.isEmpty()) pending.remove().run();
        assertEquals(6, reads.get());
        assertTrue(rendered.isEmpty());
    }

    @Test public void contactsRetryIndependentlyAndSupportAsyncLoader() {
        ArrayDeque<Runnable> pending = new ArrayDeque<>();
        ArrayDeque<Runnable> bg = new ArrayDeque<>();
        List<String> rendered = new ArrayList<>();
        AtomicInteger a = new AtomicInteger(), b = new AtomicInteger();
        Bitmap iconA = Bitmap.createBitmap(4, 4, Bitmap.Config.ARGB_8888);
        Bitmap iconB = Bitmap.createBitmap(4, 4, Bitmap.Config.ARGB_8888);
        WeChatAvatar.startDeferred((task, delay) -> pending.add(task), bg::add, () -> "A",
                target -> a.incrementAndGet() < 2 ? null : iconA,
                (target, bitmap) -> rendered.add(target));
        WeChatAvatar.startDeferred((task, delay) -> pending.add(task), bg::add, () -> "B",
                target -> b.incrementAndGet() < 3 ? null : iconB,
                (target, bitmap) -> rendered.add(target));
        while (!pending.isEmpty() || !bg.isEmpty()) {
            while (!pending.isEmpty()) pending.remove().run();
            while (!bg.isEmpty()) bg.remove().run();
        }
        assertEquals(Arrays.asList("A", "B"), rendered);
        iconA.recycle();
        iconB.recycle();
    }

    // --- InitialAvatarGate tests (migrated from InitialAvatarGateTest) ---

    private static final class GateHarness {
        long now;
        final TreeMap<Long, List<Runnable>> tasks = new TreeMap<>();
        final List<String> posted = new ArrayList<>();
        final WeChatAvatar.InitialGate<String, String, String> gate = new WeChatAvatar.InitialGate<>(
                () -> now, (task, delay) -> tasks.computeIfAbsent(now + delay, ignored -> new ArrayList<>()).add(task));

        void advance(long time) {
            while (!tasks.isEmpty() && tasks.firstKey() <= time) {
                now = tasks.firstKey();
                for (Runnable task : tasks.pollFirstEntry().getValue()) task.run();
            }
            now = time;
        }

        boolean offer(String key, String text, Supplier<String> avatar) {
            return gate.offer(key, text, () -> true, avatar, (n, a) -> posted.add(n + ":" + a));
        }
    }

    @Test public void readyAvatarPostsWithoutWaiting() {
        GateHarness h = new GateHarness();
        assertTrue(h.offer("a", "first", () -> "icon"));
        h.advance(0);
        assertEquals(Collections.singletonList("first:icon"), h.posted);
    }

    @Test public void coldAvatarArrivesBeforeDeadline() {
        GateHarness h = new GateHarness();
        h.offer("a", "first", () -> h.now >= 150 ? "icon" : null);
        h.advance(149); assertTrue(h.posted.isEmpty());
        h.advance(150); assertEquals(Collections.singletonList("first:icon"), h.posted);
        h.advance(1000); assertEquals(1, h.posted.size());
    }

    @Test public void timeoutPostsExactlyOnceAt500ms() {
        GateHarness h = new GateHarness();
        h.offer("a", "first", () -> null);
        h.advance(499); assertTrue(h.posted.isEmpty());
        h.advance(500); assertEquals(Collections.singletonList("first:null"), h.posted);
        h.advance(5000); assertEquals(1, h.posted.size());
    }

    @Test public void newerMessageReplacesOldWithoutExtendingDeadline() {
        GateHarness h = new GateHarness();
        h.offer("a", "old", () -> null); h.advance(450);
        h.offer("a", "new", () -> null); h.advance(500);
        assertEquals(Collections.singletonList("new:null"), h.posted);
    }

    @Test public void cancelAndCancelAllDoNotResurrect() {
        GateHarness h = new GateHarness();
        h.offer("a", "a", () -> null); h.offer("b", "b", () -> null);
        h.gate.cancel("a"); h.advance(500);
        assertEquals(Collections.singletonList("b:null"), h.posted);
        h.offer("c", "c", () -> null); h.gate.clear(); h.advance(1000);
        assertEquals(1, h.posted.size());
    }

    @Test public void invalidReadOrReplacedConversationNeverPosts() {
        GateHarness h = new GateHarness();
        AtomicBoolean valid = new AtomicBoolean(true);
        h.gate.offer("a", "first", valid::get, () -> null, (n, a) -> h.posted.add(n));
        h.advance(100); valid.set(false); h.advance(1000);
        assertTrue(h.posted.isEmpty());
    }

    @Test public void cancellationDuringLoadCannotPost() {
        GateHarness h = new GateHarness();
        h.offer("a", "first", () -> { h.gate.cancel("a"); return "icon"; });
        h.advance(1000); assertTrue(h.posted.isEmpty());
    }

    @Test public void contactsHaveIndependentDeadlines() {
        GateHarness h = new GateHarness();
        h.offer("a", "a", () -> null); h.advance(200);
        h.offer("b", "b", () -> null); h.advance(500);
        assertEquals(Collections.singletonList("a:null"), h.posted);
        h.advance(700); assertEquals(Arrays.asList("a:null", "b:null"), h.posted);
    }

    @Test public void publishingCanReenterWithoutDroppingNewRequest() {
        GateHarness h = new GateHarness();
        h.gate.offer("a", "first", () -> true, () -> "icon", (n, a) -> {
            h.posted.add(n); h.offer("a", "next", () -> null);
        });
        h.advance(500); assertEquals(Arrays.asList("first", "next:null"), h.posted);
    }
}
