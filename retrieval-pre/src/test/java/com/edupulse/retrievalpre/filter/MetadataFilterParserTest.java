package com.edupulse.retrievalpre.filter;

import org.junit.jupiter.api.Test;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static com.edupulse.retrievalpre.filter.FilterField.DOC_ID;
import static com.edupulse.retrievalpre.filter.FilterField.IS_LATEST;
import static com.edupulse.retrievalpre.filter.FilterField.PAGE;
import static com.edupulse.retrievalpre.filter.FilterField.PAGE_END;
import static com.edupulse.retrievalpre.filter.FilterField.SOURCE_TYPE;
import static com.edupulse.retrievalpre.filter.FilterField.VERSION;
import static com.edupulse.retrievalpre.filter.FilterOperator.EQ;
import static com.edupulse.retrievalpre.filter.FilterOperator.GTE;
import static com.edupulse.retrievalpre.filter.FilterOperator.IN;
import static com.edupulse.retrievalpre.filter.FilterOperator.LT;
import static com.edupulse.retrievalpre.filter.FilterOperator.NIN;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class MetadataFilterParserTest {

    /** Query parameters in order; a value array gives a repeated parameter. */
    private static Map<String, List<String>> params(Object... nameValue) {
        Map<String, List<String>> params = new LinkedHashMap<>();
        for (int i = 0; i < nameValue.length; i += 2) {
            Object value = nameValue[i + 1];
            params.put((String) nameValue[i], value instanceof String[] many ? List.of(many) : List.of((String) value));
        }
        return params;
    }

    private static List<String> errorsOf(Object... nameValue) {
        return assertThrows(InvalidFilterException.class, () -> MetadataFilterParser.parse(params(nameValue))).errors();
    }

    // ---- null filter: standard flow ----

    @Test
    void noFilterParametersGiveNoFilter() {
        assertNull(MetadataFilterParser.parse(Map.of()));
        assertNull(MetadataFilterParser.parse(params("q", "deposit guarantee", "k", "5")));
        assertNull(MetadataFilterParser.parse(params("q", "fees", "match", "any")));
    }

    // ---- valid filters ----

    @Test
    void fieldWithoutSuffixMeansEquals() {
        assertEquals(MetadataFilter.all(FilterCondition.of(SOURCE_TYPE, EQ, "static")),
                MetadataFilterParser.parse(params("q", "fees", "source_type", "static")));
    }

    @Test
    void severalParametersAreCombinedWithAndByDefault() {
        MetadataFilter filter = MetadataFilterParser.parse(params(
                "source_type", "static", "page_gte", "3", "page_end_lt", "10"));
        assertEquals(MetadataFilter.all(
                FilterCondition.of(SOURCE_TYPE, EQ, "static"),
                FilterCondition.of(PAGE, GTE, 3),
                FilterCondition.of(PAGE_END, LT, 10)), filter);
    }

    @Test
    void matchAnyCombinesWithOr() {
        MetadataFilter filter = MetadataFilterParser.parse(params(
                "match", "any", "doc_id", "a.pdf", "source_type", "dynamic"));
        assertEquals(MetadataFilter.any(
                FilterCondition.of(DOC_ID, EQ, "a.pdf"),
                FilterCondition.of(SOURCE_TYPE, EQ, "dynamic")), filter);
        assertEquals(MetadataFilter.Match.ALL, MetadataFilterParser.parse(params("match", "ALL", "page", "1")).match());
    }

    @Test
    void listOperatorsSplitOnCommasAndConvertEveryValue() {
        assertEquals(MetadataFilter.all(
                        FilterCondition.of(DOC_ID, IN, "Credit Ratings and Bank Lending.pdf", "b.pdf"),
                        FilterCondition.of(PAGE, NIN, 1, 2)),
                MetadataFilterParser.parse(params(
                        "doc_id_in", "Credit Ratings and Bank Lending.pdf, b.pdf", "page_nin", "1,2")));
    }

    @Test
    void valuesAreTyped() {
        MetadataFilter filter = MetadataFilterParser.parse(params("version", "2", "is_latest", "false"));
        assertEquals(List.of(2), filter.conditions().get(0).values());
        assertEquals(List.of(false), filter.conditions().get(1).values());
        assertTrue(filter.selectsVersion());
    }

    @Test
    void explicitEqSuffixIsAccepted() {
        assertEquals(MetadataFilter.all(FilterCondition.of(IS_LATEST, EQ, true)),
                MetadataFilterParser.parse(params("is_latest_eq", "true")));
        assertEquals(MetadataFilter.all(FilterCondition.of(VERSION, EQ, 1)),
                MetadataFilterParser.parse(params("version", "1")));
    }

    @Test
    void suspiciousTextIsKeptAsAPlainValue() {
        // it is only ever compared as a string: see FilterExpressionMapperTest for how it reaches pgvector
        String hostile = "x\" || $.source_type == \"static";
        assertEquals(MetadataFilter.all(FilterCondition.of(DOC_ID, EQ, hostile)),
                MetadataFilterParser.parse(params("doc_id", hostile)));
    }

    // ---- invalid filters: 400 with every problem listed ----

    @Test
    void unknownFieldIsRejected() {
        assertEquals(List.of("unknown filter field 'author'"), errorsOf("author", "Smith"));
        // not whitelisted on purpose, although it is stored on every chunk
        assertEquals(List.of("unknown filter field 'checksum'"), errorsOf("checksum", "abc"));
        assertEquals(List.of("unknown filter field 'Page'"), errorsOf("Page", "1"));
    }

    @Test
    void unknownOperatorIsRejected() {
        List<String> errors = errorsOf("page_like", "3");
        assertEquals(1, errors.size());
        assertTrue(errors.get(0).startsWith("unknown operator 'like' in 'page_like'"), errors.get(0));
    }

    @Test
    void operatorNotAllowedForTheFieldTypeIsRejected() {
        List<String> errors = errorsOf("doc_id_gt", "a");
        assertTrue(errors.get(0).contains("not allowed on 'doc_id' (string); allowed: [eq, ne, in, nin]"), errors.get(0));
        assertTrue(errorsOf("is_latest_in", "true,false").get(0).contains("not allowed on 'is_latest'"));
    }

    @Test
    void valueOfTheWrongTypeIsRejected() {
        assertEquals(List.of("'page_gte' must be a whole number, got 'three'"), errorsOf("page_gte", "three"));
        assertEquals(List.of("'is_latest' must be true or false, got 'yes'"), errorsOf("is_latest", "yes"));
        assertEquals(List.of("'page_in' must be a whole number, got 'x'"), errorsOf("page_in", "1,x"));
        assertEquals(List.of("'source_type' must be one of [static, dynamic], got 'pdf'"), errorsOf("source_type", "pdf"));
    }

    @Test
    void emptyOverlongAndControlCharacterValuesAreRejected() {
        assertEquals(List.of("'doc_id' has an empty value"), errorsOf("doc_id", ""));
        assertEquals(List.of("'doc_id_in' has an empty value"), errorsOf("doc_id_in", "a.pdf,"));
        assertEquals(List.of("'doc_id' value is longer than 500 characters"), errorsOf("doc_id", "a".repeat(501)));
        assertEquals(List.of("'doc_id' value contains control characters"), errorsOf("doc_id", "a\u0000b"));
    }

    @Test
    void repeatedParameterIsRejectedWithAHint() {
        assertEquals(List.of("'doc_id' is given 2 times; give it once (for several values use doc_id_in=a,b)"),
                errorsOf("doc_id", new String[]{"a.pdf", "b.pdf"}));
    }

    @Test
    void invalidMatchIsRejected() {
        assertEquals(List.of("'match' must be 'all' (AND) or 'any' (OR), got 'xor'"), errorsOf("match", "xor", "page", "1"));
    }

    @Test
    void tooManyValuesOrConditionsAreRejected() {
        String many = String.join(",", java.util.Collections.nCopies(51, "1"));
        assertEquals(List.of("'page_in' has 51 values; at most 50 are allowed"), errorsOf("page_in", many));
    }

    @Test
    void everyProblemIsReportedAtOnce() {
        List<String> errors = errorsOf("author", "x", "page_gte", "three", "source_type", "static");
        assertEquals(2, errors.size());
    }

    @Test
    void whitelistDescriptionListsEveryFieldWithItsOperators() {
        @SuppressWarnings("unchecked")
        Map<String, Map<String, Object>> fields =
                (Map<String, Map<String, Object>>) MetadataFilterParser.describeWhitelist().get("valid_fields");
        assertEquals(FilterField.values().length, fields.size());
        assertEquals(List.of("eq", "ne", "gt", "gte", "lt", "lte", "in", "nin"), fields.get("page").get("operators"));
        assertEquals(List.of("static", "dynamic"), fields.get("source_type").get("values"));
    }
}
