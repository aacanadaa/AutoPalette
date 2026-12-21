package com.example.autopalette.client.automation;

import java.util.Locale;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * Pure, unit-testable ArtMap title formatter matching upstream {@code TitleFilter.java} rules:
 * length 3..16, ASCII letters/digits/underscore only (no spaces or punctuation).
 */
public final class ArtTitleFormatter {
    public static final int MIN_LEN = 3;
    public static final int MAX_LEN = 16;

    private static final Pattern EXT_PATTERN = Pattern.compile("(?i)\\.(png|jpe?g|bmp|gif)$");
    private static final Pattern TILE_PATTERN = Pattern.compile("^r\\d+_c\\d+$");
    private static final Pattern VALID_TITLE_PATTERN = Pattern.compile("^[a-zA-Z0-9_]{3,16}$");

    private ArtTitleFormatter() {
    }

    public static String stripExtension(String fileName) {
        if (fileName == null) {
            return "";
        }
        return EXT_PATTERN.matcher(fileName.trim()).replaceFirst("");
    }

    public static String sanitizeToken(String raw) {
        if (raw == null || raw.isBlank()) {
            return "";
        }
        String cleaned = raw.trim()
                .replaceAll("[^a-zA-Z0-9_]", "_")
                .replaceAll("_+", "_");
        while (cleaned.startsWith("_")) {
            cleaned = cleaned.substring(1);
        }
        while (cleaned.endsWith("_")) {
            cleaned = cleaned.substring(0, cleaned.length() - 1);
        }
        return cleaned;
    }

    public static boolean isValidArtMapTitle(String title) {
        return title != null && VALID_TITLE_PATTERN.matcher(title).matches();
    }

    /**
     * Builds an ArtMap-compliant title {@code <filename>_<customword>} (or {@code <filename>} when
     * {@code customWord} is blank), preserving {@code r<row>_c<col>} tile prefixes when possible.
     * If {@code usedTitlesLower} is non-null, deduplicates case-insensitively and inserts the
     * winning lowercased title into the set.
     */
    public static String buildTitle(String fileName, String customWord, Set<String> usedTitlesLower) {
        String base = sanitizeToken(stripExtension(fileName));
        String custom = sanitizeToken(customWord);

        String candidate;
        if (base.isEmpty() && custom.isEmpty()) {
            candidate = "art";
        } else if (custom.isEmpty()) {
            candidate = trimTrailingUnderscores(truncate(base, MAX_LEN));
        } else if (base.isEmpty()) {
            candidate = trimTrailingUnderscores(truncate(custom, MAX_LEN));
        } else {
            String combined = base + "_" + custom;
            if (combined.length() <= MAX_LEN) {
                candidate = combined;
            } else if (TILE_PATTERN.matcher(base).matches()) {
                // Preserve r1_c2 prefix intact for multi-canvas murals
                if (base.length() >= MAX_LEN - 1) {
                    candidate = trimTrailingUnderscores(truncate(base, MAX_LEN));
                } else {
                    int customAvail = MAX_LEN - base.length() - 1;
                    String keptCustom = trimTrailingUnderscores(truncate(custom, customAvail));
                    candidate = keptCustom.isEmpty() ? base : base + "_" + keptCustom;
                }
            } else {
                int customKeep = Math.min(custom.length(), 7);
                int baseAvail = MAX_LEN - 1 - customKeep;
                if (baseAvail < 1) {
                    candidate = trimTrailingUnderscores(truncate(combined, MAX_LEN));
                } else {
                    String keptBase = trimTrailingUnderscores(truncate(base, baseAvail));
                    String keptCustom = trimTrailingUnderscores(truncate(custom, customKeep));
                    if (keptBase.isEmpty()) {
                        candidate = keptCustom;
                    } else if (keptCustom.isEmpty()) {
                        candidate = keptBase;
                    } else {
                        candidate = keptBase + "_" + keptCustom;
                    }
                }
            }
        }

        candidate = ensureMinLength(trimTrailingUnderscores(candidate));

        if (usedTitlesLower == null) {
            return candidate;
        }

        String chosen = candidate;
        if (usedTitlesLower.contains(chosen.toLowerCase(Locale.ROOT))) {
            for (int n = 2; n <= 999; n++) {
                String suffix = "_" + n;
                int stemMax = MAX_LEN - suffix.length();
                String stem = trimTrailingUnderscores(truncate(candidate, stemMax));
                if (stem.isEmpty()) {
                    stem = "art";
                }
                String attempt = ensureMinLength(stem + suffix);
                if (!usedTitlesLower.contains(attempt.toLowerCase(Locale.ROOT))) {
                    chosen = attempt;
                    break;
                }
            }
        }
        usedTitlesLower.add(chosen.toLowerCase(Locale.ROOT));
        return chosen;
    }

    /**
     * Generates a fallback title when {@code /artmap save} fails (e.g., duplicate title collision).
     */
    public static String buildRetryTitle(String failedTitle, int attempt) {
        String base = sanitizeToken(failedTitle);
        if (base.isEmpty()) {
            base = "art";
        }
        String suffix = "_" + Math.max(1, attempt);
        int stemMax = Math.max(1, MAX_LEN - suffix.length());
        String stem = trimTrailingUnderscores(truncate(base, stemMax));
        if (stem.isEmpty()) {
            stem = "a";
        }
        return ensureMinLength(stem + suffix);
    }

    private static String truncate(String s, int maxLen) {
        if (s.length() <= maxLen) {
            return s;
        }
        return s.substring(0, Math.max(0, maxLen));
    }

    private static String trimTrailingUnderscores(String s) {
        int end = s.length();
        while (end > 0 && s.charAt(end - 1) == '_') {
            end--;
        }
        int start = 0;
        while (start < end && s.charAt(start) == '_') {
            start++;
        }
        return s.substring(start, end);
    }

    private static String ensureMinLength(String s) {
        if (s.isEmpty()) {
            return "art";
        }
        if (s.length() == 1) {
            return s + "_1";
        }
        if (s.length() == 2) {
            return s + "1";
        }
        return s;
    }
}
