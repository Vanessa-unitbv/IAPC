package com.edupulse.retrievalpre.search;

import java.util.Map;

/** One chunk returned by a search, with its similarity score (0..1). */
public record SearchHit(String text, Map<String, Object> metadata, Double score) {
}
