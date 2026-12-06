package com.edupulse.retrievalpre.normalize;

import java.util.List;

/**
 * Result of {@link QueryNormalizer#normalize}: the text as the user sent it, the text that is searched, and the
 * names of the rules that changed it, in the order they ran.
 */
public record NormalizedQuery(String original, String normalized, List<String> appliedRules) {

    public NormalizedQuery {
        appliedRules = List.copyOf(appliedRules);
    }

    public boolean changed() {
        return !original.equals(normalized);
    }
}
