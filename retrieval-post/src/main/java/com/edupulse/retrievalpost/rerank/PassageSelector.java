package com.edupulse.retrievalpost.rerank;

import java.util.LinkedHashSet;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * Picks the part of a long chunk that the cross-encoder should read.
 *
 * <p>The reranker model reads at most 512 tokens (about 1,800 characters of English), while chunks have up to 800
 * tokens; everything after the limit would be cut off, so an answer near the end of a chunk was invisible to it.
 * A chunk longer than {@code maxChars} is therefore scored on one window of {@code maxChars} characters: the window
 * (windows overlap by half) that contains the most distinct words of the question. Ties go to the earlier window, and
 * when no word of the question occurs, the start of the chunk is used, as before. The full chunk is still returned
 * to the caller: only the text sent to the reranker is shortened.
 */
public final class PassageSelector {

    private static final Pattern NON_WORD = Pattern.compile("[^\\p{L}\\p{N}]+");

    /** Words that say nothing about the topic (English and Romanian question words, articles, prepositions). */
    private static final Set<String> STOP_WORDS = Set.of(
            "the", "and", "for", "are", "what", "which", "how", "does", "did", "with", "that", "this", "from", "into",
            "when", "where", "who", "why", "much", "many", "after", "before", "their", "have", "has", "was", "were",
            "can", "could", "should", "would", "about", "there", "they", "them", "its", "any", "all", "you", "your",
            "care", "este", "sunt", "pentru", "din", "cum", "unde", "cine", "cand", "când", "sau", "mai", "fie",
            "acest", "aceasta", "această", "lui", "unei", "unui", "prin", "dupa", "după", "catre", "către", "cât");

    private final int maxChars;

    /** @param maxChars window size in characters; 0 disables the selection (texts are sent whole) */
    public PassageSelector(int maxChars) {
        if (maxChars < 0) {
            throw new IllegalArgumentException("maxChars must be >= 0");
        }
        this.maxChars = maxChars;
    }

    public String select(String query, String text) {
        if (maxChars == 0 || text.length() <= maxChars) {
            return text;
        }
        Set<String> terms = terms(query);
        String lower = text.toLowerCase(Locale.ROOT);
        int step = Math.max(1, maxChars / 2);
        int bestStart = 0;
        int bestHits = -1;
        for (int start = 0; start < text.length(); start += step) {
            int end = Math.min(text.length(), start + maxChars);
            String window = lower.substring(start, end);
            int hits = 0;
            for (String term : terms) {
                if (window.contains(term)) {
                    hits++;
                }
            }
            if (hits > bestHits) {
                bestHits = hits;
                bestStart = start;
            }
            if (end == text.length()) {
                break;
            }
        }
        return window(text, bestStart);
    }

    /** The window starting at {@code start}, moved to whole words so no word is cut in half. */
    private String window(String text, int start) {
        int from = start;
        if (from > 0) {
            int space = text.indexOf(' ', from);
            int newline = text.indexOf('\n', from);
            int boundary = space < 0 ? newline : newline < 0 ? space : Math.min(space, newline);
            from = boundary < 0 || boundary - start > 40 ? start : boundary + 1;
        }
        int to = Math.min(text.length(), from + maxChars);
        if (to < text.length()) {
            int boundary = Math.max(text.lastIndexOf(' ', to), text.lastIndexOf('\n', to));
            if (boundary > from + maxChars / 2) {
                to = boundary;
            }
        }
        return text.substring(from, to).strip();
    }

    /**
     * Distinct question words of at least three letters, without stop words. Longer words are cut to their first five
     * letters, so "covered" also finds "coverage" and "deposits" finds "deposit".
     */
    static Set<String> terms(String query) {
        Set<String> terms = new LinkedHashSet<>();
        for (String word : NON_WORD.split(query.toLowerCase(Locale.ROOT))) {
            if (word.length() >= 3 && !STOP_WORDS.contains(word)) {
                terms.add(word.length() > 5 ? word.substring(0, 5) : word);
            }
        }
        return terms;
    }
}
