package com.edupulse.retrievalpost.stitch;

/**
 * Joins two consecutive chunks without repeating their overlap.
 *
 * <p>The splitter in rag-common repeats the last segments of a chunk (up to CHUNK_OVERLAP tokens) at the start of the
 * next one, with the same separators, so the end of chunk N and the start of chunk N+1 are the same text. The overlap
 * is found exactly: the longest prefix of the second text that is also a suffix of the first one (prefix function,
 * linear time). Matches shorter than {@code minChars} are ignored, so a coincidence such as a shared final "." or
 * "the" is never cut.
 */
public final class OverlapDedup {

    /** Separator used when two consecutive chunks share no text (overlap disabled, or a tail that did not fit). */
    static final String NO_OVERLAP_SEPARATOR = "\n";

    private OverlapDedup() {
    }

    /** Length of the text repeated at the end of {@code first} and the start of {@code second}, or 0. */
    public static int overlap(String first, String second, int minChars) {
        int max = Math.min(first.length(), second.length());
        if (max == 0 || max < minChars) {
            return 0;
        }
        String pattern = second.substring(0, max);
        String text = first.substring(first.length() - max);
        int[] prefix = prefixFunction(pattern);
        int matched = 0;
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            while (matched > 0 && (matched == pattern.length() || pattern.charAt(matched) != c)) {
                matched = prefix[matched - 1];
            }
            if (pattern.charAt(matched) == c) {
                matched++;
            }
        }
        return matched >= Math.max(1, minChars) ? matched : 0;
    }

    /** {@code first} followed by {@code second} without the overlapping text. */
    public static String join(String first, String second, int minChars) {
        if (first.isEmpty()) {
            return second;
        }
        if (second.isEmpty()) {
            return first;
        }
        int overlap = overlap(first, second, minChars);
        if (overlap == 0) {
            return first + NO_OVERLAP_SEPARATOR + second;
        }
        return first + second.substring(overlap);
    }

    /** prefix[i] = length of the longest proper prefix of pattern[0..i] that is also a suffix of it. */
    private static int[] prefixFunction(String pattern) {
        int[] prefix = new int[pattern.length()];
        for (int i = 1; i < pattern.length(); i++) {
            int k = prefix[i - 1];
            while (k > 0 && pattern.charAt(i) != pattern.charAt(k)) {
                k = prefix[k - 1];
            }
            if (pattern.charAt(i) == pattern.charAt(k)) {
                k++;
            }
            prefix[i] = k;
        }
        return prefix;
    }
}
