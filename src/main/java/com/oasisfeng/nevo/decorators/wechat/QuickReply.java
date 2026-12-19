package com.oasisfeng.nevo.decorators.wechat;

import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.regex.Pattern;

import androidx.annotation.Nullable;
import androidx.core.app.NotificationCompat.MessagingStyle.Message;
import androidx.core.app.Person;

/** Context-aware fixed phrases and dynamic slot extraction for incoming conversation messages. */
final class QuickReply {
    private static final CharSequence[] ORDINARY = {"好的", "收到"};
    private static final CharSequence[] CONFIRMATION = {"是的", "不是", "好的", "收到"};
    private static final CharSequence[] CAPABILITY = {"可以", "不行", "稍等", "好的"};
    private static final CharSequence[] PRESENCE = {"在的", "稍等一下", "现在不太方便"};
    private static final CharSequence[] AVAILABILITY = {"有的", "没有", "我查一下"};
    private static final CharSequence[] PREFERENCE = {"要的", "不用了", "都可以"};
    private static final CharSequence[] COME_INTENT = {"来", "不来"};
    private static final CharSequence[] GO_INTENT = {"去", "不去"};
    private static final CharSequence[] WANT_INTENT = {"想", "不想"};
    private static final CharSequence[] TRAVEL_PROGRESS = {"马上到", "在路上了", "刚出发", "稍等一下"};
    private static final CharSequence[] TASK_PROGRESS = {"好了", "快好了", "马上发", "稍等一下"};
    private static final CharSequence[] MEAL_CHECK = {"吃了", "还没吃", "正准备吃"};
    private static final CharSequence[] THANKS_REPLY = {"不客气", "应该的", "好的"};
    private static final CharSequence[] APOLOGY_REPLY = {"没事", "没关系", "好的"};
    private static final CharSequence[] MORNING_GREETING = {"早安", "早上好"};
    private static final CharSequence[] NIGHT_GREETING = {"晚安", "好梦"};
    private static final CharSequence[] WAIT_ACK = {"好的，不急", "好的", "没事你先忙"};

    private static final long CONTEXT_MERGE_WINDOW_MS = 120_000L;
    private static final int MAX_PREV_TEXT_LENGTH = 40;
    private static final int MAX_OPTION_LENGTH = 8;

    private static final String SENTENCE_BREAKS = "。！？.!?\r\n";
    private static final String CLAUSE_SEPS = "，,、：:";
    private static final String TRAILING_PUNCT_SET = "？?！!。.,，、";
    private static final String QUESTION_TRAILING_PARTICLES = "呀啊呢啦哈哇哦噢~～";
    private static final String OPTION_INVALID_SET = "。！？.!?,，、：:;；\"'“”‘’()（）[]{}";
    private static final String SHARED_VERB_CHARS = "喝吃去买发用选改约开坐看点";

    private static final String[] OPEN_MARKERS = {
            "谁", "什么", "啥", "哪", "几", "多少", "怎么", "怎样", "如何", "为什么", "为啥", "还是"
    };
    private static final String[] INDIRECT_MARKERS = {"不知道", "不清楚", "不确定", "忘了", "猜不到"};

