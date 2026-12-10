package com.hnscrcpy.sync;

import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 中英文短信/通知验证码智能提取器。
 * 严格要求命中验证码语义关键词，避免把手机号、订单号、金额、年份误识别为验证码。
 */
public final class OtpExtractor {

    private static final Pattern OTP_KEYWORD = Pattern.compile(
            "(?:验证码|校验码|动态码|确认码|安全码|登录码|随机码|激活码|动态口令|口令|verification\\s*code|security\\s*code|passcode|one[- ]time\\s*code|otp|auth\\s*code)",
            Pattern.CASE_INSENSITIVE);

    // 关键词紧跟数字（如 "验证码：482910" / "验证码为 1234" / "code is 884210"）
    private static final Pattern AFTER_KEYWORD = Pattern.compile(
            "(?:验证码|校验码|动态码|确认码|安全码|登录码|随机码|激活码|动态口令|口令|verification\\s*code|security\\s*code|passcode|otp|code)"
                    + "[\\s:：是为为为,，。\"'「」【】\\[\\]()（）]{0,10}(?<![0-9])(\\d{4,8})(?![0-9])",
            Pattern.CASE_INSENSITIVE);

    // 数字在前关键词在后（如 "482910 是您的验证码" / "123456 is your verification code"）
    private static final Pattern BEFORE_KEYWORD = Pattern.compile(
            "(?<![0-9])(\\d{4,8})(?![0-9])[\\s,，。\"'「」【】\\[\\]()（）]{0,8}"
                    + "(?:是您|为您|为您的|是|为|is\\s+your|is\\s+the)?[\\s]{0,6}"
                    + "(?:验证码|校验码|动态码|确认码|安全码|登录码|verification\\s*code|security\\s*code|passcode|otp)",
            Pattern.CASE_INSENSITIVE);

    // 兜底：整句包含验证码关键词时找首个独立 4-8 位纯数字（排除 20xx 年份、金额等）
    private static final Pattern STANDALONE_DIGITS = Pattern.compile("(?<![0-9.])(\\d{4,8})(?![0-9.元块年%])");

    private OtpExtractor() {
    }

    public static Optional<String> extract(String text) {
        if (text == null || text.isBlank()) {
            return Optional.empty();
        }
        if (!OTP_KEYWORD.matcher(text).find()) {
            return Optional.empty();
        }
        Matcher m1 = AFTER_KEYWORD.matcher(text);
        if (m1.find()) {
            return Optional.of(m1.group(1));
        }
        Matcher m2 = BEFORE_KEYWORD.matcher(text);
        if (m2.find()) {
            return Optional.of(m2.group(1));
        }
        Matcher m3 = STANDALONE_DIGITS.matcher(text);
        while (m3.find()) {
            String candidate = m3.group(1);
            if (!isLikelyYear(candidate)) {
                return Optional.of(candidate);
            }
        }
        return Optional.empty();
    }

    private static boolean isLikelyYear(String digits) {
        if (digits.length() != 4) {
            return false;
        }
        int v = Integer.parseInt(digits);
        return v >= 2020 && v <= 2035;
    }
}
