package com.interviewagent.adapter.input;

import com.interviewagent.domain.LanguageHint;

import java.util.Objects;
import java.util.regex.Pattern;

/** Deterministic ZH/EN/MIXED detector based on Unicode Han and Latin letter proportions. */
public final class LanguageHintDetector {
    private static final int MIN_MIXED_SCRIPT_LETTERS = 4;
    private static final double MIN_MIXED_SCRIPT_SHARE = 0.20d;
    private static final Pattern REDACTION_MARKER = Pattern.compile(
            "\\[(?:NAME|PHONE|EMAIL|ADDRESS)_REDACTED]", Pattern.CASE_INSENSITIVE);

    public LanguageHint detect(String sanitizedText) {
        Objects.requireNonNull(sanitizedText, "sanitizedText");
        if (sanitizedText.isBlank()) {
            throw new IllegalArgumentException("sanitized resume text must not be blank");
        }
        if (sanitizedText.length() > ResumeSanitizer.MAX_INPUT_LENGTH) {
            throw new IllegalArgumentException(
                    "sanitized resume text exceeds " + ResumeSanitizer.MAX_INPUT_LENGTH + " characters");
        }

        String content = REDACTION_MARKER.matcher(sanitizedText).replaceAll("");
        int hanLetters = 0;
        int latinLetters = 0;
        for (int offset = 0; offset < content.length(); ) {
            int codePoint = content.codePointAt(offset);
            Character.UnicodeScript script = Character.UnicodeScript.of(codePoint);
            if (script == Character.UnicodeScript.HAN) {
                hanLetters++;
            } else if (script == Character.UnicodeScript.LATIN && Character.isLetter(codePoint)) {
                latinLetters++;
            }
            offset += Character.charCount(codePoint);
        }

        if (hanLetters == 0 && latinLetters == 0) {
            throw new IllegalArgumentException("sanitized resume text has no detectable Han or Latin letters");
        }
        int total = hanLetters + latinLetters;
        double minorityShare = (double) Math.min(hanLetters, latinLetters) / total;
        if (hanLetters >= MIN_MIXED_SCRIPT_LETTERS
                && latinLetters >= MIN_MIXED_SCRIPT_LETTERS
                && minorityShare >= MIN_MIXED_SCRIPT_SHARE) {
            return LanguageHint.MIXED;
        }
        return hanLetters > latinLetters ? LanguageHint.ZH : LanguageHint.EN;
    }
}