    private static final String[] HAISHI_ADVERB_PREFIXES = {
            "算了", "算啦", "别", "不用", "不要", "比较", "更", "最", "太", "挺", "蛮", "真",
            "一样", "原来", "以前", "照旧", "老样子", "得", "有点", "有些", "不错", "合适",
            "可以吧", "不太", "不行吧"
    };
    private static final String[] HAISHI_SUBJECT_TAILS = {
            "我", "你", "他", "她", "它", "我们", "咱们", "大家", "这里",
            "其实", "感觉", "觉得", "看来", "不管怎样", "怎么说", "总之", "但是", "不过", "可是"
    };
    private static final String[] HAISHI_SIGNAL_SUFFIXES = {
            "比较好", "好不好", "方便吗", "合适吗", "可以吗", "好呢", "好呀", "好啊",
            "方便", "合适", "好", "呢", "呀", "啊", "嘛", "吧", "吗"
    };
    private static final String[] LEFT_LEAD_PREFIXES = {
            "请问", "那", "所以", "到底", "究竟", "咱们", "我们",
            "你", "打算", "准备", "觉得", "喜欢", "是", "想", "要", "看", "选"
    };
    private static final String[] TIME_LEAD_PREFIXES = {
            "今天", "明天", "后天", "今晚", "明晚", "中午", "晚上", "下午", "早上", "上午", "周末", "周六", "周日"
    };
    private static final String[] OPTION_BLACKLIST = {
            "我", "你", "他", "她", "它", "这", "那", "都", "就", "也", "还", "很", "太", "真", "挺", "不", "没"
    };
    private static final String[] DIRECT_QUESTION_LEAD_PREFIXES = {
            "请问", "那", "所以", "到底", "究竟",
            "你们", "咱们", "我们", "大家", "你",
            "今天", "明天", "后天", "今晚", "明晚", "今早", "明早",
            "早上", "上午", "中午", "下午", "晚上", "晚点", "早点",
            "周末", "周六", "周日", "周一", "周二", "周三", "周四", "周五",
            "这周", "下周", "待会儿", "待会", "一会儿", "一会", "等会儿", "等会", "现在", "回头",
            "一起", "一块", "一块儿", "顺路", "顺便", "还", "也", "都", "真的", "真"
    };
    private static final String[] MODAL_LEAD_PREFIXES = {
            "打算", "准备", "确定", "确认", "会", "要", "能", "想"
    };
    private static final String[] MOTION_PLAN_LEAD_PREFIXES = {"打算", "准备", "会"};
    private static final String[] INDIRECT_CONTEXT_MARKERS = {
            "问", "不管", "无论", "他说", "她说", "听说", "知道"
    };
    private static final String[] NON_QUESTION_SUFFIX_MARKERS = {
            "都行", "都可以", "无所谓", "再说", "再定", "随你", "看情况", "告诉我", "说一声", "通知我", "跟我说", "发我"
    };
    private static final int MAX_INTENT_OBJECT_LENGTH = 10;
    private static final String[] MOTION_LEAD_INS = {"对了", "对啦", "话说", "顺便问一下"};
    private static final String[] MOTION_OBJECT_EXCLUSIONS = {"了", "过", "着", "得", "不", "没", "吗", "么", "嘛"};
    private static final String[] MOTION_EVALUATION_SUFFIXES = {
            "远", "近", "安全", "合适", "麻烦", "好玩", "好吃", "好看", "好", "堵", "贵", "便宜",
            "冷", "热", "久", "快", "慢", "累", "难", "容易", "人多", "人少", "值", "稳"
    };
    private static final Pattern MOTION_OBJECT = Pattern.compile("\\p{sc=Han}+");
    private static final Pattern NON_MOTION_PHRASE = Pattern.compile(
            "来(?:源|自|历|由|势|劲|回|路(?:清楚|$)|电(?:显示|号码|$)|信(?:内容|$))"
                    + "|去(?:年|掉|除|向|重(?:处理|一下|$)|世(?:的|后|$)|皮$)"
                    + "|过去(?:的|是|[一二两三四五六七八九十数这那])");

    private static final String[] TRAVEL_MARKERS = {
            "到了吗", "到了没", "到哪了", "到哪啦", "到哪里了", "几点到",
            "快到了吗", "快到了没", "出发了吗", "出发了没", "在路上了吗", "还要多久", "多久到"
    };
    private static final String[] TASK_MARKERS = {
            "好了没", "好了吗", "搞定了吗", "搞定了没", "弄好了吗", "弄好了没",
            "改好了吗", "改好了没", "完成了吗", "完成了没", "发了吗", "发了没", "进度怎么样", "进度咋样"
    };
    private static final String[] MEAL_MARKERS = {
            "吃饭了吗", "吃饭了没", "吃了吗", "吃了没", "吃过饭了吗", "吃过饭了没",
            "吃晚饭了吗", "吃午饭了吗", "吃早饭了吗"
    };

