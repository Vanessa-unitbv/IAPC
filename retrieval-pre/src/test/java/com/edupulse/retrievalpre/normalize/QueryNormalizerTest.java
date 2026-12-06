package com.edupulse.retrievalpre.normalize;

import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.slf4j.LoggerFactory;

import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.util.List;
import java.util.Random;
import java.util.regex.Pattern;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class QueryNormalizerTest {

    private static String normalize(String query) {
        return QueryNormalizer.apply(query).normalized();
    }

    // ---- the table: polite prefixes and trailing question marks ----

    @ParameterizedTest(name = "[{index}] \"{0}\" -> \"{1}\"")
    @CsvSource(delimiter = '|', ignoreLeadingAndTrailingWhitespace = false, textBlock = """
            Please, what is the deposit guarantee limit?|what is the deposit guarantee limit
            Could you please tell me what the fees are?|what the fees are
            Can you tell me how credit ratings affect lending??|how credit ratings affect lending
            Hi, can you explain how banking agents are regulated?|how banking agents are regulated
            Hello! Please tell me the ATM withdrawal fee?|the ATM withdrawal fee
            I would like to know the coverage limit for joint accounts?|the coverage limit for joint accounts
            I was wondering whether deposits in RON are covered?|deposits in RON are covered
            Kindly explain the temporary high balance rule|the temporary high balance rule
            Do you know if microfinance donors fund NGOs?|microfinance donors fund NGOs
            PLEASE TELL ME THE FEES|THE FEES
            please please tell me the fees|the fees
            What are the card fees, please?|What are the card fees
            What are the card fees? Thanks!|What are the card fees
            Why?!?|Why
            '  what   is   EEA  ?  '|what is EEA
            Fees for transfers ？|Fees for transfers
            Te rog, spune-mi care este plafonul de garantare?|care este plafonul de garantare
            Bună ziua, aș vrea să știu ce comisioane are contul?|ce comisioane are contul
            Vă rog frumos să-mi spuneți cât costă retragerea?|cât costă retragerea
            Poți să-mi spui ce este DGS?|ce este DGS
            Care este dobânda, vă rog?|Care este dobânda
            Ce acoperă garanția? Mulțumesc|Ce acoperă garanția
            Şi ţara de origine contează?|Și țara de origine contează
            Can you withdraw cash abroad?|Can you withdraw cash abroad
            Pleased customers and fees?|Pleased customers and fees
            Hello Kitty card fees?|Hello Kitty card fees
            What is the U.S. deposit insurance limit?|What is the U.S. deposit insurance limit
            Please?|Please?
            fees for cards|fees for cards
            """)
    void table(String query, String expected) {
        assertEquals(expected, normalize(query));
    }

    @Test
    void invisibleAndControlCharactersAreCleaned() {
        assertEquals("fees for cards", normalize("fees​ for cards?"));
        assertEquals("fees for cards", normalize("fees\n\tfor\u0000cards"));
    }

    @Test
    void textMadeOnlyOfCourtesyWordsKeepsTheCleanedText() {
        NormalizedQuery result = QueryNormalizer.apply("  Please,  thanks?  ");
        assertEquals("Please, thanks?", result.normalized());
        assertEquals(List.of("collapse-whitespace"), result.appliedRules());
        assertEquals("", normalize("​\u0000 "));
    }

    @Test
    void appliedRulesAreReportedInOrder() {
        NormalizedQuery result = QueryNormalizer.apply("Hi, could you tell me the fees??");
        assertEquals("the fees", result.normalized());
        assertEquals("Hi, could you tell me the fees??", result.original());
        assertEquals(List.of("strip-polite-prefixes", "strip-trailing-question-marks-and-polite-words"),
                result.appliedRules());
        assertTrue(result.changed());
        assertFalse(QueryNormalizer.apply("fees").changed());
    }

    // ---- ordered, precompiled, idempotent ----

    @Test
    void rulesRunInADocumentedOrder() {
        assertEquals(List.of(
                        "unicode-nfkc",
                        "romanian-comma-below",
                        "remove-invisible-characters",
                        "control-characters-to-spaces",
                        "collapse-whitespace",
                        "strip-polite-prefixes",
                        "strip-trailing-question-marks-and-polite-words",
                        "collapse-whitespace"),
                QueryRules.RULES.stream().map(NormalizationRule::name).toList());
    }

    @Test
    void everyPatternIsCompiledOnceAsAConstant() throws IllegalAccessException {
        int patterns = 0;
        for (Field field : QueryRules.class.getDeclaredFields()) {
            if (field.getType() == Pattern.class) {
                assertTrue(Modifier.isStatic(field.getModifiers()) && Modifier.isFinal(field.getModifiers()),
                        field.getName() + " must be static final");
                field.setAccessible(true);
                assertTrue(field.get(null) instanceof Pattern);
                patterns++;
            }
        }
        assertEquals(6, patterns);
    }

    private static final List<String> SAMPLES = List.of(
            "Please, what is the deposit guarantee limit?", "Hi, could you tell me the fees??", "fees, please?",
            "Te rog, spune-mi care este plafonul?", "Ce acoperă garanția? Mulțumesc", "Please?", "  ", "",
            "Hello Kitty?", "Why?!?", "please thanks please", "Şi ţara?", "fees​ for cards？");

    @Test
    void everyRuleIsIdempotent() {
        for (NormalizationRule rule : QueryRules.RULES) {
            for (String sample : SAMPLES) {
                String once = rule.apply(sample);
                assertEquals(once, rule.apply(once), rule.name() + " on \"" + sample + "\"");
            }
        }
    }

    @Test
    void normalizationIsIdempotentOnRandomInput() {
        String[] tokens = {"please", "Please", "PLEASE", " ", "  ", ",", "?", "!", "？", ".", "-", "fees", "te rog",
                "vă rog", "hi", "Hello", "thanks", "mulțumesc", "can you", "could you please", "tell me", "what",
                "is", "ș", "ş", "​", "\t", "\n", "spune-mi", "aș vrea să știu", "do you know", "kindly"};
        Random random = new Random(42);
        for (int i = 0; i < 5000; i++) {
            StringBuilder sb = new StringBuilder();
            int n = random.nextInt(12);
            for (int j = 0; j < n; j++) {
                sb.append(tokens[random.nextInt(tokens.length)]);
                if (random.nextBoolean()) {
                    sb.append(' ');
                }
            }
            String once = normalize(sb.toString());
            assertEquals(once, normalize(once), "input: \"" + sb + "\"");
        }
    }

    // ---- the original query is preserved in the logs ----

    @Test
    void originalQueryIsLoggedNextToTheNormalizedOne() {
        Logger logger = (Logger) LoggerFactory.getLogger(QueryNormalizer.class);
        ListAppender<ILoggingEvent> appender = new ListAppender<>();
        appender.start();
        logger.addAppender(appender);
        try {
            new QueryNormalizer().normalize("Could you please tell me the fees?");
            new QueryNormalizer().normalize("fees?\nINFO forged log line \"x\"");
        } finally {
            logger.detachAppender(appender);
        }
        assertEquals(2, appender.list.size());
        assertEquals("query normalized: original=\"Could you please tell me the fees?\" normalized=\"the fees\" "
                + "rules=[strip-polite-prefixes, strip-trailing-question-marks-and-polite-words]",
                appender.list.get(0).getFormattedMessage());
        // a newline in the query cannot start a fake log entry: it is written as \n, and quotes are escaped
        String second = appender.list.get(1).getFormattedMessage();
        assertTrue(second.startsWith("query normalized: original=\"fees?\\nINFO forged log line \\\"x\\\"\""), second);
        assertFalse(second.contains("\n"));
    }

    @Test
    void logEscapingIsReversible() {
        assertEquals("a\\\\b \\\"q\\\" \\n\\r\\t \\u0000 \\u200b ț", QueryNormalizer.escape("a\\b \"q\" \n\r\t \u0000 ​ ț"));
    }
}
