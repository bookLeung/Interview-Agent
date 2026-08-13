package com.interviewagent.model.contract;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.networknt.schema.JsonSchema;
import com.networknt.schema.JsonSchemaFactory;
import com.networknt.schema.SpecVersion;
import com.networknt.schema.ValidationMessage;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Set;

public final class JsonContractSchemaValidator {
    private final ObjectMapper mapper = new ObjectMapper();
    private final JsonSchemaFactory schemaFactory = JsonSchemaFactory.getInstance(SpecVersion.VersionFlag.V202012);

    public List<String> validate(Path schemaPath, Path payloadPath) throws IOException {
        try (InputStream payload = Files.newInputStream(payloadPath)) {
            return validate(schemaPath, mapper.readTree(payload));
        }
    }

    public List<String> validate(Path schemaPath, JsonNode payload) throws IOException {
        try (InputStream schemaInput = Files.newInputStream(schemaPath)) {
            return validate(schemaInput, payload);
        }
    }

    public List<String> validateResource(String resourceName, JsonNode payload) throws IOException {
        try (InputStream schemaInput = JsonContractSchemaValidator.class.getClassLoader()
                .getResourceAsStream(resourceName)) {
            if (schemaInput == null) {
                throw new IOException("contract schema resource not found: " + resourceName);
            }
            return validate(schemaInput, payload);
        }
    }

    private List<String> validate(InputStream schemaInput, JsonNode payload) {
        JsonSchema schema = schemaFactory.getSchema(schemaInput);
        Set<ValidationMessage> messages = schema.validate(payload);
        return messages.stream().map(ValidationMessage::getMessage).sorted().toList();
    }
}
