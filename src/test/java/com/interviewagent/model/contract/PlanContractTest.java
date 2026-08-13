package com.interviewagent.model.contract;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.interviewagent.domain.TopicSourceType;
import com.interviewagent.model.contract.v1.PlanContract;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class PlanContractTest {
    private final ObjectMapper mapper = new ObjectMapper();

    @Test
    void planningPolicyRepresentsBothFrozenQuotaVariants() throws Exception {
        PlanContract.PlanningPolicy policy = mapper.readValue("""
                {
                  "topicCount": 5,
                  "withInternshipQuota": {
                    "INTERNSHIP": 2,
                    "PROJECT": 2,
                    "INDEPENDENT_FOUNDATION": 1
                  },
                  "withoutInternshipQuota": {
                    "PROJECT": 3,
                    "INDEPENDENT_FOUNDATION": 2
                  },
                  "allowedDifficulties": ["BASIC", "INTERMEDIATE", "ADVANCED"],
                  "sourcePriority": [
                    "INTERNSHIP", "PROJECT", "EXPERIENCE_RELATED_FOUNDATION", "INDEPENDENT_FOUNDATION"
                  ]
                }
                """, PlanContract.PlanningPolicy.class);

        assertThat(policy.topicCount()).isEqualTo(5);
        assertThat(policy.withInternshipQuota()).containsExactlyInAnyOrderEntriesOf(java.util.Map.of(
                TopicSourceType.INTERNSHIP, 2,
                TopicSourceType.PROJECT, 2,
                TopicSourceType.INDEPENDENT_FOUNDATION, 1));
        assertThat(policy.withoutInternshipQuota()).containsExactlyInAnyOrderEntriesOf(java.util.Map.of(
                TopicSourceType.PROJECT, 3,
                TopicSourceType.INDEPENDENT_FOUNDATION, 2));
    }
}
