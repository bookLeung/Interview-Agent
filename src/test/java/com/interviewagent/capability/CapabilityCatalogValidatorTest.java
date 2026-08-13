package com.interviewagent.capability;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class CapabilityCatalogValidatorTest {
    private final CapabilityCatalogValidator validator = new CapabilityCatalogValidator();
    private CapabilityCatalog catalog;

    @BeforeEach
    void loadCatalog() throws Exception {
        catalog = new CapabilityCatalogLoader().loadClasspath("/capabilities/java-backend-campus-v1.yaml");
    }

    @Test
    void capabilityTreeV1IsValid() {
        assertThat(validator.validate(catalog)).isEmpty();
    }

    @Test
    void rejectsDuplicateIds() {
        List<CapabilityCatalog.CapabilityNode> nodes = new ArrayList<>(catalog.nodes());
        nodes.add(catalog.nodes().get(1));

        assertThat(validator.validate(new CapabilityCatalog(catalog.catalogVersion(), catalog.scope(), nodes)))
                .anyMatch(message -> message.contains("duplicate capability id"));
    }

    @Test
    void rejectsIllegalParent() {
        List<CapabilityCatalog.CapabilityNode> nodes = new ArrayList<>(catalog.nodes());
        CapabilityCatalog.CapabilityNode original = nodes.get(1);
        nodes.set(1, new CapabilityCatalog.CapabilityNode(original.id(), "missing.parent", original.name(),
                original.description(), original.allowedDifficulties(), original.tags()));

        assertThat(validator.validate(new CapabilityCatalog(catalog.catalogVersion(), catalog.scope(), nodes)))
                .anyMatch(message -> message.contains("unknown parent"));
    }

    @Test
    void rejectsOutOfCatalogReference() {
        assertThat(validator.validateReferences(catalog, List.of("java.language", "frontend.react")))
                .containsExactly("unknown capability reference: frontend.react");
    }
}
