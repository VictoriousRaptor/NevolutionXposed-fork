package com.oasisfeng.nevo.decorators.wechat;

import androidx.annotation.Nullable;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.BufferUnderflowException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.CharsetDecoder;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.HashMap;
import java.util.regex.Pattern;
import java.util.zip.CRC32;

/** NXQR v1 static embeddings and intent prototypes. */
final class QuickReplySemanticModel {
    static final float DEFAULT_MARGIN_THRESHOLD = 0.06f;
    private static final int HEADER_SIZE = 32;
    private static final int MAX_TOKEN_CHARS = 4;
    private static final int FLAG_IS_SINK = 1;
    private static final int FLAG_REQUIRES_QUESTION = 2;
    private static final int FLAG_REQUIRES_TOPIC_OPENER = 4;
    private static final int INTENT_ID_COUNT = 256;
    // Python's regex \s also includes the four information separator controls.
    static final String PYTHON_WHITESPACE = "\\x09-\\x0d\\x1c-\\x20\\x85\\xa0\\u1680\\u2000-\\u200a"
            + "\\u2028\\u2029\\u202f\\u205f\\u3000";
    private static final Pattern QUESTION_MARKER = Pattern.compile(
            "[?？]|哪|几|多少|多久|多远|怎么|怎样|如何|什么|啥|能否|是否|有没有|能不能|可不可|方便不|妥不妥|行不行|成不成|"
                    + "(?:吗|么|嘛|没|不|呢|吧)[呀啊呢啦哈哇哦噢~～。！!" + PYTHON_WHITESPACE + "]*\\z");
    // Mirrors TOPIC_OPENER_TAIL in tools/build_quick_reply_semantic.py.
    private static final String TOPIC_NOUN = "一?[个件桩](?:事情|事儿?)";
    private static final String TOPIC_LISTENER = "(?:你们?|大家)";
    private static final Pattern TOPIC_OPENER_TAIL = Pattern.compile(
            "(?:(?:^|[，,：:][" + PYTHON_WHITESPACE + "]*)"
                    + "(?:(?:对[了啦]|[哦啊]对|另外|顺便)[" + PYTHON_WHITESPACE + "]*)?"
                    + "(?:我(?:们)?|咱们)?(?:还|另)?有" + TOPIC_NOUN
                    + "|(?:说|讲|提)" + TOPIC_NOUN
                    + "|(?:想|要|(?:跟|和|对)" + TOPIC_LISTENER + ")(?:说|讲|聊|提)(?:一下)?"
                    + "|(?:告诉|问)" + TOPIC_LISTENER + ")"
                    + "[呀啊啦哈哦噢~～…，,：:" + PYTHON_WHITESPACE + "]*\\z");

    record Evaluation(@Nullable CharSequence[] choices, boolean hit, boolean sink, int intentId,
                      float bestScore, float margin, long latencyUs) {}

    record Ranking(int bestIntentId, double bestScore, int secondIntentId, double secondScore) {}

    private record Intent(int flags, float thresholdPrivate, float thresholdGroup, CharSequence[] replies) {}

    static final class FormatException extends IOException {
        FormatException(String reason) { super(reason); }
    }

    private final int dim;
    private final int intentCount;
    private final HashMap<String, Integer> vocabIndex;
    private final byte[] firstCharMaxLen = new byte[Character.MAX_VALUE + 1];
    private final float[] tokenScales;
    private final byte[] tokenVectors;
    private final Intent[] intents = new Intent[INTENT_ID_COUNT];
    private final int[] anchorIntentIds;
    private final float[] anchorScales;
    private final byte[] anchorVectors;

    static QuickReplySemanticModel load(InputStream stream) throws IOException {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        byte[] chunk = new byte[16 * 1024];
        for (int size; (size = stream.read(chunk)) != -1; ) bytes.write(chunk, 0, size);
        return load(bytes.toByteArray());
    }

