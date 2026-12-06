package com.edupulse.retrievalpost.stitch;

import com.edupulse.ragcommon.ChunkMetadata;
import com.edupulse.ragcommon.chunking.TokenCounter;
import com.edupulse.retrievalpost.candidate.Candidate;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/**
 * Story 4, Task 2: neighbor stitching.
 *
 * <p>Each retrieved chunk is extended with the chunks just before and after it in the same document version
 * ({@code chunk_index} ± {@code window}), so the model sees the sentence that a chunk boundary cut in half. Consecutive
 * chunks are merged into one block and the overlap that the splitter repeats between them is removed
 * ({@link OverlapDedup}).
 *
 * <p>Rules:
 * <ul>
 *   <li>Stitching never crosses document boundaries: neighbors must have the same doc_id and version as the hit.</li>
 *   <li>The token budget is never exceeded. The retrieved chunks are placed first, best rank first; neighbors are
 *       added afterwards, again best hit first, only while they fit. A hit that does not fit is left out and
 *       reported in {@link StitchResult#skippedHits()}.</li>
 *   <li>The first chunk has no previous neighbor and the last one no next neighbor; a single-chunk document is
 *       returned as it is.</li>
 *   <li>If the neighbors of a hit cannot be read, the hit is still returned on its own and a warning is added.</li>
 * </ul>
 */
public class NeighborStitcher {

    private static final Logger log = LoggerFactory.getLogger(NeighborStitcher.class);

    private final ChunkSource source;
    private final TokenCounter counter;
    private final int window;
    private final int minOverlapChars;

    /**
     * @param window          neighbors on each side of a hit (0 disables stitching)
     * @param minOverlapChars shortest repeated text treated as overlap (see {@link OverlapDedup})
     */
    public NeighborStitcher(ChunkSource source, TokenCounter counter, int window, int minOverlapChars) {
        if (window < 0) {
            throw new IllegalArgumentException("window must be >= 0");
        }
        if (minOverlapChars < 1) {
            throw new IllegalArgumentException("minOverlapChars must be >= 1");
        }
        this.source = source;
        this.counter = counter;
        this.window = window;
        this.minOverlapChars = minOverlapChars;
    }

    /**
     * @param hits        the retrieved chunks, best first (after reranking); rank = position + 1
     * @param tokenBudget maximum total tokens of all returned blocks
     */
    public StitchResult stitch(List<Candidate> hits, int tokenBudget) {
        if (tokenBudget < 1) {
            throw new IllegalArgumentException("tokenBudget must be >= 1");
        }
        Layout layout = new Layout();
        List<Integer> skipped = new ArrayList<>();
        List<String> warnings = new ArrayList<>();

        // 1. the retrieved chunks themselves, best first
        for (int i = 0; i < hits.size(); i++) {
            Candidate hit = hits.get(i);
            int rank = i + 1;
            DocKey key = keyOf(hit, rank);
            int index = Math.max(hit.chunkIndex(), 0);
            Piece already = layout.get(key, index);
            if (already != null) {
                already.hitRanks.add(rank); // the same chunk retrieved twice
                continue;
            }
            Piece piece = new Piece(index, hit.text(), hit.fields());
            piece.hitRanks.add(rank);
            if (!layout.tryAdd(key, piece, tokenBudget)) {
                skipped.add(rank);
                log.info("Hit #{} ({} chunk {}) left out: it does not fit in the token budget of {}",
                        rank, hit.docId(), hit.chunkIndex(), tokenBudget);
            }
        }

        // 2. their neighbors, best hit first, while the budget allows
        if (window > 0) {
            for (int i = 0; i < hits.size(); i++) {
                Candidate hit = hits.get(i);
                DocKey key = keyOf(hit, i + 1);
                if (key.isolated() || layout.get(key, hit.chunkIndex()) == null) {
                    continue; // no chunk_index, or the hit itself did not fit
                }
                Map<Integer, StoredChunk> around = neighbors(hit, warnings);
                for (int d = 1; d <= window; d++) {
                    for (int index : new int[] {hit.chunkIndex() - d, hit.chunkIndex() + d}) {
                        StoredChunk neighbor = around.get(index);
                        if (neighbor != null && layout.get(key, index) == null) {
                            layout.tryAdd(key, new Piece(index, neighbor.text(), neighbor.fields()), tokenBudget);
                        }
                    }
                }
            }
        }

        List<ContextBlock> blocks = layout.blocks();
        int used = blocks.stream().mapToInt(ContextBlock::tokens).sum();
        return new StitchResult(blocks, used, tokenBudget, skipped, warnings);
    }

    /** Neighbors of a hit, by chunk_index; only chunks of the same document and version are kept. */
    private Map<Integer, StoredChunk> neighbors(Candidate hit, List<String> warnings) {
        Map<Integer, StoredChunk> byIndex = new HashMap<>();
        try {
            List<StoredChunk> chunks = source.chunks(hit.docId(), hit.version(),
                    Math.max(0, hit.chunkIndex() - window), hit.chunkIndex() + window);
            for (StoredChunk c : chunks) {
                if (hit.docId().equals(c.docId()) && hit.version() == c.version()) {
                    byIndex.put(c.chunkIndex(), c);
                }
            }
        } catch (RuntimeException e) {
            String warning = "Neighbors of " + hit.docId() + " chunk " + hit.chunkIndex()
                    + " could not be read; the chunk is returned without them (" + e.getMessage() + ")";
            log.warn(warning);
            warnings.add(warning);
        }
        return byIndex;
    }

