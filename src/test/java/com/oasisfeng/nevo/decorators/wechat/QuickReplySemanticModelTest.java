package com.oasisfeng.nevo.decorators.wechat;

import androidx.core.app.NotificationCompat.MessagingStyle.Message;
import androidx.core.app.Person;

import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

import java.io.IOException;
import java.io.InputStream;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.List;
import java.util.zip.CRC32;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 33, manifest = Config.NONE)
public class QuickReplySemanticModelTest {
    private static final int HEADER_SIZE = 32;
    private static final int DIM = 96;
    private static final int INTENTS_OFFSET = HEADER_SIZE + 13 + 4 * (Float.BYTES + DIM);
    private static final String REPLY = "测试回复";
    private static final int SECOND_INTENT_OFFSET = INTENTS_OFFSET + 11 + 2
            + REPLY.getBytes(StandardCharsets.UTF_8).length;
    private static final int ANCHORS_OFFSET = SECOND_INTENT_OFFSET + 11;

    @Test public void refusesCorruptHeadersAndPayloads() {
        byte[] valid = fixture(0, 50);
        byte[] badCrc = valid.clone();
        badCrc[badCrc.length - 1] ^= 1;
        for (byte[] bytes : List.of(
                changedByte(valid, 0, 'Z'), changedByte(valid, 4, 2), badCrc,
                Arrays.copyOf(valid, 31), withCrc(Arrays.copyOf(valid, valid.length - 1)),
                withCrc(Arrays.copyOf(valid, valid.length + 1)),
                withCrc(changedByte(valid, INTENTS_OFFSET + 1, 8)),
                withCrc(changedByte(valid, SECOND_INTENT_OFFSET, 2)),
                withCrc(changedByte(valid, ANCHORS_OFFSET, 255)),
                withCrc(changedByte(valid, HEADER_SIZE + 2, 0xff)),
                withCrc(changedByte(valid, INTENTS_OFFSET + 10, 255)),
                withCrc(changedFloat(valid, INTENTS_OFFSET + 2, Float.NaN)),
                withCrc(changedFloat(valid, ANCHORS_OFFSET + 1, Float.POSITIVE_INFINITY)))) {
            assertThrows(QuickReplySemanticModel.FormatException.class, () -> QuickReplySemanticModel.load(bytes));
        }
    }

    @Test public void fmmUsesLongestTokenAndAsciiCaseFolding() throws IOException {
        QuickReplySemanticModel model = QuickReplySemanticModel.load(fixture(0, 50));
        float[] longest = model.encode("AB");
        assertNotNull(longest);
        assertEquals(1, longest[0], 0);
        assertEquals(0, longest[1], 0);
        assertArrayEquals(longest, model.encode("ab"), 0);
        assertEquals(1, model.encode("a b")[1], 0);
        assertNull(model.encode("ＡＢ"));
    }

    @Test public void oovGuardRequiresTwoHitsOrHalfCoverageAndRejectsZeroVectors() throws IOException {
        QuickReplySemanticModel model = QuickReplySemanticModel.load(fixture(0, 50));
        assertNull(model.encode("ab???"));
        assertNotNull(model.encode("ab??"));
        assertNotNull(model.encode("ab?????a"));
        assertNull(model.encode("????"));
        assertNull(model.encode("zz"));
    }

    @Test public void thresholdsMarginSinksAndQuestionFlagsControlAcceptance() throws IOException {
        QuickReplySemanticModel model = QuickReplySemanticModel.load(fixture(0, 50));
        QuickReplySemanticModel.Evaluation accepted = model.evaluate("ab", false);
        assertTrue(accepted.hit());
        assertArrayEquals(new CharSequence[]{REPLY}, accepted.choices());
        assertTrue(accepted.latencyUs() >= 0 && accepted.latencyUs() < 5_000_000);
        assertNull(model.evaluate("ab", true).choices());

        QuickReplySemanticModel.Evaluation sink = model.evaluate("a b", false);
        assertTrue(sink.sink());
        assertFalse(sink.hit());
        assertEquals(9, sink.intentId());

        QuickReplySemanticModel tied = QuickReplySemanticModel.load(fixture(0, 70));
        QuickReplySemanticModel.Evaluation lowMargin = tied.evaluate("ab", false);
        assertEquals(2, lowMargin.intentId());
        assertEquals(9, tied.scoreIntents(tied.encode("ab")).secondIntentId());
        assertEquals(0, lowMargin.margin(), 0);
        assertNull(lowMargin.choices());

        QuickReplySemanticModel requiresQuestion = QuickReplySemanticModel.load(fixture(2, 50));
        assertNull(requiresQuestion.evaluate("ab", false).choices());
        for (String question : List.of("ab？", "ab?", "ab吗", "ab呢～", "ab哪")) {
            assertTrue(question, requiresQuestion.evaluate(question, false).hit());
        }
    }

