package com.oasisfeng.nevo.decorators.wechat;

import org.junit.Test;

import java.lang.reflect.InvocationTargetException;
import java.util.Arrays;

import static org.junit.Assert.*;

/** Exercises placeholder targeting and module RemoteViews constructor resolution without an Android runtime. */
public class ImagePreviewPresentationTest {
    // --- Migrated from ImagePlaceholderPolicyTest ---

    @Test public void onlyTheDisplayedImageLosesItsPlaceholder() {
        assertEquals(2, ImagePreviewPresentation.targetPlaceholder(Arrays.asList(
                row("[图片]", 9001, true), row("Synthetic text", 9002, true),
                row("[图片]", 9003, true)), 9003));
    }

    @Test public void appendingTextDoesNotMoveTheImageTarget() {
        assertEquals(0, ImagePreviewPresentation.targetPlaceholder(Arrays.asList(
                row("[图片]", 9001, true), row("Synthetic later text", 9002, true)), 9001));
    }

    @Test public void unknownIdentityRequiresOneIncomingPlaceholder() {
        assertEquals(1, ImagePreviewPresentation.targetPlaceholder(Arrays.asList(
                row("[图片]", 0, false), row("图片", 0, true)), 0));
        assertEquals(-1, ImagePreviewPresentation.targetPlaceholder(Arrays.asList(
                row("[图片]", 0, true), row("[图片]", 0, true)), 0));
    }

    @Test public void missingOrConflictingExactIdentityDoesNotHideAnotherMessage() {
        assertEquals(-1, ImagePreviewPresentation.targetPlaceholder(Arrays.asList(row("[图片]", 9001, true)), 9002));
        assertEquals(-1, ImagePreviewPresentation.targetPlaceholder(Arrays.asList(
                row("[图片]", 9001, true), row("[图片]", 9001, true)), 9001));
    }

    @Test public void ordinaryTextAndSelfMessagesRemainText() {
        assertEquals(-1, ImagePreviewPresentation.targetPlaceholder(Arrays.asList(row("Synthetic [图片] text", 9001, true)), 9001));
        assertEquals(-1, ImagePreviewPresentation.targetPlaceholder(Arrays.asList(row("[图片]", 9001, false)), 9001));
        assertEquals(-1, ImagePreviewPresentation.targetPlaceholder(Arrays.asList(row(null, 9001, true)), 9001));
        assertTrue(ImagePreviewPresentation.isPlaceholder("[图片]"));
        assertTrue(ImagePreviewPresentation.isPlaceholder("图片"));
        assertFalse(ImagePreviewPresentation.isPlaceholder("Synthetic [图片]"));
        assertFalse(ImagePreviewPresentation.isPlaceholder(null));
    }

    private static ImagePreviewPresentation.Message row(String text, long serverId, boolean incoming) {
        return new ImagePreviewPresentation.Message(text, serverId, incoming);
    }

    // --- Migrated from ImagePreviewRemoteViewsTest ---

    @Test public void createsLayoutWhenHostCannotQueryModulePackage() throws Throwable {
        ModuleInfo info = new ModuleInfo();
        LegacyViews views = create(LegacyViews.class, info, 123);
        assertSame(info, views.info);
        assertEquals(123, views.layout);
    }

    @Test public void acceptsPublicApplicationInfoConstructor() throws Throwable {
        ModuleInfo info = new ModuleInfo();
        PublicViews views = create(PublicViews.class, info, 456);
        assertSame(info, views.info);
        assertEquals(456, views.layout);
    }

    @Test public void missingExactSignatureDoesNotFallBackToPackageLookup() {
        assertThrows(NoSuchMethodException.class, () -> create(PackageOnlyViews.class, new ModuleInfo(), 123));
        assertThrows(NoSuchMethodException.class, () -> create(WrongInfoViews.class, new ModuleInfo(), 123));
    }

    @Test public void constructorFailureDoesNotFallBackToPackageLookup() {
        InvocationTargetException failure = assertThrows(InvocationTargetException.class,
                () -> create(BrokenViews.class, new ModuleInfo(), 123));
        assertTrue(failure.getCause() instanceof UnsupportedOperationException);
        assertEquals("synthetic constructor failure", failure.getCause().getMessage());
    }

    @Test public void missingModuleInfoFailsBeforeConstruction() {
        assertThrows(NullPointerException.class, () -> create(LegacyViews.class, null, 123));
    }

    private static <T> T create(Class<T> type, ModuleInfo info, int layout) throws Throwable {
        return ImagePreviewPresentation.createModuleViews(type, ModuleInfo.class, info, layout);
    }

    static final class ModuleInfo {}

    static class LegacyViews {
        final ModuleInfo info;
        final int layout;
        protected LegacyViews(ModuleInfo info, int layout) { this.info = info; this.layout = layout; }
        public LegacyViews(String hiddenPackage, int layout) {
            throw new IllegalArgumentException("No such package synthetic.hidden.module");
        }
    }

    static final class PublicViews extends LegacyViews {
        public PublicViews(ModuleInfo info, int layout) { super(info, layout); }
    }

    static final class PackageOnlyViews {
        public PackageOnlyViews(String hiddenPackage, int layout) {
            throw new AssertionError("Package lookup must not be retried");
        }
    }

    static final class WrongInfoViews {
        public WrongInfoViews(Object info, int layout) {}
    }

    static final class BrokenViews {
        protected BrokenViews(ModuleInfo info, int layout) {
            throw new UnsupportedOperationException("synthetic constructor failure");
        }
        public BrokenViews(String hiddenPackage, int layout) {
            throw new AssertionError("Package lookup must not be retried");
        }
    }
}
