package com.yunqi.sweepneo;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 文本工具：颜色代码、HEX 颜色与占位符替换。
 * 不依赖 ChatColor API：HEX 手工构造 §x 逐位格式，& 代码逐位映射，
 * 原版客户端 1.16+ 可直接识别。
 */
public final class Text {

    private static final Pattern HEX = Pattern.compile("&#([0-9a-fA-F]{6})");
    private static final Pattern CODE = Pattern.compile("&([0-9a-fk-or])");

    private Text() {
    }

    public static String color(String raw) {
        if (raw == null || raw.isEmpty()) return "";
        Matcher matcher = HEX.matcher(raw);
        StringBuilder buffer = new StringBuilder();
        while (matcher.find()) {
            StringBuilder hex = new StringBuilder("§x");
            for (char c : matcher.group(1).toCharArray()) {
                hex.append('§').append(Character.toLowerCase(c));
            }
            matcher.appendReplacement(buffer, Matcher.quoteReplacement(hex.toString()));
        }
        matcher.appendTail(buffer);
        return CODE.matcher(buffer).replaceAll("§$1");
    }

    /** 按键值对替换 %key% 占位符，kv 形如 "%player%", "Steve" 成对出现。 */
    public static String format(String raw, String... kv) {
        if (raw == null) return "";
        String result = raw;
        for (int i = 0; i + 1 < kv.length; i += 2) {
            result = result.replace(kv[i], kv[i + 1]);
        }
        return result;
    }

    /** 毫秒 -> mm:ss 用时文本。 */
    public static String duration(long ms) {
        long total = Math.max(0, ms) / 1000L;
        return String.format("%02d:%02d", total / 60L, total % 60L);
    }
}