    @Test public void bundledModelMatchesPythonFloatVectorsAndRankings() throws Exception {
        QuickReplySemanticModel model = bundledModel();
        assertEquals(18_000, model.vocabCount());
        assertEquals(128, model.dim());
        assertEquals(18, model.intentCount());
        assertEquals(187, model.anchorCount());
        JSONObject fixture;
        try (InputStream stream = getClass().getResourceAsStream("quick_reply_semantic_parity.json")) {
            assertNotNull(stream);
            fixture = new JSONObject(new String(stream.readAllBytes(), StandardCharsets.UTF_8));
        }
        assertEquals(model.dim(), fixture.getInt("dim"));
        JSONArray samples = fixture.getJSONArray("samples");
        assertEquals(20, samples.length());
        for (int i = 0; i < samples.length(); i++) {
            JSONObject sample = samples.getJSONObject(i);
            String text = sample.getString("text");
            float[] actual = model.encode(text);
            assertNotNull(text, actual);
            JSONArray reference = sample.getJSONArray("floatVector");
            assertEquals(model.dim(), reference.length());
            double dot = 0;
            double actualNorm = 0;
            double referenceNorm = 0;
            for (int j = 0; j < actual.length; j++) {
                double expected = reference.getDouble(j);
                dot += actual[j] * expected;
                actualNorm += (double) actual[j] * actual[j];
                referenceNorm += expected * expected;
            }
            assertEquals(text, 1, dot / Math.sqrt(actualNorm * referenceNorm), 1e-2);
            QuickReplySemanticModel.Ranking scores = model.scoreIntents(actual);
            assertEquals(text, sample.getInt("topIntentId"), scores.bestIntentId());
            assertEquals(text, sample.getInt("secondIntentId"), scores.secondIntentId());
            assertEquals(text, sample.getDouble("topScore"), scores.bestScore(), 1e-2);
            assertEquals(text, sample.getDouble("secondScore"), scores.secondScore(), 1e-2);
        }
    }

    @Test public void topicOpenersInviteTheSenderToContinueInPrivateAndGroupChats() throws IOException {
        QuickReplySemanticModel model = bundledModel();
        for (String text : List.of("还有一件事", "还有个事", "对了，还有一件事", "还有一个事", "还有件事",
                "还有件事想跟你说", "还有一件事。", "另外有件事想跟你说")) {
            Message message = new Message(text, 1, (Person) null);
            for (boolean groupChat : List.of(false, true)) {
                QuickReply.Result result = QuickReply.evaluate(List.of(message), groupChat,
                        (candidate, group) -> model.evaluate(candidate, group).choices());
                assertEquals(text, QuickReply.Source.SEMANTIC, result.source());
                assertArrayEquals(text, new CharSequence[]{"你说", "什么事？"}, result.choices());
            }
        }
    }

    @Test public void topicOpenersDoNotReplaceRepliesToStatedContent() throws IOException {
        QuickReplySemanticModel model = bundledModel();
        QuickReply.SemanticMatcher matcher = (text, group) -> model.evaluate(text, group).choices();
        for (boolean groupChat : List.of(false, true)) {
            for (String text : List.of("还有一件事没做完", "对了，还有一件事要处理", "还有一件事：18:30", "还有一件事？")) {
                Message message = new Message(text, 1, (Person) null);
                QuickReply.Result result = QuickReply.evaluate(List.of(message), groupChat, matcher);
                assertEquals(text, QuickReply.Source.ORDINARY, result.source());
            }

            Message question = new Message("还有一件事吗？", 1, (Person) null);
            QuickReply.Result questionResult = QuickReply.evaluate(List.of(question), groupChat, matcher);
            assertEquals(QuickReply.Source.RULE, questionResult.source());

            Message reminder = new Message("还有一件事，明天记得带钥匙", 1, (Person) null);
            QuickReply.Result reminderResult = QuickReply.evaluate(List.of(reminder), groupChat, matcher);
            assertEquals(QuickReply.Source.SEMANTIC, reminderResult.source());
            assertArrayEquals(new CharSequence[]{"好的，记住了", "收到，谢谢提醒"}, reminderResult.choices());
        }
    }

