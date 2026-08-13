package com.interviewagent.application;

import com.interviewagent.domain.ActionSuggestion;
import com.interviewagent.domain.AnswerEvaluation;
import com.interviewagent.domain.EvaluationClarificationNeed;
import com.interviewagent.domain.EvaluationEvidence;
import com.interviewagent.domain.EvaluationMissingPoint;
import com.interviewagent.domain.InterviewPlanDefinition;
import com.interviewagent.domain.InterviewQuestion;
import com.interviewagent.domain.QuestionAssessmentPlanDraft;
import com.interviewagent.domain.QuestionBundleDraft;
import com.interviewagent.domain.PlannedTopic;
import com.interviewagent.model.contract.v1.ActionContract;
import com.interviewagent.model.contract.v1.ContractRef;
import com.interviewagent.model.contract.v1.EvaluationContract;
import com.interviewagent.model.contract.v1.PlanContract;
import com.interviewagent.model.contract.v1.QuestionContract;

import java.util.List;

public final class InterviewContractMapper {

    public InterviewPlanDefinition toDomain(PlanContract.InterviewPlan plan) {
        return new InterviewPlanDefinition(plan.planId(), plan.planVersion(), plan.topics().stream()
                .map(topic -> new PlannedTopic(
                        topic.topicId(), topic.order(), topic.sourceType(), topic.title(), topic.objective(),
                        topic.capabilityIds(), topic.initialDifficulty()))
                .toList());
    }

    public AnswerEvaluation toDomain(EvaluationContract.Evaluation evaluation) {
        return new AnswerEvaluation(
                evaluation.answerStatus(), evaluation.relevance(), evaluation.correctness(),
                evaluation.completeness(), evaluation.depth(), evaluation.confidence(),
                evaluation.coverageAssessment(),
                evaluation.evidence().stream()
                        .map(item -> new EvaluationEvidence(item.evidenceId(), item.quote())).toList(),
                evaluation.missingPoints().stream()
                        .map(item -> new EvaluationMissingPoint(item.missingPointId(), item.description(),
                                item.capabilityId())).toList(),
                evaluation.contradictions().stream().map(EvaluationContract.Contradiction::contradictionId).toList(),
                evaluation.clarificationNeeds().stream()
                        .map(EvaluationContract.ClarificationNeed::clarificationNeedId).toList()
        );
    }

    public ActionSuggestion toDomain(ActionContract.Suggestion suggestion) {
        return new ActionSuggestion(
                suggestion.suggestedAction(),
                suggestion.targetFocusRefs().stream().map(this::referenceKey).toList(),
                suggestion.shortRationale(), suggestion.suggestedDifficulty()
        );
    }

    public AnswerEvaluation toDomain(
            com.interviewagent.model.contract.v2.EvaluationContract.EvaluationFacts evaluation) {
        return new AnswerEvaluation(
                evaluation.answerStatus(), evaluation.relevance(), evaluation.correctness(),
                evaluation.completeness(), evaluation.depth(), evaluation.confidence(),
                evaluation.coverageAssessment(),
                evaluation.evidence().stream()
                        .map(item -> new EvaluationEvidence(item.evidenceId(), item.quote())).toList(),
                evaluation.missingRequiredPoints().stream()
                        .map(item -> new EvaluationMissingPoint(item.missingPointId(), item.description(),
                                item.capabilityRef(), item.requirementRef())).toList(),
                evaluation.contradictions().stream()
                        .map(com.interviewagent.model.contract.v2.EvaluationContract.Contradiction::contradictionId)
                        .toList(),
                evaluation.clarificationNeeds().stream()
                        .map(com.interviewagent.model.contract.v2.EvaluationContract.ClarificationNeed
                                ::clarificationNeedId)
                        .toList(),
                evaluation.interpretability(),
                evaluation.difficultyFit(),
                evaluation.clarificationNeeds().stream()
                        .map(item -> new EvaluationClarificationNeed(
                                item.clarificationNeedId(), item.evidenceRef(),
                                item.unresolvedMeaning(), item.judgmentImpact()))
                        .toList()
        );
    }

    public InterviewQuestion toDomain(String questionId, QuestionContract.GeneratedQuestion question) {
        return new InterviewQuestion(
                questionId, question.questionText(), question.questionKind(), question.trigger(),
                question.topicId(), question.difficulty(),
                question.focusRefs().stream().map(this::referenceKey).toList(),
                question.sourceRefs().stream().map(this::referenceKey).toList()
        );
    }

    public InterviewQuestion toDomain(
            String questionId,
            com.interviewagent.model.contract.v2.QuestionContract.GeneratedQuestion question,
            String targetTopicId,
            String backendCapabilityRef) {
        List<String> refs = List.of("CAPABILITY:" + backendCapabilityRef);
        return new InterviewQuestion(
                questionId, question.questionText(), question.questionKind(), question.trigger(),
                targetTopicId, question.difficulty(), refs, refs
        );
    }

    public QuestionBundleDraft toBundleDraft(
            String questionId,
            com.interviewagent.model.contract.v2.QuestionContract.GeneratedQuestion generated,
            String targetTopicId,
            String backendCapabilityRef) {
        var plan = generated.assessmentPlan();
        QuestionAssessmentPlanDraft assessmentPlan = new QuestionAssessmentPlanDraft(
                plan.requiredCriteria().stream().map(item ->
                        new QuestionAssessmentPlanDraft.CriterionDraft(item.description(), backendCapabilityRef,
                                item.safeFocusDimension())).toList(),
                plan.optionalDepthPoints().stream().map(item ->
                        new QuestionAssessmentPlanDraft.CriterionDraft(item.description(), backendCapabilityRef,
                                item.safeFocusDimension())).toList());
        return new QuestionBundleDraft(toDomain(questionId, generated, targetTopicId, backendCapabilityRef),
                assessmentPlan);
    }

    private String referenceKey(ContractRef ref) {
        return ref.type().name() + ":" + ref.id();
    }
}
