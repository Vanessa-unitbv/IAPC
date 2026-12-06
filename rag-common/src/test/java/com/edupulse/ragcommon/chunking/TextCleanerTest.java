package com.edupulse.ragcommon.chunking;

import org.junit.jupiter.api.Test;

import java.time.Duration;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;
import static org.junit.jupiter.api.Assertions.assertTrue;

class TextCleanerTest {

    // ---- failure / edge paths ----

    @Test
    void nullInputBecomesEmptyString() {
        assertEquals("", TextCleaner.clean(null));
    }

    @Test
    void controlCharactersAreRemoved() {
        assertEquals("abc", TextCleaner.clean("a\u0000b\u0007c"));
    }

    @Test
    void controlCharacterWithUnknownMeaningIsRemoved() {
        assertEquals("Oce", TextCleaner.clean("O\u0019ce"));
    }

    @Test
    void lineEndingHyphenBeforeUppercaseIsNotJoined() {
        assertEquals("Section One-\nNext heading", TextCleaner.clean("Section One-\nNext heading"));
    }

    // ---- success paths ----

    @Test
    void romanianCedillaLettersBecomeCommaBelow() {
        assertEquals("și țară Ș Ț", TextCleaner.clean("şi ţară Ş Ţ"));
    }

    @Test
    void ligaturesSoftHyphensAndNonBreakingSpacesAreNormalized() {
        assertEquals("final flow office", TextCleaner.clean("ﬁnal ﬂow oﬃce"));
        assertEquals("cooperare", TextCleaner.clean("co­operare"));
        assertEquals("100 lei", TextCleaner.clean("100 lei"));
    }

    @Test
    void lineBreakHyphenIsDroppedButRealHyphensAreKept() {
        assertEquals("example", TextCleaner.clean("exam-\nple"));
        assertEquals("e-money", TextCleaner.clean("e-\nmoney"));
        assertEquals("https://exam-ple.com", TextCleaner.clean("https://exam-\nple.com"));
    }

    @Test
    void whitespaceAndBlankLinesAreCollapsed() {
        assertEquals("a b\n\nc", TextCleaner.clean("a \t  b\r\n\r\n\r\n\r\nc  "));
    }

    @Test
    void wideGapsAreCollapsedToSingleSpaces() {
        assertEquals("Comision 0,5% 10", TextCleaner.clean("Comision   0,5%    10"));
    }

    @Test
    void separatesConcatenatedUppercaseHeadingFromTitleCaseWord() {
        assertEquals("POLICY Effective", TextCleaner.clean("POLICYEffective"));
    }

    @Test
    void pluralAcronymsAreNotSplitLikeHeadings() {
        assertEquals("MFIs, NGOs and SMEs", TextCleaner.clean("MFIs, NGOs and SMEs"));
        assertEquals("INTRODUCTION The", TextCleaner.clean("INTRODUCTIONThe"));
    }

    @Test
    void bulletAloneOnItsLineJoinsItsText() {
        assertEquals("● What countries are priorities?", TextCleaner.clean("●\nWhat countries are priorities?"));
    }

    @Test
    void zeroWidthCharactersAreRemoved() {
        assertEquals("● Proceeds", TextCleaner.clean("●​ Proceeds"));
    }

    @Test
    void hyphenatedWordFollowsTheSpellingUsedElsewhere() {
        // the same word written whole elsewhere decides between "non-guaranteed" and "nonbank"
        assertEquals("non-guaranteed loans", TextCleaner.clean("non-\nguaranteed loans", "other non-guaranteed debt"));
        assertEquals("nonbank lenders", TextCleaner.clean("non-\nbank lenders", "a nonbank provider"));
        assertEquals("cash-out services", TextCleaner.clean("cash-\nout services", "cash-in/cash-out points"));
        // no evidence: default rule (three letters or more before the hyphen: it was a line-break hyphen)
        assertEquals("example", TextCleaner.clean("exam-\nple", "unrelated text"));
    }

    @Test
    void veryLongLineWithManyWideGapsIsCleanedQuickly() {
        // used to throw StackOverflowError; content from the Internet can contain such lines
        String line = "x" + "  a".repeat(20_000) + " b";
        String cleaned = assertTimeoutPreemptively(Duration.ofSeconds(2), () -> TextCleaner.clean(line));
        assertTrue(cleaned.startsWith("x a a"));
    }

    @Test
    void qualityDetectorsFlagBrokenText() {
        assertEquals(2, TextCleaner.garbledCount("a�b�"));
        assertEquals(0, TextCleaner.garbledCount(null));
        assertTrue(TextCleaner.hasControlChars("a\u0001b"));
        assertFalse(TextCleaner.hasControlChars("a\nb\tc"));
        assertTrue(TextCleaner.looksMojibake("Ã¢"));
        assertFalse(TextCleaner.looksMojibake("până în țară, ăâîșț"));
    }
}