    private record QuestionRule(int maxLength, String[] suffixes, String[] markers,
                                boolean allowMidSentenceWithoutQuestionMark,
                                @Nullable String motionVerb, CharSequence[] reply) {}

    private static final QuestionRule[] QUESTION_RULES = {
            new QuestionRule(16,
                    new String[]{"在吗", "在么", "在嘛", "在不在", "有空吗", "有空没", "有时间吗", "忙不忙", "忙吗"},
                    new String[]{"在不在", "有没有空", "有空吗", "有时间吗", "忙不忙"},
                    false, null, PRESENCE),
            new QuestionRule(Integer.MAX_VALUE,
                    new String[]{"行不行", "可以吗", "可以么", "方便吗", "方便不", "行吗", "行么", "ok吗", "OK吗", "Ok吗", "成不成"},
                    new String[]{"能不能", "可不可以", "行不行", "方不方便", "可以吗", "方便吗"},
                    false, null, CAPABILITY),
            new QuestionRule(Integer.MAX_VALUE,
                    new String[]{"有吗", "有没", "有没有"},
                    new String[]{"有没有"},
                    false, null, AVAILABILITY),
            new QuestionRule(Integer.MAX_VALUE,
                    new String[]{"来不来"},
                    new String[]{"来不来"},
                    true, "来", COME_INTENT),
            new QuestionRule(Integer.MAX_VALUE,
                    new String[]{"去不去"},
                    new String[]{"去不去"},
                    true, "去", GO_INTENT),
            new QuestionRule(Integer.MAX_VALUE,
                    new String[]{"想不想"},
                    new String[]{"想不想"},
                    true, null, WANT_INTENT),
            new QuestionRule(Integer.MAX_VALUE,
                    new String[]{"要吗", "要么", "要不要"},
                    new String[]{"要不要"},
                    true, null, PREFERENCE),
            new QuestionRule(Integer.MAX_VALUE,
                    new String[]{"吗", "么", "对不对", "是不是", "对吗", "是吗"},
                    new String[]{"是不是", "是否", "对不对"},
                    false, null, CONFIRMATION)
    };

    private static final String[] MORNING_WORDS = {"早", "早安", "早上好", "上午好"};
    private static final String[] NIGHT_WORDS = {"晚安", "早点睡", "早点休息"};
    private static final String[] THANKS_WORDS = {"谢谢", "多谢", "感谢", "辛苦了", "辛苦啦", "麻烦了", "麻烦你了"};
    private static final String[] APOLOGY_WORDS = {"不好意思", "抱歉", "对不起"};
    private static final String[] WAIT_WORDS = {
            "稍等", "稍等一下", "等一下", "等我一下", "一会回你", "一会儿回你", "我先忙一下", "先忙一下"
    };

    enum Source { RULE, SEMANTIC, ORDINARY, CLAWBOT }

    record Result(CharSequence[] choices, Source source) {}

    interface SemanticMatcher {
        @Nullable CharSequence[] match(String sentence, boolean groupChat);
    }

    private static final Result ORDINARY_RESULT = new Result(ORDINARY, Source.ORDINARY);
    private static final Result CLAWBOT_RESULT = new Result(
            new String[]{"/approve", "/approve session", "/deny"}, Source.CLAWBOT);

