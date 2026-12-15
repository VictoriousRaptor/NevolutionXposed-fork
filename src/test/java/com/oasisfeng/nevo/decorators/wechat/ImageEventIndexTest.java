package com.oasisfeng.nevo.decorators.wechat;

import org.junit.Test;
import java.util.Arrays;
import java.util.Collections;
import static org.junit.Assert.*;

public class ImageEventIndexTest {
	@Test public void retainsMessageForMidImageOnlyAcrossMatchingEvents() {
		ImageEventIndex index = new ImageEventIndex();
		Object message = new Object();
		index.putIdentity("chat", 1, 42, 100, 10, message);
		index.put("chat", 1, 0, 100, Collections.singletonList("/thumb"), 11);
		assertSame(message, index.get("chat:1", 12).message.get());
		index.put("chat", 1, 43, 100, Collections.singletonList("/thumb"), 13);
		assertNull(index.get("chat:1", 14).message);
	}

	@Test public void verifiedMessageSurvivesRereadOldIdentities() {
		ImageEventIndex index = new ImageEventIndex();
		index.put("a", 10, 9010, 20000, Arrays.asList("/same-image"), 300);
		for (int i = 1; i <= 4; i++) index.putIdentity("a", i, 9000 + i, 10000 + i, 301 + i, null);
		assertNull(index.select("a", 0, 20000, 305, 306));
		assertEquals("a:10", index.select("a", 9010, 20000, 305, 306).key);
	}
	@Test public void identicalImagePathsStillBelongToSeparateMessages() {
		ImageEventIndex index = new ImageEventIndex();
		index.put("a", 1, 9001, 20000, Arrays.asList("/same-image"), 300);
		index.put("a", 2, 9002, 20000, Arrays.asList("/same-image"), 301);
		assertEquals("a:1", index.select("a", 9001, 20000, 302, 303).key);
		assertEquals("a:2", index.select("a", 9002, 20000, 302, 303).key);
		assertNull(index.select("a", 0, 20000, 302, 303));
	}
	@Test public void verifiedMessageWaitsForItsOwnPaths() {
		ImageEventIndex index = new ImageEventIndex();
		index.put("a", 1, 9001, 20000, Arrays.asList("/same-image"), 300);
		index.putIdentity("a", 2, 9002, 20001, 301, null);
		ImageEventIndex.Entry waiting = index.select("a", 9002, 20000, 302, 303);
		assertEquals("a:2", waiting.key);
		assertTrue(waiting.paths.isEmpty());
		index.put("a", 2, 0, 20001, Arrays.asList("/same-image"), 304);
		ImageEventIndex.Entry ready = index.select("a", 9002, 20000, 302, 305);
		assertEquals("a:2", ready.key);
		assertEquals(9002, ready.msgSvrId);
		assertEquals("/same-image", ready.paths.get(0).value);
	}
	@Test public void verifiedMessageNeverFallsBackToAnotherImage() {
		ImageEventIndex index = new ImageEventIndex();
		index.put("a", 1, 9001, 20000, Arrays.asList("/other-image"), 300);
		assertNull(index.select("a", 9002, 20000, 302, 303));
		assertNull(index.select("b", 9001, 20000, 302, 303));
	}
	@Test public void duplicateServerIdentityStillFailsClosed() {
		ImageEventIndex index = new ImageEventIndex();
		index.put("a", 1, 9001, 20000, Arrays.asList("/first"), 300);
		index.put("a", 2, 9001, 20000, Arrays.asList("/second"), 301);
		assertNull(index.select("a", 9001, 20000, 302, 303));
	}
	@Test public void verifiedSelectionIgnoresNotificationClockButHonorsTtl() {
		ImageEventIndex index = new ImageEventIndex();
		index.put("a", 1, 9001, 20000, Arrays.asList("/image"), 300);
		index.putIdentity("b", 2, 9001, 20000, 301, null);
		assertEquals("a:1", index.select("a", 9001, 10000, 10000, 302).key);
		assertNull(index.select("a", 9001, 20000, 302, 30300));
	}
	@Test public void keepsOlderHdWhenNewPathsFillCapacity() {
		ImageEventIndex index = new ImageEventIndex();
		index.putRanked("a", 1, 0, 10000, Arrays.asList(new ImageEventIndex.Path("/hd", 2)), 1);
		index.put("a", 1, 0, 10000, Arrays.asList("/a", "/b", "/c", "/d"), 2);
		ImageEventIndex.Entry entry = index.get("a:1", 3);
		assertEquals(4, entry.paths.size());
		assertEquals("/hd", entry.paths.get(0).value);
		assertNull(index.get("a:1", 30002));
	}
	@Test public void neverMatchesAnotherConversation() {
		ImageEventIndex index = new ImageEventIndex();
		index.put("a", 1, 0, 10000, Arrays.asList("/thumb"), 1);
		assertNull(index.select("b", 0, 10000, 1, 2));
		assertNotNull(index.select("a", 0, 10000, 1, 2));
		assertNull(index.select(null, 0, 10000, 1, 2));
	}
	@Test public void refusesTwoMessagesInOneWindow() {
		ImageEventIndex index = new ImageEventIndex();
		index.put("a", 1, 0, 10000, Arrays.asList("/first"), 1);
		index.put("a", 2, 0, 10001, Arrays.asList("/second"), 2);
		assertNull(index.select("a", 0, 10000, 2, 3));
	}
	@Test public void rereadOfOldImageIdentityKeepsSelectionAmbiguous() {
		ImageEventIndex index = new ImageEventIndex();
		index.putRanked("a", 2, 0, 20000, Arrays.asList(new ImageEventIndex.Path("/current", 1)), 300);
		// WeChat can reread older image records while posting the current notification.
		index.putIdentity("a", 1, 9001, 10000, 301, null);
		assertNull(index.select("a", 0, 20000, 302, 303));
	}
	@Test public void anotherCurrentImageIdentityStillBlocksAmbiguousPathEvent() {
		ImageEventIndex index = new ImageEventIndex();
		index.putRanked("a", 2, 0, 20000, Arrays.asList(new ImageEventIndex.Path("/current", 1)), 300);
		index.putIdentity("a", 3, 9003, 20001, 301, null);
		assertNull(index.select("a", 0, 20000, 302, 303));
	}
	@Test public void laggedCurrentIdentityNeverSelectsOldPath() {
		ImageEventIndex index = new ImageEventIndex();
		index.putRanked("a", 1, 0, 20000, Arrays.asList(new ImageEventIndex.Path("/old", 1)), 300);
		index.putIdentity("a", 2, 9002, 30000, 301, null);
		// The notification timestamp may lag the current message, so it cannot resolve this ambiguity.
		assertNull(index.select("a", 0, 20000, 302, 303));
	}
	@Test public void repeatedEventMergesPathsWithoutDuplicatingMessage() {
		ImageEventIndex index = new ImageEventIndex();
		index.put("a", 1, 0, 10000, Arrays.asList("/thumb"), 1);
		index.put("a", 1, 0, 10000, Arrays.asList("/thumb", "/hd"), 2);
		assertEquals(1, index.size(3));
		assertEquals(2, index.select("a", 0, 10000, 2, 3).paths.size());
	}
	@Test public void repeatedEventUpgradesCandidateQuality() {
		ImageEventIndex index = new ImageEventIndex();
		index.put("a", 1, 0, 10000, Arrays.asList("/same"), 1);
		index.putRanked("a", 1, 0, 10000, Arrays.asList(
				new ImageEventIndex.Path("/same", ImagePreviewPolicy.QUALITY_HD)), 2);
		ImageEventIndex.Entry entry = index.select("a", 0, 10000, 2, 3);
		assertNotNull(entry);
		assertEquals(1, entry.paths.size());
		assertEquals(ImagePreviewPolicy.QUALITY_HD, entry.paths.get(0).quality);
	}
	@Test public void keepsVerifiedServerMessageIdAcrossRepeatedEvents() {
		ImageEventIndex index = new ImageEventIndex();
		index.putRanked("a", 1, 9001, 10000, Arrays.asList(
				new ImageEventIndex.Path("/thumb", ImagePreviewPolicy.QUALITY_THUMBNAIL)), 1);
		index.putRanked("a", 1, 0, 10000, Arrays.asList(
				new ImageEventIndex.Path("/hd", ImagePreviewPolicy.QUALITY_HD)), 2);
		assertEquals(9001, index.get("a:1", 3).msgSvrId);
	}
	@Test public void identityArrivingBeforePathsIsMerged() {
		ImageEventIndex index = new ImageEventIndex();
		index.putIdentity("a", 1, 9001, 10, 1, null);
		index.putRanked("a", 1, 0, 10000, Arrays.asList(
				new ImageEventIndex.Path("/thumb", ImagePreviewPolicy.QUALITY_THUMBNAIL)), 2);
		ImageEventIndex.Entry entry = index.get("a:1", 3);
		assertEquals(9001, entry.msgSvrId);
		assertEquals(10000, entry.created);
		assertEquals("/thumb", entry.paths.get(0).value);
	}
	@Test public void evictsOldAndExpiredEvents() {
		ImageEventIndex index = new ImageEventIndex();
		for (int i = 1; i <= 100; i++) index.put("a", i, 0, i * 10000L, Arrays.asList("/" + i), 1);
		assertEquals(64, index.size(2));
		assertNull(index.select("a", 0, 10000, 1, 2));
		assertEquals(0, index.size(30001));
	}
	@Test public void rejectsStaleMessageAndInvalidIdentity() {
		ImageEventIndex index = new ImageEventIndex();
		index.put("a", 0, 0, 10000, Arrays.asList("/a"), 1);
		assertEquals(0, index.size(2));
		index.put("a", 1, 0, 10000, Arrays.asList("/a"), 1);
		assertNull(index.select("a", 0, 14000, 60000, 2));
	}
	/** WeChat's own notification timestamp lagged the message by 10s in practice; observation time is the anchor. */
	@Test public void matchesByObservationWhenNotificationTimestampLags() {
		ImageEventIndex index = new ImageEventIndex();
		index.put("a", 7, 0, 1789189363000L, Arrays.asList("/image2/96/8a/th_968a"), 45096);
		assertNotNull(index.select("a", 0, 1789189352397L, 45327, 46000));
		assertNull(index.select("a", 0, 1789189352397L, 60000, 51000));
		assertNull(index.select("b", 0, 1789189352397L, 45327, 46000));
	}

