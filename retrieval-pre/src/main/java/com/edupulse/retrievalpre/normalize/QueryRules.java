package com.edupulse.retrievalpre.normalize;

import java.text.Normalizer;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * The normalization rules, in the order they run. Every pattern is compiled once, here.
 *
 * <p>ReDoS safety: no pattern has nested quantifiers. The prefix rule only matches at a known position
 * ({@code lookingAt} on a region), and the suffix rule only searches a short window at the end of the text, so the
 * work is linear in the length of the query whatever the input. {@code QueryNormalizerRedosTest} checks it.
 */
final class QueryRules {

    private QueryRules() {
    }

    // ---- phrases (case-insensitive; Romanian with and without diacritics) ----

    /** Courtesy phrases that may open a question. Longer forms come first: Java alternation is leftmost-first. */
    private static final String POLITE_PREFIX = String.join("|",
            // English
            "i (?:would|'d|’d) (?:like|love) to know(?: if| whether)?",
            "i (?:want|wanted|need) to know(?: if| whether)?",
            "i (?:was|am) wondering(?: if| whether)?",
            "(?:could|can|would) you (?:please )?(?:kindly )?(?:tell me|explain(?: to me)?|show me|let me know"
                    + "|help me understand|help me with|find out)(?: if| whether)?",
            "(?:could|can|would) you please",
            "do you know(?: if| whether)?",
            "(?:please|pls|plz|kindly)(?: (?:tell me|explain(?: to me)?|show me|let me know|help me understand))?",
            "tell me|explain to me|show me|help me understand|let me know",
            // Romanian
            "a[sșş] (?:vrea|dori)(?: s[aă])? (?:[sșş]tiu|aflu)(?: dac[aă])?",
            "(?:po[tțţ]i|pute[tțţ]i|ai putea|a[tțţ]i putea) s[aă](?:-mi| [iî]mi) (?:spui|spune[tțţ]i|explici|explica[tțţ]i)",
            "(?:[iî]mi|ne) (?:po[tțţ]i|pute[tțţ]i) spune",
            "spune(?:[tțţ]i)?-mi|explic[aă](?:[tțţ]i)?-mi",
            "(?:te|v[aă]) rog(?: frumos)?(?: s[aă](?:-mi| [iî]mi) (?:spui|spune[tțţ]i|explici|explica[tțţ]i))?");

    /** Greetings: removed only when punctuation or a courtesy phrase follows, so "Hello Kitty card" is kept. */
    private static final String GREETING =
            "(?:hi|hello|hey|good (?:morning|afternoon|evening)|dear (?:sir|madam|team)"
                    + "|bun[aă](?: ziua| seara| diminea[tțţ]a)?|salut(?:are)?)";

    /** Courtesy words that may close a question: "..., please?", "... Thanks!". */
    private static final String POLITE_SUFFIX =
            "please|pls|plz|thanks|thank you(?: very much)?|thx|(?:te|v[aă]) rog(?: frumos)?"
                    + "|mul[tțţ]umesc(?: frumos)?|mersi";

    /** Characters a phrase may be followed by before the real question starts. */
    private static final String SEPARATORS = "[\\s,.:;!?\\-]";

    private static final String NOT_WORD = "(?![\\p{L}\\p{N}])";

    static final Pattern PREFIX = Pattern.compile(
            "(?:" + GREETING + "(?:\\s*+[,.:;!?\\-]++|(?=\\s++(?:" + POLITE_PREFIX + ")" + NOT_WORD + "))"
                    + "|(?:" + POLITE_PREFIX + ")" + NOT_WORD + ")" + SEPARATORS + "*+",
            Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);

    static final Pattern SUFFIX = Pattern.compile(
            "(?<![\\p{L}\\p{N}])(?:" + POLITE_SUFFIX + ")$",
            Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);

    /** Longest text the suffix pattern can match; the search looks no further back than this. */
    static final int SUFFIX_WINDOW = 40;

