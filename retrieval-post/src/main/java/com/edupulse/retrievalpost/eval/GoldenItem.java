package com.edupulse.retrievalpost.eval;

import com.edupulse.retrievalpost.candidate.Candidate;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Pattern;

/**
 * One question of the golden set (src/main/resources/eval/golden-set.json) and the chunks that answer it.
 *
 * <p>A retrieved chunk is relevant when its doc_id is one of the expected documents and its text contains at least
 * one of that document's phrases (case and spacing ignored). An empty phrase list accepts any chunk of the document.
 */
public record GoldenItem(String id, String question, List<Relevant> relevant) {

    private static final Pattern SPACES = Pattern.compile("[\\s\\u00A0]+");

    /** An expected document and the phrases that identify the answering passage in it. */
    public record Relevant(String docId, List<String> contains) {

        public Relevant {
            if (docId == null || docId.isBlank()) {
                throw new IllegalArgumentException("relevant.doc_id is required");
            }
            contains = contains == null ? List.of() : List.copyOf(contains);
        }

        boolean matches(Candidate candidate) {
            if (!docId.equals(candidate.docId())) {
                return false;
            }
            if (contains.isEmpty()) {
                return true;
            }
            String text = normalize(candidate.text());
            return contains.stream().anyMatch(p -> text.contains(normalize(p)));
        }
    }

    public GoldenItem {
        if (id == null || id.isBlank() || question == null || question.isBlank()) {
            throw new IllegalArgumentException("Every golden item needs an id and a question");
        }
        if (relevant == null || relevant.isEmpty()) {
            throw new IllegalArgumentException("Golden item " + id + " needs at least one relevant document");
        }
        relevant = List.copyOf(relevant);
    }

    public boolean isRelevant(Candidate candidate) {
        return relevant.stream().anyMatch(r -> r.matches(candidate));
    }

    /** 1-based position of the first relevant chunk among the first {@code limit}, or {@code null}. */
    public Integer firstRelevantRank(List<Candidate> ranked, int limit) {
        for (int i = 0; i < Math.min(limit, ranked.size()); i++) {
            if (isRelevant(ranked.get(i))) {
                return i + 1;
            }
        }
        return null;
    }

    /** Builds an item from the parsed JSON: {"id", "question", "relevant": [{"doc_id", "contains": [...]}]}. */
    @SuppressWarnings("unchecked")
    public static GoldenItem fromJson(Map<String, Object> json) {
        Object id = json.get("id");
        Object question = json.get("question");
        List<Relevant> relevant = new ArrayList<>();
        if (json.get("relevant") instanceof List<?> list) {
            for (Object entry : list) {
                if (!(entry instanceof Map<?, ?> map)) {
                    throw new IllegalArgumentException("Golden item " + id + ": every relevant entry must be an object");
                }
                Object docId = map.get("doc_id");
                List<String> phrases = new ArrayList<>();
                if (map.get("contains") instanceof List<?> contains) {
                    for (Object phrase : contains) {
                        phrases.add(String.valueOf(phrase));
                    }
                }
                relevant.add(new Relevant(docId == null ? null : docId.toString(), phrases));
            }
        }
        return new GoldenItem(id == null ? null : id.toString(), question == null ? null : question.toString(),
                relevant);
    }

    static String normalize(String text) {
        return text == null ? "" : SPACES.matcher(text).replaceAll(" ").strip().toLowerCase(Locale.ROOT);
    }
}