	// --- Migrated from ImageCandidateSelectorTest ---

	@Test public void restrictsFileTimeToNotificationWindow() {
		assertTrue(ImageEventIndex.isRecent(9945, 10000));
		assertFalse(ImageEventIndex.isRecent(7999, 10000));
		assertFalse(ImageEventIndex.isRecent(12001, 10000));
		assertFalse(ImageEventIndex.isRecent(0, 1000));
	}

	@Test public void rejectsReplacedOrMissingNotificationToken() {
		assertTrue(ImagePreviewLoader.matchesRequest(12, 12));
		assertFalse(ImagePreviewLoader.matchesRequest(12, 13));
		assertFalse(ImagePreviewLoader.matchesRequest(12, 0));
		assertFalse(ImagePreviewLoader.matchesRequest(0, 0));
	}

	// --- Migrated from ImageNotificationIdentityTest ---

	@Test public void verifiedIdentityRequiresBothProvenanceAndMessageKey() {
		assertNull(ImagePreviewLoader.Identity.verified(false, "a", 9001));
		assertNull(ImagePreviewLoader.Identity.verified(true, null, 9001));
		assertNull(ImagePreviewLoader.Identity.verified(true, "", 9001));
		assertNull(ImagePreviewLoader.Identity.verified(true, "  ", 9001));
		assertNull(ImagePreviewLoader.Identity.verified(true, "a", 0));
		assertNull(ImagePreviewLoader.Identity.verified(true, "a", -1));
		assertNotNull(ImagePreviewLoader.Identity.verified(true, "a", 9001));
	}

