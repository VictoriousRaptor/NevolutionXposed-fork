package com.oasisfeng.nevo.decorators.wechat;

import android.content.SharedPreferences;

import androidx.annotation.Nullable;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

public final class ClawBotQuickReplyPolicy {
    public static final String PREF_KEYWORDS = "WeChatDecorator.quick_reply_clawbot_keywords";
    public static final String DEFAULT_KEYWORD = "想要运行一条需要你确认的命令";

    private ClawBotQuickReplyPolicy() {}

    @Nullable public static String readKeywords(SharedPreferences preferences) {
        try { return preferences.getString(PREF_KEYWORDS, null); }
        catch (ClassCastException invalidType) { return null; }
    }

    public static List<String> parseKeywords(@Nullable String value) {
        if (value == null) return Collections.singletonList(DEFAULT_KEYWORD);
        List<String> keywords = new ArrayList<>();
        for (String line : value.split("\\r\\n|\\n|\\r")) {
            String keyword = line.trim();
            if (!keyword.isEmpty()) keywords.add(keyword);
        }
        return keywords;
    }
}
