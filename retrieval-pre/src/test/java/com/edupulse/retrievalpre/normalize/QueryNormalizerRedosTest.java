package com.edupulse.retrievalpre.normalize;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

import java.time.Duration;
import java.util.Random;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;

/**
 * ReDoS: adversarial inputs of 100,000+ characters, built to make backtracking regexes slow (long runs that almost
 * match, then fail at the end), must each be normalized within {@link #TIME_LIMIT}. The search endpoint accepts at
 * most 2,000 characters, so these inputs are 50 times larger than anything a request can send.
 */
class QueryNormalizerRedosTest {

    static final Duration TIME_LIMIT = Duration.ofMillis(500);

    static Stream<Arguments> adversarialInputs() {
        Random random = new Random(7);
        StringBuilder noise = new StringBuilder();
        String alphabet = "please te rog ?!,;: \t​hi, thanks vă rog ";
        for (int i = 0; i < 150_000; i++) {
            noise.append(alphabet.charAt(random.nextInt(alphabet.length())));
        }
        return Stream.of(
                Arguments.of("courtesy prefix repeated", "please ".repeat(30_000) + "x"),
                Arguments.of("prefixes separated by punctuation", "please, ".repeat(30_000)),
                Arguments.of("Romanian prefix repeated", "te rog ".repeat(20_000) + "?"),
                Arguments.of("long multi-word prefix repeated", "could you please tell me ".repeat(5_000) + "fees"),
                Arguments.of("near-miss prefix", "pleas".repeat(30_000)),
                Arguments.of("greeting without punctuation", "hi ".repeat(50_000) + "fees"),
                Arguments.of("greeting then near-miss phrase", "hello could you ".repeat(10_000)),
                Arguments.of("spaces around one word", " ".repeat(100_000) + "x" + " ".repeat(100_000)),
                Arguments.of("question marks then a letter", "?".repeat(100_000) + "a"),
                Arguments.of("only question marks", "?".repeat(150_000)),
                Arguments.of("space and question mark pairs", "a" + " ?".repeat(60_000) + "b"),
                Arguments.of("punctuation run before text", " ,;:".repeat(30_000) + "x"),
                Arguments.of("courtesy suffix repeated", "fees please".repeat(12_000)),
                Arguments.of("suffixes separated by question marks", "x" + " please?".repeat(20_000)),
                Arguments.of("thanks repeated", "Thanks thanks ".repeat(10_000)),
                Arguments.of("invisible characters", "x" + "​".repeat(100_000) + "y"),
                Arguments.of("control characters", "a\u0000\n".repeat(50_000)),
                Arguments.of("random courtesy noise", noise.toString()));
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("adversarialInputs")
    void adversarialInputIsNormalizedWithinTheTimeLimit(String name, String input) {
        String result = assertTimeoutPreemptively(TIME_LIMIT, () -> QueryNormalizer.apply(input).normalized(), name);
        // and the result is still stable
        String again = assertTimeoutPreemptively(TIME_LIMIT, () -> QueryNormalizer.apply(result).normalized(), name);
        assertEquals(result, again, name);
    }
}