	@Test public void repeatedImageNeedsANewRequestWhenVerifiedMessageChanges() {
		ImagePreviewLoader.Identity first = ImagePreviewLoader.Identity.verified(true, "a", 9001);
		assertEquals(first, ImagePreviewLoader.Identity.verified(true, "a", 9001));
		assertNotEquals(first, ImagePreviewLoader.Identity.verified(true, "a", 9002));
		assertNotEquals(first, ImagePreviewLoader.Identity.verified(true, "b", 9001));
		assertNotEquals(first, null);
	}

	@Test public void unverifiedIdentityCannotResolveAmbiguousImages() {
		ImageEventIndex index = new ImageEventIndex();
		index.put("a", 1, 9001, 20000, Arrays.asList("/first"), 300);
		index.put("a", 2, 9002, 20000, Arrays.asList("/second"), 301);
		assertNull(index.select("a", ImagePreviewLoader.Identity.verified(false, "a", 9002), 20000, 302, 303));
		assertEquals("a:2", index.select("a", ImagePreviewLoader.Identity.verified(true, "a", 9002), 20000, 302, 303).key);
	}

	@Test public void verifiedIdentityCannotCrossConversationEvenWhenServerIdMatches() {
		ImageEventIndex index = new ImageEventIndex();
		index.put("b", 1, 9001, 20000, Arrays.asList("/other-chat"), 300);
		assertNull(index.select("b", ImagePreviewLoader.Identity.verified(true, "a", 9001), 20000, 302, 303));
	}

