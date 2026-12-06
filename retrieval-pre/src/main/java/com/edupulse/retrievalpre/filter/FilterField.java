package com.edupulse.retrievalpre.filter;

import com.edupulse.ragcommon.ChunkMetadata;

import java.util.Arrays;
import java.util.EnumSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;

import static com.edupulse.retrievalpre.filter.FilterOperator.EQ;
import static com.edupulse.retrievalpre.filter.FilterOperator.GT;
import static com.edupulse.retrievalpre.filter.FilterOperator.GTE;
import static com.edupulse.retrievalpre.filter.FilterOperator.IN;
import static com.edupulse.retrievalpre.filter.FilterOperator.LT;
import static com.edupulse.retrievalpre.filter.FilterOperator.LTE;
import static com.edupulse.retrievalpre.filter.FilterOperator.NE;
import static com.edupulse.retrievalpre.filter.FilterOperator.NIN;

/**
 * The whitelist: the only metadata fields a request may filter on, with the type of their value. The type decides
 * which operators are allowed and how the value is converted. Ingestion bookkeeping (checksum, fingerprint, ...)
 * is deliberately not filterable.
 */
public enum FilterField {
    DOC_ID(ChunkMetadata.DOC_ID, ValueType.STRING),
    SOURCE(ChunkMetadata.SOURCE, ValueType.STRING),
    SOURCE_TYPE(ChunkMetadata.SOURCE_TYPE, ValueType.STRING,
            List.of(ChunkMetadata.SOURCE_TYPE_STATIC, ChunkMetadata.SOURCE_TYPE_DYNAMIC)),
    SOURCE_URL(ChunkMetadata.SOURCE_URL, ValueType.STRING),
    TITLE(ChunkMetadata.TITLE, ValueType.STRING),
    PAGE(ChunkMetadata.PAGE, ValueType.INTEGER),
    PAGE_END(ChunkMetadata.PAGE_END, ValueType.INTEGER),
    CHUNK_INDEX(ChunkMetadata.CHUNK_INDEX, ValueType.INTEGER),
    VERSION(ChunkMetadata.VERSION, ValueType.INTEGER),
    IS_LATEST(ChunkMetadata.IS_LATEST, ValueType.BOOLEAN),
    EMBEDDING_MODEL(ChunkMetadata.EMBEDDING_MODEL, ValueType.STRING);

    /** Type of a field's value, with the operators that make sense for it. */
    public enum ValueType {
        STRING(EnumSet.of(EQ, NE, IN, NIN)),
        INTEGER(EnumSet.of(EQ, NE, GT, GTE, LT, LTE, IN, NIN)),
        BOOLEAN(EnumSet.of(EQ, NE));

        private final Set<FilterOperator> operators;

        ValueType(Set<FilterOperator> operators) {
            this.operators = operators;
        }

        public Set<FilterOperator> operators() {
            return operators;
        }
    }

    private final String key;
    private final ValueType type;
    /** Allowed values, or empty when any value of the right type is accepted. */
    private final List<String> allowedValues;

    FilterField(String key, ValueType type) {
        this(key, type, List.of());
    }

    FilterField(String key, ValueType type, List<String> allowedValues) {
        this.key = key;
        this.type = type;
        this.allowedValues = allowedValues;
    }

    /** The metadata key, which is also the name used in the URL. */
    public String key() {
        return key;
    }

    public ValueType type() {
        return type;
    }

    public List<String> allowedValues() {
        return allowedValues;
    }

    public boolean allows(FilterOperator operator) {
        return type.operators().contains(operator);
    }

    public static Optional<FilterField> fromKey(String key) {
        return Arrays.stream(values()).filter(f -> f.key.equals(key)).findFirst();
    }
}