    @Test public void fullBenchmarkMeetsStageZeroGateThroughQuickReply() throws Exception {
        QuickReplySemanticModel model = bundledModel();
        JSONArray intents = new JSONObject(Files.readString(Path.of("tools/quick-reply-intents.json"))).getJSONArray("intents");
        JSONObject benchmark = new JSONObject(Files.readString(Path.of("tools/quick-reply-benchmark.json")));
        JSONArray positives = benchmark.getJSONArray("positives");
        JSONArray negatives = benchmark.getJSONArray("negatives");
        assertEquals(100, positives.length());
        assertEquals(100, negatives.length());

        int[] matchedIntentId = {-1};
        QuickReply.SemanticMatcher matcher = (text, group) -> {
            QuickReplySemanticModel.Evaluation result = model.evaluate(text, group);
            matchedIntentId[0] = result.intentId();
            return result.choices();
        };
        int correct = 0;
        int accepted = 0;
        for (int i = 0; i < positives.length(); i++) {
            JSONObject sample = positives.getJSONObject(i);
            if (evaluate(sample, matcher).source() == QuickReply.Source.SEMANTIC) {
                accepted++;
                String actual = intents.getJSONObject(matchedIntentId[0]).getString("id");
                if (actual.equals(sample.getString("expectedIntent"))) correct++;
            }
        }
        int falsePositives = 0;
        for (int i = 0; i < negatives.length(); i++) {
            if (evaluate(negatives.getJSONObject(i), matcher).source() == QuickReply.Source.SEMANTIC) falsePositives++;
        }
        System.out.println("Semantic benchmark: " + correct + " exact positives, " + accepted
                + " accepted positives, " + falsePositives + " false positives");
        assertTrue("exact positives: " + correct + "/" + positives.length() + " (accepted " + accepted + ")",
                correct / (double) positives.length() >= 0.55);
        assertTrue("semantic false positives: " + falsePositives + "/" + negatives.length(),
                falsePositives / (double) negatives.length() <= 0.02);
    }

    @Test public void benchmarkPositivesRemainOutsideTierOneRules() throws Exception {
        JSONObject benchmark = new JSONObject(Files.readString(Path.of("tools/quick-reply-benchmark.json")));
        JSONArray positives = benchmark.getJSONArray("positives");
        for (int i = 0; i < positives.length(); i++) {
            assertEquals("positive sample " + i, QuickReply.Source.ORDINARY,
                    evaluate(positives.getJSONObject(i), null).source());
        }
    }

    private static QuickReply.Result evaluate(JSONObject sample, QuickReply.SemanticMatcher matcher) throws Exception {
        Message message = new Message(sample.getString("text"), 1, (Person) null);
        return QuickReply.evaluate(List.of(message), sample.getBoolean("groupChat"), matcher);
    }

    static QuickReplySemanticModel bundledModel() throws IOException {
        try (InputStream stream = QuickReplySemanticModel.class.getClassLoader()
                .getResourceAsStream(QuickReplyModelStore.CLASSPATH_RESOURCE)) {
            assertNotNull(stream);
            return QuickReplySemanticModel.load(stream);
        }
    }

    static byte[] fixture(int firstFlags, int runnerUpScore) {
        ByteBuffer buffer = ByteBuffer.allocate(1024).order(ByteOrder.LITTLE_ENDIAN);
        buffer.putInt(0x5251584e).putShort((short) 1).putShort((short) DIM);
        buffer.putInt(4).putInt(4).putInt(2).putInt(3).putInt(0).putInt(0);
        for (String token : List.of("ab", "a", "b", "z")) putString(buffer, token);
        putRow(buffer, 100, 0);
        putRow(buffer, 0, 100);
        putRow(buffer, 0, 100);
        putRow(buffer, 0, 0);
        buffer.put((byte) 2).put((byte) firstFlags).putFloat(0.65f).putFloat(0.75f).put((byte) 1);
        putString(buffer, REPLY);
        buffer.put((byte) 9).put((byte) 1).putFloat(0.38f).putFloat(0.43f).put((byte) 0);
        buffer.put((byte) 9);
        putRow(buffer, runnerUpScore, 100);
        buffer.put((byte) 2);
        putRow(buffer, 70, 0);
        buffer.put((byte) 2);
        putRow(buffer, 40, 0);
        return withCrc(Arrays.copyOf(buffer.array(), buffer.position()));
    }

    private static void putRow(ByteBuffer buffer, int x, int y) {
        buffer.putFloat(0.01f).put((byte) x).put((byte) y).put(new byte[DIM - 2]);
    }

    private static void putString(ByteBuffer buffer, String text) {
        byte[] bytes = text.getBytes(StandardCharsets.UTF_8);
        buffer.putShort((short) bytes.length).put(bytes);
    }

    private static byte[] withCrc(byte[] bytes) {
        CRC32 crc = new CRC32();
        crc.update(bytes, HEADER_SIZE, bytes.length - HEADER_SIZE);
        ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN).putInt(28, (int) crc.getValue());
        return bytes;
    }

    private static byte[] changedByte(byte[] original, int offset, int value) {
        byte[] bytes = original.clone();
        bytes[offset] = (byte) value;
        return bytes;
    }

    private static byte[] changedFloat(byte[] original, int offset, float value) {
        byte[] bytes = original.clone();
        ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN).putFloat(offset, value);
        return bytes;
    }
}
