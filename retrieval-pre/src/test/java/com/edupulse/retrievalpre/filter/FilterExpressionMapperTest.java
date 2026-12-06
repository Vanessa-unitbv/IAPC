package com.edupulse.retrievalpre.filter;

import org.junit.jupiter.api.Test;
import org.springframework.ai.vectorstore.filter.FilterExpressionBuilder;
import org.springframework.ai.vectorstore.pgvector.PgVectorFilterExpressionConverter;

import static com.edupulse.retrievalpre.filter.FilterField.DOC_ID;
import static com.edupulse.retrievalpre.filter.FilterField.PAGE;
import static com.edupulse.retrievalpre.filter.FilterField.SOURCE_TYPE;
import static com.edupulse.retrievalpre.filter.FilterField.VERSION;
import static com.edupulse.retrievalpre.filter.FilterOperator.EQ;
import static com.edupulse.retrievalpre.filter.FilterOperator.GTE;
import static com.edupulse.retrievalpre.filter.FilterOperator.IN;
import static org.junit.jupiter.api.Assertions.assertEquals;

class FilterExpressionMapperTest {

    private final FilterExpressionBuilder b = new FilterExpressionBuilder();

    /** What PgVectorStore actually puts in its WHERE clause. */
    private static String pgvector(MetadataFilter filter) {
        return new PgVectorFilterExpressionConverter().convertExpression(FilterExpressionMapper.toExpression(filter));
    }

    @Test
    void nullFilterSearchesOnlyTheLatestVersion() {
        assertEquals(b.eq("is_latest", true).build(), FilterExpressionMapper.toExpression(null));
        assertEquals("is_latest == true", FilterExpressionMapper.describe(null));
    }

    @Test
    void conditionsAreCombinedWithAndThenRestrictedToTheLatestVersion() {
        MetadataFilter filter = MetadataFilter.all(
                FilterCondition.of(SOURCE_TYPE, EQ, "static"),
                FilterCondition.of(PAGE, GTE, 3));
        assertEquals(b.and(b.group(b.and(b.eq("source_type", "static"), b.gte("page", 3))), b.eq("is_latest", true)).build(),
                FilterExpressionMapper.toExpression(filter));
        assertEquals("metadata::jsonb @@ '($.\"source_type\" == \"static\" && $.\"page\" >= 3) && $.\"is_latest\" == true'::jsonpath",
                pgvector(filter));
        assertEquals("(source_type == 'static' AND page >= 3) AND is_latest == true", FilterExpressionMapper.describe(filter));
    }

    @Test
    void matchAnyIsGroupedSoTheVersionRuleAppliesToEveryBranch() {
        MetadataFilter filter = MetadataFilter.any(
                FilterCondition.of(DOC_ID, EQ, "a.pdf"),
                FilterCondition.of(SOURCE_TYPE, EQ, "dynamic"));
        assertEquals("metadata::jsonb @@ '($.\"doc_id\" == \"a.pdf\" || $.\"source_type\" == \"dynamic\") && $.\"is_latest\" == true'::jsonpath",
                pgvector(filter));
        assertEquals("(doc_id == 'a.pdf' OR source_type == 'dynamic') AND is_latest == true",
                FilterExpressionMapper.describe(filter));
    }

    @Test
    void inListBecomesAnyOfTheValues() {
        MetadataFilter filter = MetadataFilter.all(FilterCondition.of(DOC_ID, IN, "a.pdf", "b.pdf"));
        assertEquals("metadata::jsonb @@ '(($.\"doc_id\" == \"a.pdf\" || $.\"doc_id\" == \"b.pdf\")) && $.\"is_latest\" == true'::jsonpath",
                pgvector(filter));
        assertEquals("doc_id IN ['a.pdf', 'b.pdf'] AND is_latest == true", FilterExpressionMapper.describe(filter));
    }

    @Test
    void explicitVersionReplacesTheLatestVersionRule() {
        MetadataFilter filter = MetadataFilter.all(
                FilterCondition.of(DOC_ID, EQ, "a.pdf"),
                FilterCondition.of(VERSION, EQ, 1));
        assertEquals(b.and(b.eq("doc_id", "a.pdf"), b.eq("version", 1)).build(), FilterExpressionMapper.toExpression(filter));
        assertEquals("doc_id == 'a.pdf' AND version == 1", FilterExpressionMapper.describe(filter));
    }

    @Test
    void numbersStayNumbersAndStringsStayQuoted() {
        // page is compared as a number, not as the text "3"
        assertEquals("metadata::jsonb @@ '($.\"page\" >= 3) && $.\"is_latest\" == true'::jsonpath",
                pgvector(MetadataFilter.all(FilterCondition.of(PAGE, GTE, 3))));
    }

    @Test
    void hostileValuesStayInsideTheirStringLiteral() {
        // a double quote cannot close the jsonpath string ...
        assertEquals("metadata::jsonb @@ '($.\"doc_id\" == \"x\\\" || $.source_type == \\\"static\") && $.\"is_latest\" == true'::jsonpath",
                pgvector(MetadataFilter.all(FilterCondition.of(DOC_ID, EQ, "x\" || $.source_type == \"static"))));
        // ... and a single quote cannot close the SQL string
        assertEquals("metadata::jsonb @@ '($.\"doc_id\" == \"''; DROP TABLE vector_store; --\") && $.\"is_latest\" == true'::jsonpath",
                pgvector(MetadataFilter.all(FilterCondition.of(DOC_ID, EQ, "'; DROP TABLE vector_store; --"))));
    }
}