    /** Hits without a chunk_index cannot have neighbors: each one gets a key of its own. */
    private static DocKey keyOf(Candidate hit, int rank) {
        return new DocKey(hit.docId(), hit.version(), hit.chunkIndex() < 0 ? rank : 0);
    }

    // ---- internal state ----

    /** One document version; {@code isolatedRank > 0} marks a hit without chunk_index. */
    private record DocKey(String docId, int version, int isolatedRank) {
        boolean isolated() {
            return isolatedRank > 0;
        }
    }

    private static final class Piece {
        final int index;
        final String text;
        final Map<String, Object> fields;
        final List<Integer> hitRanks = new ArrayList<>();

        Piece(int index, String text, Map<String, Object> fields) {
            this.index = index;
            this.text = text;
            this.fields = fields;
        }
    }

    /** The chunks chosen so far, per document version, with the tokens their blocks take. */
    private final class Layout {
        private final Map<DocKey, TreeMap<Integer, Piece>> pieces = new HashMap<>();
        private final Map<DocKey, Integer> tokens = new HashMap<>();
        private int total;

        Piece get(DocKey key, int index) {
            TreeMap<Integer, Piece> doc = pieces.get(key);
            return doc == null ? null : doc.get(index);
        }

        /** Adds the piece if the budget still holds afterwards (overlap removal included); otherwise changes nothing. */
        boolean tryAdd(DocKey key, Piece piece, int budget) {
            TreeMap<Integer, Piece> doc = pieces.computeIfAbsent(key, k -> new TreeMap<>());
            doc.put(piece.index, piece);
            int before = tokens.getOrDefault(key, 0);
            int after = blocksOf(key, doc).stream().mapToInt(ContextBlock::tokens).sum();
            if (total - before + after > budget) {
                doc.remove(piece.index);
                if (doc.isEmpty()) {
                    pieces.remove(key);
                }
                return false;
            }
            tokens.put(key, after);
            total = total - before + after;
            return true;
        }

        List<ContextBlock> blocks() {
            List<ContextBlock> all = new ArrayList<>();
            pieces.forEach((key, doc) -> all.addAll(blocksOf(key, doc)));
            all.sort(Comparator.comparingInt(ContextBlock::bestRank));
            return all;
        }

        /** Runs of consecutive chunk_index values become one block each. */
        private List<ContextBlock> blocksOf(DocKey key, TreeMap<Integer, Piece> doc) {
            List<ContextBlock> blocks = new ArrayList<>();
            List<Piece> run = new ArrayList<>();
            for (Piece p : doc.values()) {
                if (!run.isEmpty() && p.index != run.get(run.size() - 1).index + 1) {
                    blocks.add(toBlock(key, run));
                    run = new ArrayList<>();
                }
                run.add(p);
            }
            if (!run.isEmpty()) {
                blocks.add(toBlock(key, run));
            }
            return blocks;
        }

        private ContextBlock toBlock(DocKey key, List<Piece> run) {
            String text = run.get(0).text;
            for (int i = 1; i < run.size(); i++) {
                text = OverlapDedup.join(text, run.get(i).text, minOverlapChars);
            }
            Integer pageStart = null;
            Integer pageEnd = null;
            List<Integer> ranks = new ArrayList<>();
            for (Piece p : run) {
                Integer page = intField(p.fields, ChunkMetadata.PAGE);
                Integer last = intField(p.fields, ChunkMetadata.PAGE_END);
                if (last == null) {
                    last = page;
                }
                if (page != null && (pageStart == null || page < pageStart)) {
                    pageStart = page;
                }
                if (last != null && (pageEnd == null || last > pageEnd)) {
                    pageEnd = last;
                }
                ranks.addAll(p.hitRanks);
            }
            ranks.sort(Comparator.naturalOrder());
            int from = key.isolated() ? -1 : run.get(0).index;
            int to = key.isolated() ? -1 : run.get(run.size() - 1).index;
            return new ContextBlock(key.docId(), key.version(),
                    firstString(run, ChunkMetadata.SOURCE), firstString(run, ChunkMetadata.SOURCE_TYPE),
                    firstString(run, ChunkMetadata.TITLE),
                    from, to, pageStart, pageEnd, ranks, counter.count(text), text);
        }
    }

    private static String firstString(List<Piece> run, String key) {
        for (Piece p : run) {
            Object value = p.fields.get(key);
            if (value != null && !value.toString().isBlank()) {
                return value.toString();
            }
        }
        return null;
    }

    private static Integer intField(Map<String, Object> fields, String key) {
        Object value = fields.get(key);
        if (value instanceof Number n) {
            return n.intValue();
        }
        if (value instanceof String s && !s.isBlank()) {
            try {
                return Integer.parseInt(s.strip());
            } catch (NumberFormatException e) {
                return null;
            }
        }
        return null;
    }
}
