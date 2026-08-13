package com.interviewagent.adapter.input;

import java.util.Objects;
import java.util.regex.Pattern;

/**
 * Deterministic phase-1 PII sanitizer for plain-text resumes.
 *
 * <p>The sanitizer only recognizes explicit identity labels and common phone/email forms. It does
 * not infer a person's identity and never logs or retains the original text.
 */
public final class ResumeSanitizer {
    public static final int MAX_INPUT_LENGTH = 30_000;
    public static final String NAME_MARKER = "[NAME_REDACTED]";
    public static final String PHONE_MARKER = "[PHONE_REDACTED]";
    public static final String EMAIL_MARKER = "[EMAIL_REDACTED]";
    public static final String ADDRESS_MARKER = "[ADDRESS_REDACTED]";

    private static final Pattern NAME_LABEL = labelled("姓名|name");
    private static final Pattern PHONE_LABEL = labelled("联系电话|联系电话号码|电话|手机|phone|mobile|tel");
    private static final Pattern ADDRESS_LABEL = labelled(
            "通信地址|家庭地址|岗位地址|工作地址|现居地|住址|地址|address|location");
    private static final Pattern EMAIL = Pattern.compile(
            "(?i)(?<![a-z0-9.!#$%&'*+/=?^_`{|}~-])"
                    + "[a-z0-9.!#$%&'*+/=?^_`{|}~-]+@[a-z0-9](?:[a-z0-9-]{0,61}[a-z0-9])?"
                    + "(?:\\.[a-z0-9](?:[a-z0-9-]{0,61}[a-z0-9])?)+");
    private static final Pattern MOBILE_PHONE = Pattern.compile(
            "(?<!\\d)(?:\\+?86[ -]?)?1[3-9]\\d(?:[ -]?\\d){8}(?!\\d)");
    private static final Pattern LANDLINE_PHONE = Pattern.compile(
            "(?<!\\d)0\\d{2,3}[ -]?\\d{7,8}(?!\\d)");
    private static final Pattern BARE_HAN_NAME = Pattern.compile("[\\p{IsHan}·]{2,6}");
    private static final Pattern BARE_LATIN_NAME = Pattern.compile(
            "[A-Z][A-Za-z'’-]{1,30}(?:\\h+[A-Z][A-Za-z'’-]{1,30}){1,3}");
    private static final Pattern RESUME_HEADING = Pattern.compile(
            "(?i)(?:个人简历|求职简历|简历|resume|curriculum\\h+vitae)");
    private static final Pattern UNLABELLED_HAN_ADDRESS = Pattern.compile(
            "(?m)^(\\h*)(?!.*https?://)(?=.{4,120}$)(?:.*(?:省|自治区|北京市|上海市|天津市|重庆市|市)"
                    + ".{0,30}(?:区|县|旗|路|街|道|巷|号|室|园|苑).*)(\\h*)$");
    private static final Pattern UNLABELLED_LATIN_ADDRESS = Pattern.compile(
            "(?im)^(\\h*)(?!.*https?://)(?=.{4,120}$)(?:\\d{1,6}\\h+.*\\h+"
                    + "(?:street|st\\.?|road|rd\\.?|avenue|ave\\.?|lane|ln\\.?|boulevard|blvd\\.?))(\\h*)$");

    public String sanitize(String originalText) {
        validateInput(originalText);
        String sanitized = replaceLabel(NAME_LABEL, originalText, NAME_MARKER);
        sanitized = replaceLabel(ADDRESS_LABEL, sanitized, ADDRESS_MARKER);
        sanitized = replaceLabel(PHONE_LABEL, sanitized, PHONE_MARKER);
        sanitized = EMAIL.matcher(sanitized).replaceAll(EMAIL_MARKER);
        sanitized = MOBILE_PHONE.matcher(sanitized).replaceAll(PHONE_MARKER);
        sanitized = LANDLINE_PHONE.matcher(sanitized).replaceAll(PHONE_MARKER);
        sanitized = redactBareNameAtDocumentStart(sanitized);
        sanitized = UNLABELLED_HAN_ADDRESS.matcher(sanitized)
                .replaceAll(match -> match.group(1) + ADDRESS_MARKER + match.group(2));
        sanitized = UNLABELLED_LATIN_ADDRESS.matcher(sanitized)
                .replaceAll(match -> match.group(1) + ADDRESS_MARKER + match.group(2));
        return sanitized;
    }

    private static String redactBareNameAtDocumentStart(String value) {
        int offset = 0;
        int inspectedContentLines = 0;
        while (offset < value.length() && inspectedContentLines < 3) {
            int lineEnd = offset;
            while (lineEnd < value.length() && value.charAt(lineEnd) != '\r' && value.charAt(lineEnd) != '\n') {
                lineEnd++;
            }
            String line = value.substring(offset, lineEnd);
            String trimmed = line.trim();
            if (!trimmed.isEmpty()) {
                inspectedContentLines++;
                if (RESUME_HEADING.matcher(trimmed).matches()) {
                    offset = nextLineOffset(value, lineEnd);
                    continue;
                }
                if (BARE_HAN_NAME.matcher(trimmed).matches() || BARE_LATIN_NAME.matcher(trimmed).matches()) {
                    int contentStart = offset + line.indexOf(trimmed);
                    return value.substring(0, contentStart) + NAME_MARKER
                            + value.substring(contentStart + trimmed.length());
                }
                break;
            }
            offset = nextLineOffset(value, lineEnd);
        }
        return value;
    }

    private static int nextLineOffset(String value, int lineEnd) {
        int next = lineEnd;
        if (next < value.length() && value.charAt(next) == '\r') {
            next++;
        }
        if (next < value.length() && value.charAt(next) == '\n') {
            next++;
        }
        return next;
    }

    private static Pattern labelled(String labels) {
        return Pattern.compile("(?im)^(\\h*(?:" + labels + ")\\h*[:：]\\h*)[^\\r\\n]*$");
    }

    private static String replaceLabel(Pattern pattern, String value, String marker) {
        return pattern.matcher(value).replaceAll(match -> match.group(1) + marker);
    }

    private static void validateInput(String value) {
        Objects.requireNonNull(value, "originalText");
        if (value.isBlank()) {
            throw new IllegalArgumentException("resume text must not be blank");
        }
        if (value.length() > MAX_INPUT_LENGTH) {
            throw new IllegalArgumentException("resume text exceeds " + MAX_INPUT_LENGTH + " characters");
        }
    }
}
