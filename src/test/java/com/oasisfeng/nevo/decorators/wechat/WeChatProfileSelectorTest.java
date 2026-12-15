package com.oasisfeng.nevo.decorators.wechat;

import android.content.SharedPreferences;
import org.junit.Test;
import java.lang.reflect.Proxy;
import java.util.*;
import static org.junit.Assert.*;
import static com.oasisfeng.nevo.decorators.wechat.WeChatProfileSelector.*;

public class WeChatProfileSelectorTest {
    private final MemoryCache cache = new MemoryCache();
    private final List<Candidate<String>> candidates = Arrays.asList(
            new Candidate<>("79", "8.0.79", 3182, "79"),
            new Candidate<>("77a", "8.0.77", 3141, "77a"),
            new Candidate<>("77b", "8.0.77", 3160, "77b"));
    private BuildId build(String name, long code) { return new BuildId(name, code, 100); }
    private WeChatProfileSelector selector() { return new WeChatProfileSelector(1); }
    @Test public void exactWinsDespiteOtherValidProfiles() {
        Selection<String> result = selector().select("reply", build("8.0.77", 3141), candidates, p -> true, cache);
        assertEquals(MatchKind.EXACT, result.kind); assertEquals("77a", result.profile);
        assertTrue(cache.ids.isEmpty());
    }
    @Test public void exactStillRequiresProbeAndDoesNotChooseOtherProfile() {
        assertEquals(MatchKind.NO_MATCH, selector().select("reply", build("8.0.77", 3141), candidates,
                p -> p.equals("77b"), cache).kind);
    }
    @Test public void unknown3183UsesUniqueSameNameProfile() {
        Selection<String> result = selector().select("reply", build("8.0.79", 3183), candidates, p -> true, cache);
        assertEquals(MatchKind.EXPERIMENTAL, result.kind); assertEquals("79", result.id);
    }
    @Test public void identicalVerifiedLayoutsAreProbedOnceForUnknownBuild() {
        List<Candidate<String>> profiles = Arrays.asList(
                new Candidate<>("3182", "8.0.79", 3182, "old", "old-layout"),
                new Candidate<>("3183", "8.0.79", 3183, "same", "old-layout"),
                new Candidate<>("3200", "8.0.79", 3200, "new"));
        List<String> probed = new ArrayList<>();
        Selection<String> selection = selector().select("image", build("8.0.79", 3201), profiles,
                profile -> { probed.add(profile); return profile.equals("old") || profile.equals("same"); }, cache);
        assertEquals(MatchKind.EXPERIMENTAL, selection.kind);
        assertEquals(Arrays.asList("old", "new"), probed);
        assertEquals(MatchKind.EXACT, selector().select("image", build("8.0.79", 3183), profiles,
                profile -> true, cache).kind);
    }
    @Test public void unknown77RequiresUniqueCompleteMatch() {
        assertEquals("77b", selector().select("reply", build("8.0.77", 9999), candidates,
                p -> p.equals("77b"), cache).profile);
    }
    @Test public void zeroAndAmbiguous77DoNotPersist() {
        assertEquals(MatchKind.NO_MATCH, selector().select("reply", build("8.0.77", 9999), candidates, p -> false, cache).kind);
        assertEquals(MatchKind.AMBIGUOUS, selector().select("reply", build("8.0.77", 9999), candidates, p -> true, cache).kind);
        assertTrue(cache.ids.isEmpty());
    }
    @Test public void crossedNameAndExceptionFailClosed() {
        int[] crossedProbes = {0};
        assertEquals(MatchKind.NO_MATCH, selector().select("reply", build("8.0.80", 3182), candidates,
                p -> { crossedProbes[0]++; return true; }, cache).kind);
        assertEquals(0, crossedProbes[0]);
        assertEquals(MatchKind.NO_MATCH, selector().select("reply", build("8.0.79", 3183), candidates,
                p -> { throw new LinkageError(); }, cache).kind);
    }
    @Test public void newSelectorRevalidatesPositiveCacheWithoutEnumeration() {
        BuildId b = build("8.0.77", 9999);
        selector().select("reply", b, candidates, p -> p.equals("77b"), cache);
        List<String> probed = new ArrayList<>();
        assertEquals("77b", selector().select("reply", b, candidates, p -> { probed.add(p); return true; }, cache).id);
        assertEquals(Collections.singletonList("77b"), probed);
    }
    @Test public void staleCacheReprobesAndReplaces() {
        BuildId b = build("8.0.77", 9999);
        selector().select("reply", b, candidates, p -> p.equals("77a"), cache);
        assertEquals("77b", selector().select("reply", b, candidates, p -> p.equals("77b"), cache).id);
        assertEquals("77b", cache.read("reply", b, 1));
    }
    @Test public void negativesMemoizedOnlyForCurrentProcess() {
        BuildId b = build("8.0.79", 3183); WeChatProfileSelector s = selector();
        s.select("reply", b, candidates, p -> false, cache);
        int[] repeatedProbes = {0};
        assertEquals(MatchKind.NO_MATCH, s.select("reply", b, candidates, p -> { repeatedProbes[0]++; return true; }, cache).kind);
        assertEquals(0, repeatedProbes[0]);
        assertEquals(MatchKind.EXPERIMENTAL, selector().select("reply", b, candidates, p -> true, cache).kind);
    }
    @Test public void identityIncludesFeatureLongCodeUpdateAndRevision() {
        BuildId b = build("8.0.79", 3183);
        selector().select("reply", b, candidates, p -> true, cache);
        for (BuildId changed : Arrays.asList(build("8.0.79", 3183L + (1L << 32)), new BuildId("8.0.79", 3183, 101)))
            assertEquals(MatchKind.NO_MATCH, selector().select("reply", changed, candidates, p -> false, cache).kind);
        assertEquals(MatchKind.NO_MATCH, new WeChatProfileSelector(2).select("reply", b, candidates, p -> false, cache).kind);
        assertEquals(MatchKind.NO_MATCH, selector().select("image", b, candidates, p -> false, cache).kind);
        assertEquals("79", cache.read("reply", b, 1));
    }
    @Test public void newProcessSelectionRevalidatesStoredCandidateAndSeparatesBuilds() {
        FakePreferences store = new FakePreferences();
        BuildId build = new BuildId("8.0.79", 3183, 100);
        Candidate<String> candidate = new Candidate<>("wechat-8.0.79/3182", "8.0.79", 3182, "profile");
        Candidate<String> other = new Candidate<>("wechat-8.0.79/other", "8.0.79", 3180, "other");
        Cache first = WeChatProfileSelector.sharedPreferencesCache(store.preferences());
        assertEquals(MatchKind.EXPERIMENTAL, new WeChatProfileSelector(1).select(
                "reply", build, Arrays.asList(candidate, other), p -> p.equals("profile"), first).kind);
        assertEquals(candidate.id, first.read("reply", build, 1));

        int[] probes = { 0 };
        Cache next = WeChatProfileSelector.sharedPreferencesCache(store.preferences());
        assertEquals(candidate.id, new WeChatProfileSelector(1).select("reply", build,
                Arrays.asList(candidate, other), p -> { probes[0]++; return true; }, next).id);
        assertEquals(1, probes[0]);
        assertEquals(MatchKind.AMBIGUOUS, new WeChatProfileSelector(1).select(
                "reply", new BuildId("8.0.79", 3183, 101),
                Arrays.asList(candidate, other), p -> true, next).kind);
        assertNull(next.read("reply", build, 2));
    }
    @Test public void failedApplyDoesNotBlockSelection() {
        FakePreferences store = new FakePreferences();
        store.failApply = true;
        Cache prefCache = WeChatProfileSelector.sharedPreferencesCache(store.preferences());
        BuildId build = new BuildId("8.0.79", 3183, 100);
        assertThrows(IllegalStateException.class, () -> prefCache.write("reply", build, 1, "wechat-8.0.79/3182"));
        assertEquals(MatchKind.EXPERIMENTAL, new WeChatProfileSelector(1).select(
                "reply", build, Arrays.asList(new Candidate<>(
                        "wechat-8.0.79/3182", "8.0.79", 3182, "profile")), p -> true, prefCache).kind);
        store.failApply = false;
        prefCache.write("reply", build, 1, "wechat-8.0.79/3182");
        assertEquals("wechat-8.0.79/3182", prefCache.read("reply", build, 1));
        prefCache.remove("reply", build, 1);
        assertNull(prefCache.read("reply", build, 1));
    }
    private static class MemoryCache implements Cache {
        final Map<String, String> ids = new HashMap<>();
        private String key(String f, BuildId b, int r) { return WeChatProfileSelector.cacheKey(f, b, r); }
        public String read(String f, BuildId b, int r) { return ids.get(key(f,b,r)); }
        public void write(String f, BuildId b, int r, String id) { ids.put(key(f,b,r), id); }
        public void remove(String f, BuildId b, int r) { ids.remove(key(f,b,r)); }
    }
    private static final class FakePreferences {
        final Map<String, String> values = new HashMap<>();
        boolean failApply = false;