    static QuickReplySemanticModel load(byte[] bytes) throws FormatException {
        if (bytes.length < HEADER_SIZE) throw new FormatException("truncated header");
        ByteBuffer input = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN);
        int magic = input.getInt();
        int version = input.getShort();
        int dim = input.getShort();
        int vocabCount = input.getInt();
        int maxTokenChars = input.getInt();
        int intentCount = input.getInt();
        int anchorCount = input.getInt();
        int flags = input.getInt();
        int expectedCrc = input.getInt();
        if (magic != 0x5251584e || version != 1 || (dim != 96 && dim != 128)
                || maxTokenChars != MAX_TOKEN_CHARS || flags != 0)
            throw new FormatException("unsupported header");
        long minimumSize = (long) vocabCount * (3 + Float.BYTES + dim)
                + (long) intentCount * 11 + (long) anchorCount * (1 + Float.BYTES + dim);
        if (vocabCount <= 0 || intentCount <= 0 || intentCount > INTENT_ID_COUNT
                || anchorCount <= 0 || minimumSize > input.remaining())
            throw new FormatException("invalid section counts");

        CRC32 crc = new CRC32();
        crc.update(bytes, HEADER_SIZE, bytes.length - HEADER_SIZE);
        if ((int) crc.getValue() != expectedCrc) throw new FormatException("payload CRC32 mismatch");
        try {
            QuickReplySemanticModel model = new QuickReplySemanticModel(input, dim, vocabCount, intentCount, anchorCount);
            if (input.hasRemaining()) throw new FormatException("trailing payload");
            return model;
        } catch (BufferUnderflowException failure) {
            throw new FormatException("truncated payload");
        }
    }

    private QuickReplySemanticModel(ByteBuffer input, int dim, int vocabCount, int intentCount, int anchorCount)
            throws FormatException {
        this.dim = dim;
        this.intentCount = intentCount;
        CharsetDecoder utf8 = StandardCharsets.UTF_8.newDecoder()
                .onMalformedInput(CodingErrorAction.REPORT).onUnmappableCharacter(CodingErrorAction.REPORT);
        vocabIndex = new HashMap<>((int) (vocabCount / 0.75) + 1);
        for (int index = 0; index < vocabCount; index++) {
            String token = readString(input, utf8);
            if (token.isEmpty() || token.codePointCount(0, token.length()) > MAX_TOKEN_CHARS
                    || vocabIndex.putIfAbsent(token, index) != null)
                throw new FormatException("invalid vocabulary token");
            char first = token.charAt(0);
            firstCharMaxLen[first] = (byte) Math.max(firstCharMaxLen[first], token.length());
        }
        tokenScales = new float[vocabCount];
        tokenVectors = new byte[vocabCount * dim];
        for (int index = 0; index < vocabCount; index++) {
            tokenScales[index] = readScale(input);
            input.get(tokenVectors, index * dim, dim);
        }
        for (int index = 0; index < intentCount; index++) {
            int id = Byte.toUnsignedInt(input.get());
            int flags = Byte.toUnsignedInt(input.get());
            float thresholdPrivate = input.getFloat();
            float thresholdGroup = input.getFloat();
            if (intents[id] != null
                    || (flags & ~(FLAG_IS_SINK | FLAG_REQUIRES_QUESTION | FLAG_REQUIRES_TOPIC_OPENER)) != 0
                    || !Float.isFinite(thresholdPrivate) || !Float.isFinite(thresholdGroup))
                throw new FormatException("invalid intent definition");
            CharSequence[] replies = new CharSequence[Byte.toUnsignedInt(input.get())];
            for (int reply = 0; reply < replies.length; reply++) replies[reply] = readString(input, utf8);
            intents[id] = new Intent(flags, thresholdPrivate, thresholdGroup, replies);
        }
        anchorIntentIds = new int[anchorCount];
        anchorScales = new float[anchorCount];
        anchorVectors = new byte[anchorCount * dim];
        for (int index = 0; index < anchorCount; index++) {
            int id = Byte.toUnsignedInt(input.get());
            if (intents[id] == null) throw new FormatException("undefined anchor intent");
            anchorIntentIds[index] = id;
            anchorScales[index] = readScale(input);
            input.get(anchorVectors, index * dim, dim);
        }
    }

    private static String readString(ByteBuffer input, CharsetDecoder utf8) throws FormatException {
        int length = Short.toUnsignedInt(input.getShort());
        if (length > input.remaining()) throw new FormatException("truncated string");
        ByteBuffer bytes = input.slice();
        bytes.limit(length);
        input.position(input.position() + length);
        try {
            return utf8.decode(bytes).toString();
        } catch (CharacterCodingException failure) {
            throw new FormatException("invalid UTF-8");
        }
    }

    private static float readScale(ByteBuffer input) throws FormatException {
        float scale = input.getFloat();
        if (!Float.isFinite(scale) || scale < 0 || scale > Float.MAX_VALUE / 128)
            throw new FormatException("invalid row scale");
        return scale;
    }

    int vocabCount() { return tokenScales.length; }
    int dim() { return dim; }
    int intentCount() { return intentCount; }
    int anchorCount() { return anchorIntentIds.length; }

    static boolean hasQuestionSignal(String text) {
        return QUESTION_MARKER.matcher(text).find();
    }

    @Nullable float[] encode(String text) {
        char[] folded = text.toCharArray();
        for (int i = 0; i < folded.length; i++) {
            if (folded[i] >= 'A' && folded[i] <= 'Z') folded[i] += 'a' - 'A';
        }
        float[] sum = new float[dim];
        int hitTokens = 0;
        int coveredChars = 0;
        for (int start = 0; start < folded.length; ) {
            int size = Math.min(firstCharMaxLen[folded[start]], folded.length - start);
            Integer id = null;
            for (; size > 0; size--) {
                id = vocabIndex.get(new String(folded, start, size));
                if (id != null) break;
            }
            if (id == null) {
                start++;
                continue;
            }
            int offset = id * dim;
            float scale = tokenScales[id];
            for (int j = 0; j < dim; j++) sum[j] += scale * tokenVectors[offset + j];
            hitTokens++;
            coveredChars += size;
            start += size;
        }
        if (hitTokens < 2 && coveredChars * 2L < text.length()) return null;
        double squaredNorm = 0;
        for (double value : sum) squaredNorm += value * value;
        double norm = Math.sqrt(squaredNorm);
        if (norm <= 1e-12) return null;
        for (int j = 0; j < dim; j++) sum[j] = (float) (sum[j] / norm);
        return sum;
    }

    Ranking scoreIntents(float[] unitVector) {
        return scoreIntents(unitVector, 0);
    }

    private Ranking scoreIntents(float[] unitVector, int excludedFlags) {
        double[] scores = new double[INTENT_ID_COUNT];
        Arrays.fill(scores, Double.NEGATIVE_INFINITY);
        for (int index = 0; index < anchorIntentIds.length; index++) {
            int id = anchorIntentIds[index];
            if ((intents[id].flags() & excludedFlags) != 0) continue;
            float scale = anchorScales[index];
            int offset = index * dim;
            double score = 0;
            for (int j = 0; j < dim; j++) {
                float value = scale * anchorVectors[offset + j];
                score += (double) unitVector[j] * value;
            }
            scores[id] = Math.max(scores[id], score);
        }
        int bestId = -1;
        int secondId = -1;
        double best = Double.NEGATIVE_INFINITY;
        double second = Double.NEGATIVE_INFINITY;
        // Ascending IDs and strict comparisons keep the lower ID on a tie.
        for (int id = 0; id < scores.length; id++) {
            double score = scores[id];
            if (score > best) {
                secondId = bestId;
                second = best;
                bestId = id;
                best = score;
            } else if (score > second) {
                secondId = id;
                second = score;
            }
        }
        return new Ranking(bestId, best, secondId, second);
    }

    Evaluation evaluate(String text, boolean groupChat) {
        long started = System.nanoTime();
        float[] vector = encode(text);
        if (vector == null) return new Evaluation(null, false, false, -1, 0, 0, elapsedUs(started));
        boolean question = hasQuestionSignal(text);
        int excludedFlags = !question && TOPIC_OPENER_TAIL.matcher(text).find() ? 0 : FLAG_REQUIRES_TOPIC_OPENER;
        Ranking ranking = scoreIntents(vector, excludedFlags);
        if (ranking.bestIntentId() < 0) return new Evaluation(null, false, false, -1, 0, 0, elapsedUs(started));
        Intent intent = intents[ranking.bestIntentId()];
        double margin = ranking.bestScore() - ranking.secondScore();
        boolean sink = (intent.flags() & FLAG_IS_SINK) != 0;
        float threshold = groupChat ? intent.thresholdGroup() : intent.thresholdPrivate();
        boolean hit = !sink && ranking.bestScore() >= threshold && margin >= DEFAULT_MARGIN_THRESHOLD
                && ((intent.flags() & FLAG_REQUIRES_QUESTION) == 0 || question);
        return new Evaluation(hit ? intent.replies().clone() : null, hit, sink, ranking.bestIntentId(),
                (float) ranking.bestScore(), (float) margin, elapsedUs(started));
    }

    private static long elapsedUs(long started) {
        return (System.nanoTime() - started) / 1_000;
    }
}