    // Mirrors pre_gate in tools/build_quick_reply_semantic.py.
    private static final String SEMANTIC_WHITESPACE = "[" + QuickReplySemanticModel.PYTHON_WHITESPACE + "]";
    private static final Pattern SEMANTIC_URL = Pattern.compile(
            "https?://|www\\.|[a-z0-9-]+\\.invalid(?![a-z0-9_])", Pattern.CASE_INSENSITIVE);
    private static final Pattern SEMANTIC_CODE = Pattern.compile(
            "[{}<>=`]|&&|\\|\\||(?:^|" + SEMANTIC_WHITESPACE + ")(?:echo|return|import)" + SEMANTIC_WHITESPACE);
    private static final Pattern SEMANTIC_SENSITIVE = Pattern.compile(
            "\\p{Nd}{6,}|验证码|校验码|(?:订单|运单|流水|票据|工单)(?:号|编号)"
                    + "|转[账帐]|汇款|[收付打退]款|押金|贷款|借款|借钱|还钱|担保|代扣|银行卡|红包"
                    + "|合同|签[字署]|[0-9零〇一二两三四五六七八九十百千万亿]+(?:元|块钱?|角钱|分[钱币])");
    private static final Pattern SEMANTIC_INDIRECT = Pattern.compile(
            "听说|有人问|他们问|老板问|同事说|群公告|转述|那边说|他说|她说|让我问|大家都在");
    private static final Pattern SEMANTIC_HIGH_RISK = Pattern.compile(
            "^(?:(?:今天|今儿|明天|今晚|这次|这回|现在|暂时|这边|刚才|刚|目前)[，,"
                    + QuickReplySemanticModel.PYTHON_WHITESPACE + "]*)?"
                    + "(?:已经|我已经|我刚|我这边已经|我发完|我到[了家]|我吃过|我把"
                    + "|不用|不必|不需要|无需|先别|那就别|别再|别管|别发|算了|算啦|取消)"
                    + "|^我[^\\n]{0,4}(?:已经|刚|才|把|传完|发完|吃过|到了)");

    static CharSequence[] choices(Message latest) {
        if (latest == null) return ORDINARY;
        return choices(Collections.singletonList(latest), false);
    }

    @Nullable static CharSequence[] choices(@Nullable List<Message> messages, boolean groupChat) {
        Result result = evaluate(messages, groupChat, null);
        return result == null ? null : result.choices();
    }

    @Nullable static Result clawBotChoices(@Nullable List<Message> messages, List<String> keywords) {
        if (messages == null || keywords.isEmpty()) return null;
        for (Message message : messages) {
            String text = plainText(message);
            if (text == null) continue;
            String folded = text.toLowerCase(Locale.ROOT);
            for (String keyword : keywords)
                if (folded.contains(keyword.toLowerCase(Locale.ROOT))) return CLAWBOT_RESULT;
        }
        return null;
    }

    @Nullable static Result evaluate(@Nullable List<Message> messages, boolean groupChat,
                                     @Nullable SemanticMatcher semanticMatcher) {
        if (messages == null || messages.isEmpty()) return null;
        Message latest = messages.get(messages.size() - 1);
        if (latest == null) return null;
        String latestText = plainText(latest);
        if (latestText == null) return ORDINARY_RESULT;

        String contextText = resolveContextText(messages, latest, latestText, groupChat);
        int end = contextText.length();
        while (end > 0 && SENTENCE_BREAKS.indexOf(contextText.charAt(end - 1)) >= 0) end--;
        if (end == 0) return ORDINARY_RESULT;
        int start = end;
        while (start > 0 && SENTENCE_BREAKS.indexOf(contextText.charAt(start - 1)) < 0) start--;
        String sentence = contextText.substring(start, end).trim();
        if (sentence.isEmpty()) return ORDINARY_RESULT;
        boolean hasQuestionMark = contextText.indexOf('？', end) >= 0 || contextText.indexOf('?', end) >= 0;

        if (semanticMatcher != null) {
            String candidate = hasQuestionMark ? sentence + "？" : sentence;
            // Sentence extraction can split a URL or leave an indirect-speech marker in a prior clause.
            if (passesSemanticPreGate(candidate) && (start == 0 || !containsSemanticTrap(contextText))) {
                CharSequence[] matched = semanticMatcher.match(candidate, groupChat);
                if (matched != null && matched.length > 0) return new Result(matched, Source.SEMANTIC);
            }
        }

        CharSequence[] alt = matchAlternativeChoices(sentence, hasQuestionMark);
        if (alt != null) return new Result(alt, Source.RULE);

        CharSequence[] status = matchStatusQuestion(sentence, hasQuestionMark);
        if (status != null) return new Result(status, Source.RULE);

        CharSequence[] structured = matchStructuredQuestion(sentence, hasQuestionMark);
        if (structured != null) return new Result(structured, Source.RULE);

        CharSequence[] social = matchSocialPhrase(sentence, hasQuestionMark);
        if (social != null) return new Result(social, Source.RULE);

        return ORDINARY_RESULT;
    }

