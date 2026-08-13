package com.interviewagent.capability;

import com.interviewagent.domain.Difficulty;

import java.util.List;

public record CapabilityCatalog(
        String catalogVersion,
        String scope,
        List<CapabilityNode> nodes
) {
    public record CapabilityNode(
            String id,
            String parentId,
            String name,
            String description,
            List<Difficulty> allowedDifficulties,
            List<String> tags
    ) {
    }
}
