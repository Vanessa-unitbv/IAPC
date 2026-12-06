package com.edupulse.retrievalpre.search;

import com.edupulse.retrievalpre.config.RetrievalProperties;
import com.edupulse.retrievalpre.filter.FilterExpressionMapper;
import com.edupulse.retrievalpre.filter.MetadataFilter;
import org.springframework.ai.vectorstore.SearchRequest;
import org.springframework.ai.vectorstore.VectorStore;
import org.springframework.stereotype.Service;

import java.util.List;

/** Similarity search over vector_store, restricted by a validated metadata filter. */
@Service
public class SearchService {

    private final VectorStore vectorStore;
    private final RetrievalProperties props;

    public SearchService(VectorStore vectorStore, RetrievalProperties props) {
        this.vectorStore = vectorStore;
        this.props = props;
    }

    /**
     * @param filter validated filter, or {@code null} for the standard flow (latest version of every document)
     */
    public List<SearchHit> search(String query, int topK, MetadataFilter filter) {
        SearchRequest request = SearchRequest.builder()
                .query(query)
                .topK(topK)
                .similarityThreshold(props.getSimilarityThreshold())
                .filterExpression(FilterExpressionMapper.toExpression(filter))
                .build();
        return vectorStore.similaritySearch(request).stream()
                .map(d -> new SearchHit(d.getText(), d.getMetadata(), d.getScore()))
                .toList();
    }
}