    static boolean passesSemanticPreGate(String candidate) {
        String text = candidate.trim();
        return text.length() >= 2 && text.length() <= 36 && !text.codePoints().allMatch(Character::isDigit)
                && !containsSemanticTrap(text)
                && (QuickReplySemanticModel.hasQuestionSignal(text) || !SEMANTIC_HIGH_RISK.matcher(text).find());
    }

    private static boolean containsSemanticTrap(String text) {
        return SEMANTIC_URL.matcher(text).find() || SEMANTIC_CODE.matcher(text).find()
                || SEMANTIC_SENSITIVE.matcher(text).find() || SEMANTIC_INDIRECT.matcher(text).find();
    }

    @Nullable private static String plainText(@Nullable Message message) {
        if (message == null || message.getDataMimeType() != null
                || message.getExtras().getBoolean(VoiceNotificationText.PLAIN)) return null;
        String text = trimText(message.getText());
        return text.isEmpty() || isMediaPlaceholder(text) ? null : text;
    }

    private static boolean isMediaPlaceholder(String text) {
        int len = text.length();
        if (len < 3 || len > 14 || text.charAt(0) != '[' || text.charAt(len - 1) != ']') return false;
        for (int i = 1; i < len - 1; i++) {
            char c = text.charAt(i);
            if (c == '[' || c == ']' || c == '\r' || c == '\n') return false;
        }
        return true;
    }

