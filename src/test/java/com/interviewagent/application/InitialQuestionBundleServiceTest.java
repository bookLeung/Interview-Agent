package com.interviewagent.application;

import com.interviewagent.domain.Difficulty;
import com.interviewagent.domain.InterviewEngine;
import com.interviewagent.domain.InterviewPlanDefinition;
import com.interviewagent.domain.InterviewSession;
import com.interviewagent.domain.PlannedTopic;
import com.interviewagent.domain.QuestionPolicy;
import com.interviewagent.domain.TopicSourceType;
import com.interviewagent.persistence.JdbcInterviewStore;
import com.interviewagent.persistence.PersistenceJsonCodec;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;

class InitialQuestionBundleServiceTest {
    private static final Clock CLOCK = Clock.fixed(
            Instant.parse("2026-08-02T01:00:00Z"), ZoneOffset.UTC);

    @Test
    void initialBundleUsesEveryCapabilityAndNotTheBroadObjectiveAsItsOnlyCriterion() {
        TestContext context = context("multi-capability");
        InterviewSession ready = ready(Difficulty.INTERMEDIATE,
                List.of("data.redis.cache", "data.mysql.transaction"));

        var bundle = context.service.issue(ready, "INITIAL:test-multi");

        assertThat(bundle.assessmentPlan().requiredCriteria()).hasSize(2);
        assertThat(bundle.assessmentPlan().requiredCriteria())
                .extracting(criterion -> criterion.capabilityRef())
                .containsExactlyInAnyOrder("data.redis.cache", "data.mysql.transaction");
        assertThat(bundle.assessmentPlan().requiredCriteria())
                .noneMatch(criterion -> criterion.description().contains("BROAD_OBJECTIVE_SENTINEL"));
        assertThat(bundle.question().focusRefs()).containsExactlyInAnyOrder(
                "CAPABILITY:data.redis.cache", "CAPABILITY:data.mysql.transaction");
        assertThat(bundle.question().questionText())
                .doesNotContain("MVCC", "MySQL 事务", "Redis 缓存", "data.mysql.transaction");
        assertThat(bundle.assessmentPlan().requiredCriteria())
                .extracting(criterion -> criterion.focusDimension())
                .doesNotHaveDuplicates();
        context.store.shutdown();
    }

    @Test
    void initialQuestionAndDepthCriteriaReflectDifficulty() {
        TestContext basic = context("basic");
        TestContext advanced = context("advanced");

        var basicBundle = basic.service.issue(ready(Difficulty.BASIC,
                List.of("data.redis.cache")), "INITIAL:test-basic");
        var advancedBundle = advanced.service.issue(ready(Difficulty.ADVANCED,
                List.of("data.redis.cache")), "INITIAL:test-advanced");

        assertThat(basicBundle.question().questionText()).contains("核心概念");
        assertThat(advancedBundle.question().questionText()).contains("复杂约束", "失败边界");
        assertThat(basicBundle.question().questionText())
                .isNotEqualTo(advancedBundle.question().questionText());
        assertThat(basicBundle.assessmentPlan().optionalDepthPoints()).isEmpty();
        assertThat(advancedBundle.assessmentPlan().optionalDepthPoints()).hasSize(1);
        basic.store.shutdown();
        advanced.store.shutdown();
    }

    private TestContext context(String name) {
        PersistenceJsonCodec codec = new PersistenceJsonCodec();
        JdbcInterviewStore store = new JdbcInterviewStore(new DriverManagerDataSource(
                "jdbc:h2:mem:initial-" + name + ";DB_CLOSE_DELAY=-1", "sa", ""), codec);
        store.initializeSchema();
        AtomicInteger ids = new AtomicInteger();
        IdentifierGenerator identifiers = prefix -> prefix + '-' + ids.incrementAndGet();
        QuestionBundleIssuer issuer = new QuestionBundleIssuer(identifiers, CLOCK, codec);
        return new TestContext(store, new InitialQuestionBundleService(
                identifiers, issuer, store, new QuestionPolicy()));
    }

    private InterviewSession ready(Difficulty difficulty, List<String> capabilities) {
        List<PlannedTopic> topics = java.util.stream.IntStream.rangeClosed(1, 5)
                .mapToObj(index -> new PlannedTopic("topic-00" + index, index,
                        TopicSourceType.PROJECT, "主题" + index,
                        index == 1 ? "BROAD_OBJECTIVE_SENTINEL" : "目标" + index,
                        index == 1 ? capabilities : List.of("data.redis.cache"),
                        index == 1 ? difficulty : Difficulty.BASIC))
                .toList();
        return new InterviewEngine().createReady("session-001", "profile-001",
                new InterviewPlanDefinition("plan-001", 7, topics));
    }

    private record TestContext(JdbcInterviewStore store, InitialQuestionBundleService service) {
    }
}
