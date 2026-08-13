package com.interviewagent.persistence;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import com.interviewagent.model.contract.v1.ContractEnvelope;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.List;

public final class PersistenceJsonCodec {
    private final ObjectMapper mapper;

    public PersistenceJsonCodec() {
        this.mapper = new ObjectMapper()
                .registerModule(new JavaTimeModule())
                .disable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS)
                .enable(SerializationFeature.ORDER_MAP_ENTRIES_BY_KEYS);
    }

    public String write(Object value) {
        try {
            return mapper.writeValueAsString(value);
        } catch (JsonProcessingException exception) {
            throw new IllegalArgumentException("cannot serialize persistent value", exception);
        }
    }

    public <T> T read(String json, Class<T> type) {
        try {
            return mapper.readValue(json, type);
        } catch (JsonProcessingException exception) {
            throw new StateIntegrityException("cannot deserialize persisted " + type.getSimpleName());
        }
    }

    public <T> List<T> readList(String json, Class<T> elementType) {
        try {
            return mapper.readValue(json, mapper.getTypeFactory().constructCollectionType(List.class, elementType));
        } catch (JsonProcessingException exception) {
            throw new StateIntegrityException("cannot deserialize persisted list of " + elementType.getSimpleName());
        }
    }

    public <T> ContractEnvelope<T> readEnvelope(String json, Class<T> resultType) {
        try {
            return mapper.readValue(json, mapper.getTypeFactory()
                    .constructParametricType(ContractEnvelope.class, resultType));
        } catch (JsonProcessingException exception) {
            throw new StateIntegrityException("cannot deserialize persisted contract envelope");
        }
    }

    public String hash(String value) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            return HexFormat.of().formatHex(digest.digest(value.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException exception) {
            throw new IllegalStateException("SHA-256 is unavailable", exception);
        }
    }

    public String fingerprint(Object value) {
        return hash(write(value));
    }
}
