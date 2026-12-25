package com.oasisfeng.nevo.decorators.wechat;

import android.text.SpannableString;
import android.text.Spanned;
import android.text.style.StyleSpan;
import android.graphics.Typeface;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 33, manifest = Config.NONE)
public class EmojiTranslatorTest {
	@Test public void translatesAfterStrayClosingBrackets() {
		assertEquals("hi] 😃", EmojiTranslator.translate("hi] [微笑]").toString());
		assertEquals("1] 😁", EmojiTranslator.translate("1] [呲牙]").toString());
		assertEquals("]]]😃]]", EmojiTranslator.translate("]]][微笑]]]").toString());
		assertEquals("😃] 😁", EmojiTranslator.translate("[微笑]] [呲牙]").toString());
	}

	@Test public void resetsStartOnNestedOpeningBrackets() {
		assertEquals("[😃", EmojiTranslator.translate("[[微笑]").toString());
		assertEquals("[outer 😃]", EmojiTranslator.translate("[outer [微笑]]").toString());
		assertEquals("[a[b😃c]", EmojiTranslator.translate("[a[b[微笑]c]").toString());
		assertEquals("[] 😃", EmojiTranslator.translate("[] [微笑]").toString());
	}

	@Test public void leavesUnknownBracketedTextIntact() {
		String unknown = "[unknown]";
		assertSame(unknown, EmojiTranslator.translate(unknown));
		assertEquals("[unknown] 😃 [nope]", EmojiTranslator.translate("[unknown] [微笑] [nope]").toString());
		assertEquals("[unclosed", EmojiTranslator.translate("[unclosed").toString());
		assertSame("[unclosed", EmojiTranslator.translate("[unclosed"));
	}

	@Test public void translatesMultipleChineseEnglishAndShortEmojis() {
		assertEquals("😃😁", EmojiTranslator.translate("[微笑][呲牙]").toString());
		assertEquals("🌺❌👌", EmojiTranslator.translate("[花][X][OK]").toString());
		assertEquals("😃 👍 ✌", EmojiTranslator.translate("[Smile] [Thumbs Up] [Yeah!]").toString());
		assertEquals("prefix 😃 middle 😁 suffix", EmojiTranslator.translate("prefix [微笑] middle [呲牙] suffix").toString());
	}

	@Test public void handlesNullEmptyAndPlainTextWithoutAllocating() {
		assertNull(EmojiTranslator.translate(null));
		assertSame("", EmojiTranslator.translate(""));
		assertSame("a", EmojiTranslator.translate("a"));
		assertSame("[]", EmojiTranslator.translate("[]"));
		String plain = "plain text without markers";
		assertSame(plain, EmojiTranslator.translate(plain));
	}

	@Test public void preservesMediaMarkersInMessageTextOnly() {
		assertEquals("[图片] 😃 [表情] [链接] [语音]",
				EmojiTranslator.translateMessageText("[图片] [微笑] [表情] [链接] [语音]").toString());
		assertEquals("㊙️ 🔗 😃", EmojiTranslator.translate("[表情] [链接] [微笑]").toString());
		String mediaOnly = "[表情]";
		assertSame(mediaOnly, EmojiTranslator.translateMessageText(mediaOnly));
	}

	@Test public void preservesExistingSpansWhenTranslating() {
		SpannableString input = new SpannableString("hi] [微笑] end");
		StyleSpan bold = new StyleSpan(Typeface.BOLD);
		input.setSpan(bold, 0, 2, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);

		CharSequence result = EmojiTranslator.translate(input);
		assertEquals("hi] 😃 end", result.toString());
		Spanned spanned = (Spanned) result;
		assertEquals(0, spanned.getSpanStart(bold));
		assertEquals(2, spanned.getSpanEnd(bold));
	}
}
