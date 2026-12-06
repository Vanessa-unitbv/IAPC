package com.edupulse.retrievalpost.candidate;

import org.junit.jupiter.api.Test;

import java.net.URI;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class RetrievalPreClientTest {

    @Test
    void theQueryIsEncodedAndTheFiltersArePassedOn() {
        Map<String, List<String>> filters = new LinkedHashMap<>();
        filters.put("source_type", List.of("static"));
        filters.put("doc_id_in", List.of("a.pdf,b.pdf"));

        URI uri = RetrievalPreClient.searchUri("http://retrieval-pre", "plafon garantare + dobândă?", 20, filters);

        assertEquals("retrieval-pre", uri.getHost());
        assertEquals("/retrieval/search", uri.getPath());
        String query = uri.getRawQuery();
        assertTrue(query.startsWith("q=plafon%20garantare%20%2B%20dob%C3%A2nd%C4%83"), query);
        assertTrue(query.contains("&k=20"), query);
        assertTrue(query.contains("&source_type=static"), query);
        assertTrue(query.contains("&doc_id_in=a.pdf%2Cb.pdf") || query.contains("&doc_id_in=a.pdf,b.pdf"), query);
    }

    @Test
    void theResultsArrayIsParsed() {
        List<Candidate> candidates = RetrievalPreClient.parse(Map.of("results", List.of(
                Map.of("doc_id", "a.pdf", "version", 1, "chunk_index", 0, "score", 0.7, "text", "x"))));

        assertEquals(1, candidates.size());
        assertEquals("a.pdf", candidates.get(0).docId());
    }

    @Test
    void anAnswerWithoutResultsIsAnUpstreamError() {
        UpstreamException e = assertThrows(UpstreamException.class, () -> RetrievalPreClient.parse(Map.of("x", 1)));
        assertEquals(false, e.isClientError());
    }
}
