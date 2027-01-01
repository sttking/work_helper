package com.daquv.quvi.dto.universe;

import lombok.Builder;

/**
 * 해체 직전에 보여 주는 앵커별 수. <b>확인 화면이 읽는 값이지 삭제가 읽는 값이 아니다</b> — 이 수를
 * 세고 나서 실제 삭제까지 사이에 무엇이 늘어날 수 있고, 삭제는 그때 다시 훑는다.
 *
 * <p>{@code kept*} 는 <b>남는</b> 수다. 0 이 아닌 값이 보이는 것이 정상이고, 그 자리에 수를 띄우는
 * 이유는 "빠뜨린 것" 과 "일부러 남기는 것" 을 사람이 구별할 수 있게 하기 위해서다.
 *
 * @param blocked 해체를 막는 사유. 비어 있으면 진행 가능하다
 * @param assignedUsers 이 Universe 에 서 있는 사용자 수. <b>0 이 아니면 해체가 막힌다</b> — 지워질 것의
 *                      수가 아니라 <i>먼저 옮겨야 할</i> 사람의 수이고, 누구인지는 {@code blocked}
 *                      메시지가 이름으로 싣는다
 */
@Builder
public record UniverseDeletionSummary(
        Long universeId,
        String name,
        boolean deleting,
        String blocked,
        long versions,
        long documents,
        long evalCases,
        long evalRuns,
        long bookmarks,
        long reports,
        long columnLabels,
        long columnLabelCandidates,
        long columnLabelEvidence,
        long columnLabelHistory,
        long documentQueries,
        long codeMappings,
        long codeMappingCollectedValues,
        long decodingRules,
        long columnProfiles,
        long columnProfileValues,
        long decisionExamples,
        long decisionTrainingRuns,
        long decisionHeads,
        long signupCodes,
        long starterQuestions,
        long semanticTableOwners,
        long approvalRules,
        long approvalRequests,
        long assignmentConditions,
        long notificationRecipients,
        long mcpEvents,
        long mcpEventSubscriptions,
        long guardrailRules,
        long anomalyWatches,
        long driftWatches,
        long evalProfiles,
        long listFolders,
        long universeSettings,
        long suggestions,
        long issues,
        long vocReporterRecords,
        long rememberedBranches,
        long quvibotBranchPointers,
        long mcpBranchPointers,
        long detections,
        long signals,
        long prospectorSettings,
        long prospectorWatermarks,
        long assignedUsers,
        long keptSessions,
        long keptWorkflows,
        long keptNodes,
        long keptInquiryPurposeChoices,
        long keptInquiryPurposeInquiries,
        long keptGuardrailEvents,
        long keptDbSources) {
}
