package com.edupulse.retrievalpost.config;

import com.edupulse.ragcommon.chunking.JTokkitTokenCounter;
import com.edupulse.retrievalpost.candidate.CandidateSource;
import com.edupulse.retrievalpost.candidate.RetrievalPreClient;
import com.edupulse.retrievalpost.candidate.UpstreamException;
import com.edupulse.retrievalpost.eval.RerankEvaluator;
import com.edupulse.retrievalpost.pipeline.PostRetrievalPipeline;
import com.edupulse.retrievalpost.rerank.PassageSelector;
import com.edupulse.retrievalpost.rerank.RerankStep;
import com.edupulse.retrievalpost.rerank.TeiReranker;
import com.edupulse.retrievalpost.stitch.JdbcChunkSource;
import com.edupulse.retrievalpost.stitch.NeighborStitcher;
import org.springframework.cloud.client.ServiceInstance;
import org.springframework.cloud.client.discovery.DiscoveryClient;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.http.MediaType;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.web.client.RestClient;

import java.net.http.HttpClient;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ThreadLocalRandom;
import java.util.function.Supplier;

/** Wires the Story 4 pipeline; the logic itself is in plain classes that the unit tests use directly. */
@Configuration
public class PostRetrievalConfig {

    private static final ParameterizedTypeReference<List<Map<String, Object>>> JSON_ARRAY =
            new ParameterizedTypeReference<>() {
            };
    private static final ParameterizedTypeReference<Map<String, Object>> JSON_OBJECT =
            new ParameterizedTypeReference<>() {
            };

    /**
     * retrieval-pre is looked up in Eureka on every call (the Eureka client caches the registry, so this is cheap),
     * unless app.pipeline.retrieval-pre-url gives a fixed address.
     */
    @Bean
    CandidateSource candidateSource(DiscoveryClient discovery, PipelineProperties props) {
        RestClient client = RestClient.builder()
                .requestFactory(requestFactory(props.getRetrievalPreTimeoutSeconds()))
                .build();
        Supplier<String> baseUrl = () -> {
            if (props.getRetrievalPreUrl() != null && !props.getRetrievalPreUrl().isBlank()) {
                return props.getRetrievalPreUrl();
            }
            List<ServiceInstance> instances = discovery.getInstances(props.getRetrievalPreServiceId());
            if (instances.isEmpty()) {
                throw new UpstreamException(props.getRetrievalPreServiceId()
                        + " is not registered in Eureka (yet); wait until it is healthy", false, null);
            }
            return instances.get(ThreadLocalRandom.current().nextInt(instances.size())).getUri().toString();
        };
        return new RetrievalPreClient(client, baseUrl);
    }

    /** The reranker container is not registered in Eureka: it is called at its fixed URL. */
    @Bean
    TeiReranker teiReranker(RerankProperties props) {
        RestClient client = RestClient.builder()
                .baseUrl(props.getUrl())
                .requestFactory(requestFactory(props.getTimeoutSeconds()))
                .build();

        TeiReranker.Transport transport = new TeiReranker.Transport() {
            @Override
            public List<Map<String, Object>> rerank(Map<String, Object> body) {
                return client.post().uri("/rerank").contentType(MediaType.APPLICATION_JSON).body(body)
                        .retrieve().body(JSON_ARRAY);
            }

            @Override
            public Map<String, Object> info() {
                return client.get().uri("/info").retrieve().body(JSON_OBJECT);
            }
        };
        return new TeiReranker(transport, props.getBatchSize(), props.getModel(), props.getRevision(),
                new PassageSelector(props.getMaxPassageChars()));
    }

    /** HTTP/1.1 with a connect and a read timeout, so a hanging service cannot block a request forever. */
    private static JdkClientHttpRequestFactory requestFactory(int readTimeoutSeconds) {
        HttpClient http = HttpClient.newBuilder()
                .version(HttpClient.Version.HTTP_1_1)
                .connectTimeout(Duration.ofSeconds(5))
                .build();
        JdkClientHttpRequestFactory factory = new JdkClientHttpRequestFactory(http);
        factory.setReadTimeout(Duration.ofSeconds(readTimeoutSeconds));
        return factory;
    }

    @Bean
    RerankStep rerankStep(TeiReranker teiReranker, RerankProperties props) {
        return new RerankStep(teiReranker, props.isEnabled());
    }

    @Bean
    NeighborStitcher neighborStitcher(JdbcTemplate jdbcTemplate, StitchProperties props) {
        return new NeighborStitcher(new JdbcChunkSource(jdbcTemplate), new JTokkitTokenCounter(),
                props.getWindow(), props.getMinOverlapChars());
    }

    @Bean
    PostRetrievalPipeline postRetrievalPipeline(CandidateSource candidateSource, RerankStep rerankStep,
                                                NeighborStitcher neighborStitcher) {
        return new PostRetrievalPipeline(candidateSource, rerankStep, neighborStitcher);
    }

    @Bean
    RerankEvaluator rerankEvaluator(CandidateSource candidateSource, RerankStep rerankStep) {
        return new RerankEvaluator(candidateSource, rerankStep);
    }
}