    static final Pattern INVISIBLE = Pattern.compile("\\p{Cf}");
    static final Pattern CONTROL = Pattern.compile("\\p{Cc}");
    static final Pattern WHITESPACE = Pattern.compile("\\s+");
    static final Pattern CEDILLA = Pattern.compile("[şţŞŢ]");

    // ---- the rules, in order ----

    /** Full-width and compatibility characters become plain ones ("？" -> "?", non-breaking space -> space). */
    static final NormalizationRule UNICODE_NFKC = rule("unicode-nfkc",
            q -> Normalizer.normalize(q, Normalizer.Form.NFKC));

    /** Romanian ş ţ (cedilla) become ș ț (comma below), the spelling used in the documents. */
    static final NormalizationRule ROMANIAN_COMMA_BELOW = rule("romanian-comma-below",
            q -> CEDILLA.matcher(q).replaceAll(m -> switch (m.group().charAt(0)) {
                case 'ş' -> "ș";
                case 'ţ' -> "ț";
                case 'Ş' -> "Ș";
                default -> "Ț";
            }));

    /** Zero-width and other invisible format characters are dropped. */
    static final NormalizationRule REMOVE_INVISIBLE = rule("remove-invisible-characters",
            q -> INVISIBLE.matcher(q).replaceAll(""));

    /** Control characters (newlines, tabs, NUL...) become spaces. */
    static final NormalizationRule CONTROL_TO_SPACE = rule("control-characters-to-spaces",
            q -> CONTROL.matcher(q).replaceAll(" "));

    /** Runs of whitespace become one space; leading and trailing whitespace is removed. */
    static final NormalizationRule COLLAPSE_WHITESPACE = rule("collapse-whitespace",
            q -> WHITESPACE.matcher(q).replaceAll(" ").strip());

    /** Courtesy phrases and greetings at the start, as many as there are: "Hi, could you please tell me ...". */
    static final NormalizationRule STRIP_POLITE_PREFIXES = rule("strip-polite-prefixes", QueryRules::stripPrefixes);

    /** Trailing question marks (and ! , ; :) and courtesy words at the end: "..., please?" / "...? Thanks!". */
    static final NormalizationRule STRIP_TRAILING = rule("strip-trailing-question-marks-and-polite-words",
            QueryRules::stripTrailing);

    static final List<NormalizationRule> RULES = List.of(
            UNICODE_NFKC,
            ROMANIAN_COMMA_BELOW,
            REMOVE_INVISIBLE,
            CONTROL_TO_SPACE,
            COLLAPSE_WHITESPACE,
            STRIP_POLITE_PREFIXES,
            STRIP_TRAILING,
            COLLAPSE_WHITESPACE);

    private static String stripPrefixes(String q) {
        Matcher m = PREFIX.matcher(q);
        int start = 0;
        while (start < q.length()) {
            m.region(start, q.length());
            if (!m.lookingAt() || m.end() == start) {
                break;
            }
            start = m.end();
        }
        return q.substring(start);
    }

    private static String stripTrailing(String q) {
        Matcher m = SUFFIX.matcher(q).useTransparentBounds(true).useAnchoringBounds(true);
        int end = q.length();
        while (true) {
            while (end > 0 && isTrailingPunctuation(q.charAt(end - 1))) {
                end--;
            }
            if (end == 0) {
                break;
            }
            m.region(Math.max(0, end - SUFFIX_WINDOW), end);
            if (!m.find()) {
                break;
            }
            end = m.start();
        }
        return q.substring(0, end);
    }

    private static boolean isTrailingPunctuation(char c) {
        return Character.isWhitespace(c) || c == '?' || c == '!' || c == ',' || c == ';' || c == ':' || c == '¿' || c == '¡';
    }

    private static NormalizationRule rule(String name, java.util.function.UnaryOperator<String> body) {
        return new NormalizationRule() {
            @Override
            public String name() {
                return name;
            }

            @Override
            public String apply(String query) {
                return body.apply(query);
            }

            @Override
            public String toString() {
                return name;
            }
        };
    }
}
