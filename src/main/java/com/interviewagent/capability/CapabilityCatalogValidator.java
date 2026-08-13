package com.interviewagent.capability;

import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

public final class CapabilityCatalogValidator {
    public static final String REQUIRED_SCOPE = "JAVA_BACKEND_CAMPUS";

    public List<String> validate(CapabilityCatalog catalog) {
        List<String> errors = new ArrayList<>();
        if (catalog == null) {
            return List.of("catalog is required");
        }
        if (catalog.catalogVersion() == null || !catalog.catalogVersion().matches("^[1-9][0-9]*\\.[0-9]+$")) {
            errors.add("catalogVersion must use major.minor format");
        }
        if (!REQUIRED_SCOPE.equals(catalog.scope())) {
            errors.add("scope must be " + REQUIRED_SCOPE);
        }
        if (catalog.nodes() == null || catalog.nodes().isEmpty()) {
            errors.add("nodes must not be empty");
            return errors;
        }

        Map<String, CapabilityCatalog.CapabilityNode> nodesById = new HashMap<>();
        Set<String> duplicates = new HashSet<>();
        for (CapabilityCatalog.CapabilityNode node : catalog.nodes()) {
            if (node.id() == null || !node.id().matches("^[a-z][a-z0-9]*(?:\\.[a-z0-9]+)*$")) {
                errors.add("invalid capability id: " + node.id());
                continue;
            }
            if (nodesById.putIfAbsent(node.id(), node) != null) {
                duplicates.add(node.id());
            }
            if (node.name() == null || node.name().isBlank() || node.name().length() > 80) {
                errors.add("invalid name for capability: " + node.id());
            }
            if (node.description() == null || node.description().isBlank() || node.description().length() > 300) {
                errors.add("invalid description for capability: " + node.id());
            }
            if (node.allowedDifficulties() == null || node.allowedDifficulties().isEmpty()) {
                errors.add("allowedDifficulties must not be empty: " + node.id());
            }
        }
        duplicates.forEach(id -> errors.add("duplicate capability id: " + id));

        long roots = catalog.nodes().stream().filter(node -> node.parentId() == null).count();
        if (roots != 1) {
            errors.add("catalog must contain exactly one root node");
        }
        for (CapabilityCatalog.CapabilityNode node : catalog.nodes()) {
            if (node.parentId() != null && !nodesById.containsKey(node.parentId())) {
                errors.add("unknown parent " + node.parentId() + " for " + node.id());
            }
            if (node.id() != null && node.id().equals(node.parentId())) {
                errors.add("capability cannot be its own parent: " + node.id());
            }
        }
        detectCycles(nodesById, errors);
        return List.copyOf(errors);
    }

    public List<String> validateReferences(CapabilityCatalog catalog, Collection<String> capabilityIds) {
        Set<String> known = new HashSet<>();
        if (catalog != null && catalog.nodes() != null) {
            catalog.nodes().stream().map(CapabilityCatalog.CapabilityNode::id).forEach(known::add);
        }
        List<String> errors = new ArrayList<>();
        if (capabilityIds == null || capabilityIds.isEmpty()) {
            errors.add("at least one capability reference is required");
            return errors;
        }
        for (String id : capabilityIds) {
            if (!known.contains(id)) {
                errors.add("unknown capability reference: " + id);
            }
        }
        return List.copyOf(errors);
    }

    public void requireValid(CapabilityCatalog catalog) {
        List<String> errors = validate(catalog);
        if (!errors.isEmpty()) {
            throw new IllegalArgumentException(String.join("; ", errors));
        }
    }

    private void detectCycles(Map<String, CapabilityCatalog.CapabilityNode> nodesById, List<String> errors) {
        for (CapabilityCatalog.CapabilityNode node : nodesById.values()) {
            Set<String> path = new HashSet<>();
            String current = node.id();
            while (current != null && nodesById.containsKey(current)) {
                if (!path.add(current)) {
                    errors.add("capability parent cycle contains: " + current);
                    break;
                }
                current = nodesById.get(current).parentId();
            }
        }
    }
}