	@Test public void appendedTextAndDuplicateRetainLiveLineage() {
		assertTrue(ImagePreviewLoader.Identity.continues(7, 7, "a", "a", "a:1", "a:1",
				Arrays.asList("image"), Arrays.asList("image", "text"), 1));
		assertTrue(ImagePreviewLoader.Identity.continues(7, 7, "a", "a", "a:1", "a:1",
				Arrays.asList("image"), Arrays.asList("image"), 1));
	}

	@Test public void removedOrReplacedNotificationCannotResume() {
		for (long active : new long[] {0, 8}) assertFalse(ImagePreviewLoader.Identity.continues(7, active,
				"a", "a", "a:1", "a:1", Arrays.asList("image"), Arrays.asList("image"), 1));
	}

	@Test public void differentConversationOrEventFailsClosed() {
		assertFalse(ImagePreviewLoader.Identity.continues(7, 7, "a", "b", "a:1", "a:1",
				Arrays.asList("image"), Arrays.asList("image"), 1));
		for (String event : new String[] {null, "a:2"}) assertFalse(ImagePreviewLoader.Identity.continues(7, 7,
				"a", "a", "a:1", event, Arrays.asList("image"), Arrays.asList("image"), 1));
	}

	@Test public void multipleImagesOrMissingHistoryAreAmbiguous() {
		assertFalse(ImagePreviewLoader.Identity.continues(7, 7, "a", "a", "a:1", "a:1",
				Arrays.asList("image"), Arrays.asList("image", "image"), 2));
		assertFalse(ImagePreviewLoader.Identity.continues(7, 7, "a", "a", "a:1", "a:1",
				Arrays.asList("old", "image"), Arrays.asList("image"), 1));
		assertFalse(ImagePreviewLoader.Identity.continues(7, 7, "a", "a", "a:1", "a:1",
				Collections.emptyList(), Arrays.asList("image"), 1));
	}

	@Test public void zeroTimestampNeedsBothEventAndLiveToken() {
		assertTrue(ImagePreviewLoader.Identity.continues(7, 7, "a", "a", "a:1", "a:1",
				Arrays.asList("0:sender:图片"), Arrays.asList("0:sender:图片", "0:sender:text"), 1));
		assertFalse(ImagePreviewLoader.Identity.continues(7, 0, "a", "a", "a:1", "a:1",
				Arrays.asList("0:sender:图片"), Arrays.asList("0:sender:图片", "0:sender:text"), 1));
	}
}
