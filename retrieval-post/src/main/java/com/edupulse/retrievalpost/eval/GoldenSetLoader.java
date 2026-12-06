package com.edupulse.retrievalpost.eval;

import com.edupulse.retrievalpost.config.PipelineProperties;
import org.springframework.core.io.Resource;
import org.springframework.core.io.ResourceLoader;
import org.springframework.stereotype.Component;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.json.JsonMapper;

import java.io.IOException;
import java.io.InputStream;
import java.util.List;
import java.util.Map;

/** Reads the golden set (a JSON array of {@link GoldenItem}) from {@code app.pipeline.golden-set}. */
@Component
public class GoldenSetLoader {

    private static final JsonMapper JSON = JsonMapper.builder().build();

    private final ResourceLoader resourceLoader;
    private final PipelineProperties props;

    public GoldenSetLoader(ResourceLoader resourceLoader, PipelineProperties props) {
        this.resourceLoader = resourceLoader;
        this.props = props;
    }

    public List<GoldenItem> load() {
        Resource resource = resourceLoader.getResource(props.getGoldenSet());
        try (InputStream in = resource.getInputStream()) {
            List<Map<String, Object>> items = JSON.readValue(in, new TypeReference<List<Map<String, Object>>>() {
            });
            return items.stream().map(GoldenItem::fromJson).toList();
        } catch (IOException e) {
            throw new IllegalStateException("Cannot read the golden set " + props.getGoldenSet(), e);
        }
    }
}