    private static boolean isTrailingQuestionPunctuation(String text) {
        boolean hasQuestion = false;
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if (c == '？' || c == '?') {
                hasQuestion = true;
            } else if (!Character.isWhitespace(c) && TRAILING_PUNCT_SET.indexOf(c) < 0) {
                return false;
            }
        }
        return hasQuestion;
    }

    private static boolean hasInvalidOptionChar(String text) {
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if (Character.isWhitespace(c) || OPTION_INVALID_SET.indexOf(c) >= 0) return true;
        }
        return false;
    }

    private static String resolveContextText(List<Message> messages, Message latest, String latestText, boolean groupChat) {
        if (messages.size() < 2) return latestText;
        if (!isTrailingQuestionPunctuation(latestText) && !latestText.startsWith("还是")) return latestText;

        Message prev = messages.get(messages.size() - 2);
        String prevText = plainText(prev);
        if (prevText == null || prevText.length() > MAX_PREV_TEXT_LENGTH) return latestText;
        if (!canMergeWithPrevious(prev, latest, groupChat)) return latestText;
        return prevText + latestText;
    }

    private static boolean canMergeWithPrevious(Message prev, Message latest, boolean groupChat) {
        long prevTime = prev.getTimestamp();
        long latestTime = latest.getTimestamp();
        if (prevTime > 0 && latestTime > 0) {
            long delta = latestTime - prevTime;
            if (delta < 0 || delta > CONTEXT_MERGE_WINDOW_MS) return false;
        }
        Person prevPerson = prev.getPerson();
        Person latestPerson = latest.getPerson();
        if (groupChat) return sameSender(prevPerson, latestPerson);
        return prevPerson == null || latestPerson == null || sameSender(prevPerson, latestPerson);
    }

    private static boolean sameSender(@Nullable Person a, @Nullable Person b) {
        if (a == null || b == null) return false;
        String keyA = trimText(a.getKey());
        String keyB = trimText(b.getKey());
        if (!keyA.isEmpty() || !keyB.isEmpty()) return Objects.equals(keyA, keyB);
        String nameA = trimText(a.getName());
        String nameB = trimText(b.getName());
        return !nameA.isEmpty() && Objects.equals(nameA, nameB);
    }

    @Nullable private static CharSequence[] matchAlternativeChoices(String sentence, boolean hasQuestionMark) {
        int idx = sentence.indexOf("还是");
        if (idx <= 0 || sentence.indexOf("还是", idx + 2) >= 0) return null;
        if (!hasQuestionMark && containsAny(sentence, INDIRECT_MARKERS)) return null;

        String leftRaw = sentence.substring(0, idx).trim();
        String rightRaw = sentence.substring(idx + 2).trim();
        if (leftRaw.isEmpty() || rightRaw.isEmpty() || endsWithAny(leftRaw, HAISHI_SUBJECT_TAILS)) return null;

        String optB = cleanRightOption(rightRaw);
        String optA = cleanLeftOption(leftRaw, optB);
        if (optA.isEmpty() || optB.isEmpty()) return null;

        boolean positiveNegative = optB.equals("不" + optA) || optB.equals("没" + optA);
        if (!positiveNegative && startsWithAny(rightRaw, HAISHI_ADVERB_PREFIXES)) return null;

        boolean hasSignal = hasQuestionMark || positiveNegative || endsWithAny(rightRaw, HAISHI_SIGNAL_SUFFIXES);
        if (!hasSignal || !isValidOption(optA) || !isValidOption(optB) || optA.equals(optB)) return null;
        return new CharSequence[]{optA, optB, "都可以"};
    }

    private static String cleanLeftOption(String leftRaw, String optB) {
        String s = lastClause(leftRaw);
        while (true) {
            String stripped = stripLongestPrefix(s, LEFT_LEAD_PREFIXES);
            if (stripped.equals(s) || stripped.isEmpty()) break;
            s = stripped;
        }
        if (!startsWithAny(optB, TIME_LEAD_PREFIXES)) {
            String stripped = stripLongestPrefix(s, TIME_LEAD_PREFIXES);
            if (!stripped.isEmpty()) s = stripped;
        }
        if (!optB.isEmpty() && SHARED_VERB_CHARS.indexOf(optB.charAt(0)) >= 0) {
            int verbIdx = s.lastIndexOf(optB.charAt(0));
            if (verbIdx > 0 && verbIdx < s.length() - 1) s = s.substring(verbIdx);
        }
        return s.trim();
    }

    private static String cleanRightOption(String rightRaw) {
        String s = rightRaw.trim();
        while (true) {
            String stripped = stripLongestSuffix(s, HAISHI_SIGNAL_SUFFIXES);
            if (stripped.equals(s) || stripped.isEmpty()) break;
            s = stripped.trim();
        }
        return s;
    }

    private static boolean isValidOption(String option) {
        return !option.isEmpty() && option.length() <= MAX_OPTION_LENGTH
                && !hasInvalidOptionChar(option)
                && !containsAny(option, OPEN_MARKERS)
                && !equalsAny(option, OPTION_BLACKLIST);
    }

    @Nullable private static CharSequence[] matchStatusQuestion(String sentence, boolean hasQuestionMark) {
        if (!hasQuestionMark && containsAny(sentence, INDIRECT_MARKERS)) return null;
        if (containsAny(sentence, TRAVEL_MARKERS) && !sentence.contains("知道")) return TRAVEL_PROGRESS;
        if (containsAny(sentence, TASK_MARKERS)) return TASK_PROGRESS;
        if (containsAny(sentence, MEAL_MARKERS)) return MEAL_CHECK;
        return null;
    }

    @Nullable private static CharSequence[] matchStructuredQuestion(String sentence, boolean hasQuestionMark) {
        if (containsAny(sentence, OPEN_MARKERS)) return null;
        if (!hasQuestionMark && containsAny(sentence, INDIRECT_MARKERS)) return null;
        String normalized = stripQuestionTrailingParticles(sentence);
        if (normalized.isEmpty()) return null;

        for (QuestionRule rule : QUESTION_RULES) {
            if (normalized.length() > rule.maxLength()) continue;
            CharSequence[] matched = matchQuestionRule(normalized, hasQuestionMark, rule);
            if (matched != null) return matched;
        }
        return null;
    }

    @Nullable private static CharSequence[] matchSocialPhrase(String sentence, boolean hasQuestionMark) {
        if (hasQuestionMark || sentence.length() > 20 || sentence.contains("吗") || sentence.contains("么")) return null;
        String trimmed = stripTrailingParticles(sentence);
        if (equalsAny(trimmed, MORNING_WORDS)) return MORNING_GREETING;
        if (equalsAny(trimmed, NIGHT_WORDS)) return NIGHT_GREETING;
        if (containsAny(sentence, THANKS_WORDS)) return THANKS_REPLY;
        if (containsAny(sentence, APOLOGY_WORDS)) return APOLOGY_REPLY;
        if (sentence.length() <= 10 && equalsAny(trimmed, WAIT_WORDS)) return WAIT_ACK;
        return null;
    }

    @Nullable private static CharSequence[] matchQuestionRule(String sentence, boolean hasQuestionMark, QuestionRule rule) {
        if (endsWithAny(sentence, rule.suffixes())) return rule.reply();
        if (rule.motionVerb() != null) {
            CharSequence[] matched = matchMotionQuestion(sentence, rule.motionVerb(), rule.reply());
            if (matched != null) return matched;
        }
        if (hasQuestionMark) return containsAny(sentence, rule.markers()) ? rule.reply() : null;
        if (rule.allowMidSentenceWithoutQuestionMark()) {
            return matchesMidSentenceIntent(sentence, rule.markers()) ? rule.reply() : null;
        }
        return startsWithAny(sentence, rule.markers()) ? rule.reply() : null;
    }

    @Nullable private static CharSequence[] matchMotionQuestion(String sentence, String verb, CharSequence[] reply) {
        int particle = sentence.length() - 1;
        if ("吗么嘛".indexOf(sentence.charAt(particle)) < 0 || sentence.endsWith("干嘛")) return null;

        String stem = sentence.substring(0, particle);
        // Retain the established bare 来/去 cases, including modal leads such as 会来吗.
        if (stem.endsWith(verb)) {
            String prefix = stem.substring(0, stem.length() - verb.length()).trim();
            if (!containsAny(prefix, INDIRECT_CONTEXT_MARKERS)
                    && isPureLeadPrefix(lastClause(prefix), MODAL_LEAD_PREFIXES)) return reply;
        }

        String clause = lastClause(sentence);
        int verbIndex = clause.indexOf(verb);
        if (verbIndex < 0) return null;
        int motionStart = verbIndex > 0 && clause.charAt(verbIndex - 1) == '过' ? verbIndex - 1 : verbIndex;
        if (!isPureLeadPrefix(clause.substring(0, motionStart), MOTION_PLAN_LEAD_PREFIXES)) return null;

        String leadIn = sentence.substring(0, sentence.length() - clause.length()).trim();
        if (!leadIn.isEmpty()) {
            if (!leadIn.endsWith("，") && !leadIn.endsWith(",")) return null;
            String lead = leadIn.substring(0, leadIn.length() - 1).trim();
            if (!equalsAny(lead, MOTION_LEAD_INS) && !isPureLeadPrefix(lead, null)) return null;
        }

        String object = clause.substring(verbIndex + verb.length(), clause.length() - 1);
        if (object.isEmpty()) return reply;
        if (object.length() > MAX_INTENT_OBJECT_LENGTH || !MOTION_OBJECT.matcher(object).matches()
                || containsAny(object, MOTION_OBJECT_EXCLUSIONS) || containsAny(object, NON_QUESTION_SUFFIX_MARKERS)
                || NON_MOTION_PHRASE.matcher(clause.substring(motionStart, clause.length() - 1)).lookingAt()) return null;
        if (object.endsWith("的")) return CONFIRMATION;
        return endsWithAny(object, MOTION_EVALUATION_SUFFIXES) ? null : reply;
    }

    private static boolean matchesMidSentenceIntent(String sentence, String[] markers) {
        for (String marker : markers) {
            int idx = sentence.indexOf(marker);
            if (idx < 0) continue;
            String fullPrefix = sentence.substring(0, idx).trim();
            String tail = sentence.substring(idx + marker.length()).trim();
            if (!containsAny(fullPrefix, INDIRECT_CONTEXT_MARKERS)
                    && isPureLeadPrefix(lastClause(fullPrefix), null)
                    && tail.length() <= MAX_INTENT_OBJECT_LENGTH
                    && !containsAny(tail, NON_QUESTION_SUFFIX_MARKERS)) {
                return true;
            }
        }
        return false;
    }

    private static boolean isPureLeadPrefix(String text, @Nullable String[] modalPrefixes) {
        String s = text.trim();
        while (!s.isEmpty()) {
            String stripped = stripLongestPrefix(s, DIRECT_QUESTION_LEAD_PREFIXES);
            if (stripped.equals(s) && modalPrefixes != null) {
                stripped = stripLongestPrefix(s, modalPrefixes);
            }
            if (stripped.equals(s)) return false;
            s = stripped;
        }
        return true;
    }

    private static String stripQuestionTrailingParticles(String text) {
        int end = text.length();
        while (end > 0 && QUESTION_TRAILING_PARTICLES.indexOf(text.charAt(end - 1)) >= 0) end--;
        return text.substring(0, end).trim();
    }

    private static String lastClause(String text) {
        for (int i = text.length() - 1; i >= 0; i--) {
            if (CLAUSE_SEPS.indexOf(text.charAt(i)) >= 0 && i + 1 < text.length()) {
                return text.substring(i + 1).trim();
            }
        }
        return text;
    }

    private static String stripLongestPrefix(String text, String[] prefixes) {
        String best = "";
        for (String prefix : prefixes) {
            if (text.startsWith(prefix) && prefix.length() > best.length()) best = prefix;
        }
        return best.isEmpty() ? text : text.substring(best.length()).trim();
    }

    private static String stripLongestSuffix(String text, String[] suffixes) {
        String best = "";
        for (String suffix : suffixes) {
            if (text.endsWith(suffix) && suffix.length() > best.length()) best = suffix;
        }
        return best.isEmpty() ? text : text.substring(0, text.length() - best.length()).trim();
    }

    private static String stripTrailingParticles(String text) {
        int end = text.length();
        while (end > 0) {
            char c = text.charAt(end - 1);
            if (c == '呀' || c == '啊' || c == '啦' || c == '哈' || c == '~' || c == '～') end--;
            else break;
        }
        return text.substring(0, end).trim();
    }

    private static String trimText(@Nullable CharSequence text) {
        return text == null ? "" : text.toString().trim();
    }

    private static boolean equalsAny(String text, String[] candidates) {
        for (String candidate : candidates) if (text.equals(candidate)) return true;
        return false;
    }

    private static boolean containsAny(String text, String[] markers) {
        for (String marker : markers) if (text.contains(marker)) return true;
        return false;
    }

    private static boolean startsWithAny(String text, String[] prefixes) {
        for (String prefix : prefixes) if (text.startsWith(prefix)) return true;
        return false;
    }

    private static boolean endsWithAny(String text, String[] suffixes) {
        for (String suffix : suffixes) if (text.endsWith(suffix)) return true;
        return false;
    }

    private QuickReply() {}
}
