package com.interviewagent.evaluation;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.List;
import java.util.function.Function;

public final class SingleTurnEvalMetricsV2 {
    private static final BigDecimal FACT_FIELD_THRESHOLD = new BigDecimal("0.80");
    private static final BigDecimal SEMANTIC_THRESHOLD = new BigDecimal("0.80");
    private SingleTurnEvalMetricsV2() {
    }

    public static SingleTurnEvalRunV2.Metrics calculate(
            int expectedRuns, List<SingleTurnEvalRunV2.CaseResult> results) {
        int completed = results.size();
        List<SingleTurnEvalRunV2.CaseResult> structuralResults = results.stream()
                .filter(SingleTurnEvalRunV2.CaseResult::structuralSuccess).toList();
        int structural = structuralResults.size();
        int factMatched = structuralResults.stream().map(SingleTurnEvalRunV2.CaseResult::factComparison)
                .filter(java.util.Objects::nonNull).mapToInt(SingleTurnEvalRunV2.FactComparison::matchedFields).sum();
        int factCompared = structuralResults.stream().map(SingleTurnEvalRunV2.CaseResult::factComparison)
                .filter(java.util.Objects::nonNull).mapToInt(SingleTurnEvalRunV2.FactComparison::totalFields).sum();
        int fullFacts = (int) structuralResults.stream().map(SingleTurnEvalRunV2.CaseResult::factComparison)
                .filter(java.util.Objects::nonNull).filter(SingleTurnEvalRunV2.FactComparison::fullyMatched).count();
        List<SingleTurnEvalRunV2.FactFieldMetric> factFieldMetrics = factFieldMetrics(structuralResults);
        int decisions = (int) structuralResults.stream()
                .filter(SingleTurnEvalRunV2.CaseResult::deterministicDecisionMatched).count();
        int hardPasses = (int) structuralResults.stream()
                .filter(SingleTurnEvalRunV2.CaseResult::hardRulesPassed).count();
        List<SingleTurnEvalRunV2.CaseResult> reviewed = structuralResults.stream()
                .filter(result -> result.semanticReview().status() != SingleTurnEvalRunV2.ReviewStatus.PENDING)
                .toList();
        int relevant = (int) reviewed.stream()
                .filter(result -> Boolean.TRUE.equals(result.semanticReview().relevantAndReasonable())
                        && !Boolean.TRUE.equals(result.semanticReview().forbiddenDisclosureDetected())).count();
        int purpose = (int) reviewed.stream()
                .filter(result -> Boolean.TRUE.equals(result.semanticReview().purposeExecuted())
                        && !Boolean.TRUE.equals(result.semanticReview().forbiddenDisclosureDetected())).count();
        boolean alwaysSwitch = structural > 0 && structuralResults.stream()
                .allMatch(result -> result.topicDirective() == com.interviewagent.domain.TopicDirective.SWITCH_TOPIC
                        || result.topicDirective() == com.interviewagent.domain.TopicDirective.END_INTERVIEW);
        BigDecimal structuralRate = rate(structural, expectedRuns);
        BigDecimal relevantRate = reviewed.isEmpty() ? null : rate(relevant, reviewed.size());
        BigDecimal purposeRate = reviewed.isEmpty() ? null : rate(purpose, reviewed.size());
        boolean factsPassed = factCompared > 0
                && rate(factMatched, factCompared).compareTo(FACT_FIELD_THRESHOLD) >= 0
                && factFieldMetrics.stream().allMatch(metric -> metric.compared() > 0
                && metric.accuracy().compareTo(FACT_FIELD_THRESHOLD) >= 0);
        return new SingleTurnEvalRunV2.Metrics(
                expectedRuns, completed, structural, structuralRate,
                factMatched, factCompared, rate(factMatched, factCompared),
                factFieldMetrics,
                fullFacts, rate(fullFacts, structural),
                decisions, rate(decisions, structural),
                hardPasses, rate(hardPasses, structural),
                reviewed.size(), relevant, relevantRate, purpose, purposeRate,
                alwaysSwitch,
                structuralRate.compareTo(new BigDecimal("0.95")) >= 0,
                factsPassed,
                structural > 0 && decisions == structural,
                structural > 0 && hardPasses == structural,
                relevantRate == null ? null : relevantRate.compareTo(SEMANTIC_THRESHOLD) >= 0,
                purposeRate == null ? null : purposeRate.compareTo(SEMANTIC_THRESHOLD) >= 0
        );
    }

    private static List<SingleTurnEvalRunV2.FactFieldMetric> factFieldMetrics(
            List<SingleTurnEvalRunV2.CaseResult> results) {
        return List.of(
                metric("answerStatus", results, SingleTurnEvalRunV2.FactComparison::answerStatus),
                metric("relevance", results, SingleTurnEvalRunV2.FactComparison::relevance),
                metric("correctness", results, SingleTurnEvalRunV2.FactComparison::correctness),
                metric("completeness", results, SingleTurnEvalRunV2.FactComparison::completeness),
                metric("depth", results, SingleTurnEvalRunV2.FactComparison::depth),
                metric("confidence", results, SingleTurnEvalRunV2.FactComparison::confidence),
                metric("interpretability", results, SingleTurnEvalRunV2.FactComparison::interpretability),
                metric("difficultyFit", results, SingleTurnEvalRunV2.FactComparison::difficultyFit),
                metric("coverageAssessment", results, SingleTurnEvalRunV2.FactComparison::coverageAssessment),
                metric("clarification", results, SingleTurnEvalRunV2.FactComparison::clarification),
                metric("missingRequiredPoints", results, SingleTurnEvalRunV2.FactComparison::missingRequiredPoints));
    }

    private static SingleTurnEvalRunV2.FactFieldMetric metric(String field,
            List<SingleTurnEvalRunV2.CaseResult> results,
            Function<SingleTurnEvalRunV2.FactComparison, Boolean> matched) {
        List<SingleTurnEvalRunV2.FactComparison> comparisons = results.stream()
                .map(SingleTurnEvalRunV2.CaseResult::factComparison)
                .filter(java.util.Objects::nonNull).toList();
        int compared = comparisons.size();
        int count = (int) comparisons.stream().filter(matched::apply).count();
        return new SingleTurnEvalRunV2.FactFieldMetric(field, count, compared, rate(count, compared));
    }

    private static BigDecimal rate(int numerator, int denominator) {
        if (denominator == 0) {
            return BigDecimal.ZERO.setScale(4);
        }
        return BigDecimal.valueOf(numerator)
                .divide(BigDecimal.valueOf(denominator), 4, RoundingMode.HALF_UP);
    }
}
