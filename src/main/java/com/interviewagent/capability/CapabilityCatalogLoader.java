package com.interviewagent.capability;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.dataformat.yaml.YAMLFactory;

import java.io.IOException;
import java.io.InputStream;

public final class CapabilityCatalogLoader {
    private final ObjectMapper mapper = new ObjectMapper(new YAMLFactory());

    public CapabilityCatalog load(InputStream input) throws IOException {
        return mapper.readValue(input, CapabilityCatalog.class);
    }

    public CapabilityCatalog loadClasspath(String resourcePath) throws IOException {
        try (InputStream input = CapabilityCatalogLoader.class.getResourceAsStream(resourcePath)) {
            if (input == null) {
                throw new IOException("Capability catalog not found: " + resourcePath);
            }
            return load(input);
        }
    }
}
