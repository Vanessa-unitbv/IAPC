package com.edupulse.retrievalpre.normalize;

/**
 * One step of query normalization. Every rule is idempotent: applying it to its own output changes nothing.
 * Rules hold their compiled patterns; nothing is compiled per request.
 */
public interface NormalizationRule {

    /** Short name, reported in the response and in the log when the rule changed the query. */
    String name();

    String apply(String query);
}