        SharedPreferences preferences() {
            return (SharedPreferences) Proxy.newProxyInstance(getClass().getClassLoader(),
                    new Class<?>[] { SharedPreferences.class }, (proxy, method, args) -> {
                        if (method.getName().equals("getString")) return values.getOrDefault(args[0], (String) args[1]);
                        if (method.getName().equals("edit")) return editor();
                        throw new UnsupportedOperationException(method.getName());
                    });
        }

        SharedPreferences.Editor editor() {
            Map<String, String> changes = new HashMap<>();
            return (SharedPreferences.Editor) Proxy.newProxyInstance(getClass().getClassLoader(),
                    new Class<?>[] { SharedPreferences.Editor.class }, (proxy, method, args) -> {
                        switch (method.getName()) {
                            case "putString": changes.put((String) args[0], (String) args[1]); return proxy;
                            case "remove": changes.put((String) args[0], null); return proxy;
                            case "apply":
                                if (failApply) throw new IllegalStateException("Synthetic apply failure");
                                for (Map.Entry<String, String> entry : changes.entrySet()) {
                                    if (entry.getValue() == null) values.remove(entry.getKey());
                                    else values.put(entry.getKey(), entry.getValue());
                                }
                                return null;
                            default: throw new UnsupportedOperationException(method.getName());
                        }
                    });
        }
    }
}
