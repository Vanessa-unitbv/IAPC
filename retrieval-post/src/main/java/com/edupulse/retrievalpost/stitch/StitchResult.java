package com.edupulse.retrievalpost.stitch;

import java.util.List;

/**
 * Output of {@link NeighborStitcher}.
 *
 * @param blocks      passages in the order of their best hit
 * @param tokensUsed  total tokens of all blocks; never above {@code tokenBudget}
 * @param skippedHits ranks of retrieved chunks left out because they did not fit in the budget
 * @param warnings    problems that did not stop stitching (for example neighbors that could not be read)
 */
public record StitchResult(List<ContextBlock> blocks, int tokensUsed, int tokenBudget,
                           List<Integer> skippedHits, List<String> warnings) {

    public StitchResult {
        blocks = List.copyOf(blocks);
        skippedHits = List.copyOf(skippedHits);
        warnings = List.copyOf(warnings);
    }
}
