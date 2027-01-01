package com.daquv.quvi.repository;

import com.daquv.quvi.entity.Workflow;
import com.daquv.quvi.entity.WorkflowStatus;
import com.daquv.quvi.entity.WorkflowType;
import org.springframework.data.domain.Page;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

import org.springframework.data.domain.Pageable;

import java.time.LocalDateTime;
import java.util.Collection;
import java.util.List;
import java.util.Optional;

@Repository
public interface WorkflowRepository extends JpaRepository<Workflow, String> {

    Optional<Workflow> findByWorkflowId(String workflowId);

    /** 해체 요약의 "남는 수" — 행에 적힌 Universe 로만 센다. v2.16.0 이전 행은 비어 있어 세지 않는다. */
    long countByUniverseId(Long universeId);

    /**
     * 그 Universe 에서 이 시각 뒤에 그 상태들로 끝난 그 종류들의 turn 중 {@link #TOP_LEVEL} 인 것 — Prospector 와 Detection 읽기가
     * 범위에 새로 든 사람의 질의를 찾는다.
     */
    @Query("SELECT w FROM Workflow w WHERE w.universeId = :universeId AND w.workflowType IN :workflowTypes"
         + " AND w.workflowStatus IN :statuses AND w.workflowEnd > :after AND " + TOP_LEVEL)
    List<Workflow> findTopLevelTurnsEndedAfter(@Param("universeId") Long universeId,
                                               @Param("workflowTypes") Collection<String> workflowTypes,
                                               @Param("statuses") Collection<WorkflowStatus> statuses,
                                               @Param("after") LocalDateTime after);

    // quvi-data 의 turn 이 띄운 하위(Orchestrator 의 AskData)는 그 turn 의 한 걸음이라 질의가 아니다 — 하위도 NL2SQL 로 적혀서 종류로는
    // 가려지지 않는다. 부모가 quvi-data 에 없는 값(바깥 호출자만 아는 turn)이면 그 행이 질의다. MCP turn 은 부모가 있어도 질의다 — 부모는
    // 누구나 _meta 로 실을 수 있어, 부모로 가르면 밖의 agent 가 자기 앞 turn 을 부모로 실어 셈에서 빠진다. 그래서 Trace 목록의 최상위
    // 판정과 MCP turn 에서만 다르다.
    String TOP_LEVEL = "(w.parentWorkflowId IS NULL OR w.workflowType = '" + WorkflowType.MCP + "'"
            + " OR NOT EXISTS (SELECT 1 FROM Workflow tp WHERE tp.workflowId = w.parentWorkflowId))";

    /**
     * {@link #findTopLevelTurnsEndedAfter} 의 turn 중 사용자가 있는 것을 늦게 끝난 순으로 {@code pageable} 만큼 — 상한이 조회를 묶는다.
     * 제외 대상이 있으면 {@link #findRecentTopLevelUserTurnsEndedAfterExcluding} 을 쓴다.
     */
    @Query("SELECT w FROM Workflow w WHERE " + RECENT_USER_TURNS + " ORDER BY w.workflowEnd DESC")
    List<Workflow> findRecentTopLevelUserTurnsEndedAfter(@Param("universeId") Long universeId,
                                                         @Param("workflowTypes") Collection<String> workflowTypes,
                                                         @Param("statuses") Collection<WorkflowStatus> statuses,
                                                         @Param("after") LocalDateTime after, Pageable pageable);

    /**
     * {@code excludedUserIds} 는 {@code AnomalyRules#excludedUserKeys} 의 꼴(대문자로 접은 id)이고 비어 있으면 안 된다 — 빈
     * {@code NOT IN} 은 DBMS 마다 다르게 읽힌다.
     */
    @Query("SELECT w FROM Workflow w WHERE " + RECENT_USER_TURNS + " AND UPPER(w.userId) NOT IN :excludedUserIds"
         + " ORDER BY w.workflowEnd DESC")
    List<Workflow> findRecentTopLevelUserTurnsEndedAfterExcluding(@Param("universeId") Long universeId,
                                                                  @Param("workflowTypes") Collection<String> workflowTypes,
                                                                  @Param("statuses") Collection<WorkflowStatus> statuses,
                                                                  @Param("after") LocalDateTime after,
                                                                  @Param("excludedUserIds") Collection<String> excludedUserIds,
                                                                  Pageable pageable);

    String RECENT_USER_TURNS = "w.universeId = :universeId AND w.workflowType IN :workflowTypes"
            + " AND w.workflowStatus IN :statuses AND w.workflowEnd > :after AND w.userId IS NOT NULL AND " + TOP_LEVEL;

    /** 그 Universe 에서 이 시각 뒤에 그 상태들로 끝난 그 종류들의 turn — 하위 실행도 든다. */
    List<Workflow> findByUniverseIdAndWorkflowTypeInAndWorkflowStatusInAndWorkflowEndAfter(
            Long universeId, Collection<String> workflowTypes, Collection<WorkflowStatus> workflowStatuses,
            LocalDateTime after);

    /** 정리 대상 turn 을 오래된 순으로 {@code pageable} 만큼 — 정리가 한 주기에 이 쪽 크기만 잡는다. */
    @Query("SELECT w.workflowId FROM Workflow w WHERE w.workflowStart < :expiryDate " + BotWorkflowFilter.W +
           " AND w.workflowStatus IN :statuses ORDER BY w.workflowStart")
    List<String> findIdsByBotWorkflowStartBeforeAndStatusIn(@Param("expiryDate") LocalDateTime expiryDate,
                                                            @Param("statuses") List<WorkflowStatus> statuses,
                                                            Pageable pageable);

    List<Workflow> findByUniverseIdAndWorkflowTypeAndWorkflowIdNotLikeAndWorkflowStartAfterOrderByWorkflowStartDesc(
            Long universeId, String workflowType, String workflowIdPattern, LocalDateTime since, Pageable pageable);

    /**
     * 그 Universe 에서 사람이 던진 질의 turn — 비정상 조회 모니터링이 읽는다. {@code userTypes} 는
     * {@code WorkflowType.USER_QUESTION} 이다 — 빼는 목록으로 바꾸면 새 무인 실행 유형이 그 목록에 안 든 동안 사람으로 세진다.
     * {@code workflow_type} 이 비어 있는 옛 행은 사람의 질의로 센다.
     */
    @Query("SELECT w FROM Workflow w WHERE " + USER_TURNS + " ORDER BY w.workflowStart")
    List<Workflow> findUserTurns(@Param("universeId") Long universeId, @Param("since") LocalDateTime since,
                                 @Param("until") LocalDateTime until,
                                 @Param("userTypes") Collection<String> userTypes, Pageable pageable);

    /**
     * {@code excludedUserIds} 는 {@code AnomalyRules#excludedUserKeys} 의 꼴(대문자로 접은 id)이고 비어 있으면 안 된다 — 빈
     * {@code NOT IN} 은 DBMS 마다 다르게 읽힌다.
     */
    @Query("SELECT w FROM Workflow w WHERE " + USER_TURNS + " AND UPPER(w.userId) NOT IN :excludedUserIds"
         + " ORDER BY w.workflowStart")
    List<Workflow> findUserTurnsExcluding(@Param("universeId") Long universeId, @Param("since") LocalDateTime since,
                                          @Param("until") LocalDateTime until,
                                          @Param("userTypes") Collection<String> userTypes,
                                          @Param("excludedUserIds") Collection<String> excludedUserIds,
                                          Pageable pageable);

    String USER_TURNS = "w.universeId = :universeId AND w.userId IS NOT NULL"
            + " AND w.workflowStart >= :since AND w.workflowStart < :until"
            + " AND (w.workflowType IS NULL OR w.workflowType IN :userTypes) AND " + TOP_LEVEL;

    /** {@link #findUserTurns} 의 turn 을 사용자별로 센 {@code (userId, Long 수)} — {@code userId} 가 null 이면 모든 사용자. */
    @Query("SELECT w.userId, COUNT(w) FROM Workflow w WHERE " + USER_TURNS
         + " AND (:userId IS NULL OR w.userId = :userId) GROUP BY w.userId")
    List<Object[]> countUserTurnsByUser(@Param("universeId") Long universeId, @Param("since") LocalDateTime since,
                                        @Param("until") LocalDateTime until,
                                        @Param("userTypes") Collection<String> userTypes,
                                        @Param("userId") String userId);

    /**
     * {@link #findUserTurns} 의 turn 을 시(時)별로 센 {@code (년, 월, 일, 시, Long 수)} — {@code userId} 가 null 이면 모든 사용자.
     * 년·월·일·시는 DB 에 적힌 벽시계, 곧 {@code hibernate.jdbc.time_zone}(Asia/Seoul)의 시각이다 — 그 설정을 바꾸면 이 묶음이 KST 가
     * 아니게 된다.
     */
    @Query("SELECT year(w.workflowStart), month(w.workflowStart), day(w.workflowStart), hour(w.workflowStart), COUNT(w)"
         + " FROM Workflow w WHERE " + USER_TURNS + " AND (:userId IS NULL OR w.userId = :userId)"
         + " GROUP BY year(w.workflowStart), month(w.workflowStart), day(w.workflowStart), hour(w.workflowStart)")
    List<Object[]> countUserTurnsByHour(@Param("universeId") Long universeId, @Param("since") LocalDateTime since,
                                        @Param("until") LocalDateTime until,
                                        @Param("userTypes") Collection<String> userTypes,
                                        @Param("userId") String userId);

    @Transactional
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("UPDATE Workflow w SET w.effortPreset = :preset WHERE w.workflowId = :workflowId")
    int updateEffortPreset(@Param("workflowId") String workflowId, @Param("preset") String preset);

    /** 고른 기록마다 그 아래에서 물은 최상위 turn 의 수와 마지막 시각 — {@code [choiceId, count, lastStart]}. */
    @Query("SELECT w.inquiryPurposeChoiceId, COUNT(w), MAX(w.workflowStart) FROM Workflow w"
            + " WHERE w.inquiryPurposeChoiceId IN :choiceIds AND w.parentWorkflowId IS NULL"
            + " GROUP BY w.inquiryPurposeChoiceId")
    List<Object[]> countByInquiryPurposeChoice(@Param("choiceIds") Collection<Long> choiceIds);

    List<Workflow> findByInquiryPurposeChoiceIdInAndParentWorkflowIdIsNullOrderByWorkflowStartAsc(
            Collection<Long> choiceIds);

    @Transactional
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("UPDATE Workflow w SET w.inquiryPurposeChoiceId = :choiceId WHERE w.workflowId = :workflowId")
    int updateInquiryPurpose(@Param("workflowId") String workflowId, @Param("choiceId") Long choiceId);

    // 고른 기록이 아직 없는 turn 에만 — 목적을 실어 선 turn 을 선언 없는 것으로 되돌려 적지 않는다.
    @Transactional
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("UPDATE Workflow w SET w.inquiryPurposeUndeclared = TRUE"
            + " WHERE w.workflowId = :workflowId AND w.inquiryPurposeChoiceId IS NULL")
    int markInquiryPurposeUndeclared(@Param("workflowId") String workflowId);

    /** 선언 없는 turn 만 그 고른 기록을 가리키게 하고 표시를 걷는다 — 이미 선언된 turn 은 바꾸지 않는다. 바꾼 turn 수를 돌려준다. */
    @Transactional
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("UPDATE Workflow w SET w.inquiryPurposeChoiceId = :choiceId, w.inquiryPurposeUndeclared = NULL"
            + " WHERE w.workflowId IN :workflowIds AND w.inquiryPurposeUndeclared = TRUE"
            + " AND w.inquiryPurposeChoiceId IS NULL")
    int declareInquiryPurpose(@Param("workflowIds") Collection<String> workflowIds, @Param("choiceId") Long choiceId);

    /** 그 사람의 선언 없는 최상위 turn, 최근 것부터. */
    @Query(value = "SELECT w FROM Workflow w WHERE w.universeId = :universeId AND w.userId = :userId"
            + " AND w.inquiryPurposeUndeclared = TRUE AND w.parentWorkflowId IS NULL"
            + " ORDER BY w.workflowStart DESC, w.workflowId DESC",
            countQuery = "SELECT COUNT(w) FROM Workflow w WHERE w.universeId = :universeId AND w.userId = :userId"
            + " AND w.inquiryPurposeUndeclared = TRUE AND w.parentWorkflowId IS NULL")
    Page<Workflow> findUndeclaredTurnsOf(@Param("universeId") Long universeId, @Param("userId") String userId,
                                         Pageable pageable);

    /** 기간의 선언 없는 최상위 turn, 최근 것부터. 사람을 비우면 거르지 않는다. */
    @Query(value = "SELECT w FROM Workflow w WHERE w.universeId = :universeId AND w.inquiryPurposeUndeclared = TRUE"
            + " AND w.parentWorkflowId IS NULL AND w.workflowStart >= :from AND w.workflowStart < :to"
            + " AND (:userId IS NULL OR w.userId = :userId)"
            + " ORDER BY w.workflowStart DESC, w.workflowId DESC",
            countQuery = "SELECT COUNT(w) FROM Workflow w WHERE w.universeId = :universeId"
            + " AND w.inquiryPurposeUndeclared = TRUE AND w.parentWorkflowId IS NULL"
            + " AND w.workflowStart >= :from AND w.workflowStart < :to AND (:userId IS NULL OR w.userId = :userId)")
    Page<Workflow> findUndeclaredTurnsBetween(@Param("universeId") Long universeId,
                                              @Param("from") LocalDateTime from, @Param("to") LocalDateTime to,
                                              @Param("userId") String userId, Pageable pageable);

    @Transactional
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("UPDATE Workflow w SET w.analysisIntent = :intent WHERE w.workflowId = :workflowId")
    int updateAnalysisIntent(@Param("workflowId") String workflowId, @Param("intent") String intent);

    @Transactional
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("UPDATE Workflow w SET w.analysisIntent = :to WHERE w.analysisIntent IN :from")
    int replaceAnalysisIntents(@Param("from") Collection<String> from, @Param("to") String to);

    /** 판정이 아직 비어 있는 행에만 적는다 — 옛 기록을 옮기는 이관이 새 판정을 덮지 않게 한다. */
    @Transactional
    @Modifying(flushAutomatically = true)
    @Query("UPDATE Workflow w SET w.analysisIntent = :intent"
         + " WHERE w.workflowId = :workflowId AND w.analysisIntent IS NULL")
    int fillAnalysisIntent(@Param("workflowId") String workflowId, @Param("intent") String intent);

    @Transactional
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("UPDATE Workflow w SET w.starterRating = :rating WHERE w.workflowId = :workflowId")
    int updateStarterRating(@Param("workflowId") String workflowId, @Param("rating") String rating);

    /** 평가가 아직 비어 있는 행에만 적는다 — 옛 기록을 옮기는 이관이 새 평가를 덮지 않게 한다. */
    @Transactional
    @Modifying(flushAutomatically = true)
    @Query("UPDATE Workflow w SET w.starterRating = :rating"
         + " WHERE w.workflowId = :workflowId AND w.starterRating IS NULL")
    int fillStarterRating(@Param("workflowId") String workflowId, @Param("rating") String rating);

    // 보고서 저장의 트랜잭션 안에서도 불린다 — 영속성 문맥을 비우면 호출자가 쥔 entity 의 변경이 사라지므로 비우지 않는다.
    @Transactional
    @Modifying(flushAutomatically = true)
    @Query("UPDATE Workflow w SET w.madeReportId = :reportId, w.subjectReportId = :reportId WHERE w.workflowId = :workflowId")
    int recordMadeReport(@Param("workflowId") String workflowId, @Param("reportId") Long reportId);

    @Transactional
    @Modifying(flushAutomatically = true)
    @Query("UPDATE Workflow w SET w.subjectReportId = :reportId WHERE w.workflowId = :workflowId")
    int recordSubjectReport(@Param("workflowId") String workflowId, @Param("reportId") Long reportId);

    @Transactional
    @Modifying(flushAutomatically = true)
    @Query("UPDATE Workflow w SET w.decidedLabelsIndex = :index WHERE w.workflowId = :workflowId")
    int updateDecidedLabelsIndex(@Param("workflowId") String workflowId, @Param("index") Integer index);

    /** 비어 있는 칸만 채운다 — 옛 기록을 옮기는 이관이 새 기록을 덮지 않게 한다. */
    @Transactional
    @Modifying(flushAutomatically = true)
    @Query("UPDATE Workflow w SET w.madeReportId = :reportId WHERE w.workflowId = :workflowId AND w.madeReportId IS NULL")
    int fillMadeReport(@Param("workflowId") String workflowId, @Param("reportId") Long reportId);

    @Transactional
    @Modifying(flushAutomatically = true)
    @Query("UPDATE Workflow w SET w.subjectReportId = :reportId"
         + " WHERE w.workflowId = :workflowId AND w.subjectReportId IS NULL")
    int fillSubjectReport(@Param("workflowId") String workflowId, @Param("reportId") Long reportId);

    @Transactional
    @Modifying(flushAutomatically = true)
    @Query("UPDATE Workflow w SET w.decidedLabelsIndex = :index"
         + " WHERE w.workflowId = :workflowId AND w.decidedLabelsIndex IS NULL")
    int fillDecidedLabelsIndex(@Param("workflowId") String workflowId, @Param("index") Integer index);

    // 아래 기록들은 turn 의 상태 전이와 따로 불린다 — 영속성 문맥을 비우면 호출자가 쥔 entity 의 변경이 사라지므로 비우지 않는다.
    @Transactional
    @Modifying(flushAutomatically = true)
    @Query("UPDATE Workflow w SET w.failureCategory = :category, w.failureMessage = :message,"
         + " w.failureErrorId = :errorId WHERE w.workflowId = :workflowId")
    int recordFailure(@Param("workflowId") String workflowId, @Param("category") String category,
                      @Param("message") String message, @Param("errorId") String errorId);

    @Transactional
    @Modifying(flushAutomatically = true)
    @Query("UPDATE Workflow w SET w.signals = :signals WHERE w.workflowId = :workflowId")
    int recordSignals(@Param("workflowId") String workflowId, @Param("signals") String signals);

    /** 비어 있는 칸만 채운다 — 옛 기록을 옮기는 이관이 새 기록을 덮지 않게 한다. */
    @Transactional
    @Modifying(flushAutomatically = true)
    @Query("UPDATE Workflow w SET w.failureCategory = :category, w.failureMessage = :message,"
         + " w.failureErrorId = :errorId WHERE w.workflowId = :workflowId AND w.failureCategory IS NULL")
    int fillFailure(@Param("workflowId") String workflowId, @Param("category") String category,
                    @Param("message") String message, @Param("errorId") String errorId);

    @Transactional
    @Modifying(flushAutomatically = true)
    @Query("UPDATE Workflow w SET w.askDataState = :state, w.askDataRecordedAt = :recordedAt,"
         + " w.askDataMessage = :message, w.askDataUserResponse = :userResponse, w.askDataErrorCode = :errorCode"
         + " WHERE w.workflowId = :workflowId AND w.askDataState IS NULL")
    int fillAskData(@Param("workflowId") String workflowId, @Param("state") String state,
                    @Param("recordedAt") LocalDateTime recordedAt, @Param("message") String message,
                    @Param("userResponse") Boolean userResponse, @Param("errorCode") String errorCode);

    @Transactional
    @Modifying(flushAutomatically = true)
    @Query("UPDATE Workflow w SET w.signals = :signals WHERE w.workflowId = :workflowId AND w.signals IS NULL")
    int fillSignals(@Param("workflowId") String workflowId, @Param("signals") String signals);

    // 올리기를 한 문장에서 한다 — 읽고 더해 쓰면 동시에 온 두 기록 중 하나가 사라진다.
    @Transactional
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("UPDATE Workflow w SET w.resumeCount = COALESCE(w.resumeCount, 0) + 1, w.resumedAt = :resumedAt"
         + " WHERE w.workflowId = :workflowId")
    int recordResume(@Param("workflowId") String workflowId, @Param("resumedAt") LocalDateTime resumedAt);

    /** 이어 간 값이 아직 비어 있는 행에만 적는다 — 옛 기록을 옮기는 이관이 새 기록을 덮지 않게 한다. */
    @Transactional
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("UPDATE Workflow w SET w.resumeCount = :resumeCount, w.resumedAt = :resumedAt"
         + " WHERE w.workflowId = :workflowId AND w.resumeCount IS NULL AND w.resumedAt IS NULL")
    int setResumeIfAbsent(@Param("workflowId") String workflowId, @Param("resumeCount") Integer resumeCount,
                          @Param("resumedAt") LocalDateTime resumedAt);

    // 이미 선 표시에 다시 적어도 같다 — 두 경로(중지·거둠)가 겹쳐 불러도 한 값이다.
    @Transactional
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("UPDATE Workflow w SET w.userStopped = TRUE WHERE w.workflowId = :workflowId")
    int markUserStopped(@Param("workflowId") String workflowId);

    /** 답의 좌표가 아직 비어 있는 행에만 적는다 — 옛 기록을 옮기는 이관이 새 기록을 덮지 않게 한다. */
    // clear 하지 않는다 — 제출은 답을 커밋하는 트랜잭션 안에서 이것을 불러, 비우면 답이 이어 다루는 Issue 가 떨어진다.
    @Transactional
    @Modifying(flushAutomatically = true)
    @Query("UPDATE Workflow w SET w.answerIssueId = :issueId, w.answerBranchVersionId = :branchVersionId"
         + " WHERE w.workflowId = :workflowId AND w.answerIssueId IS NULL")
    int recordAnswer(@Param("workflowId") String workflowId, @Param("issueId") Long issueId,
                     @Param("branchVersionId") Long branchVersionId);

    // 이미 선 표시에 다시 적어도 같다 — 이관과 run 이 겹쳐 불러도 한 값이다.
    @Transactional
    @Modifying(flushAutomatically = true)
    @Query("UPDATE Workflow w SET w.answerWroteToBranch = TRUE WHERE w.workflowId = :workflowId")
    int markAnswerWroteToBranch(@Param("workflowId") String workflowId);

    // 이미 선 표시에 다시 적어도 같다 — 새 turn 의 발급과 대기 turn 의 재개가 같은 turn 에 겹쳐 불러도 한 값이다.
    @Transactional
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("UPDATE Workflow w SET w.startedByAskData = TRUE WHERE w.workflowId = :workflowId")
    int markStartedByAskData(@Param("workflowId") String workflowId);

    boolean existsByWorkflowIdAndStartedByAskDataTrue(String workflowId);

    /** 사용자가 멈춘 표시가 선 turn 의 id — {@code workflowIds} 가운데서. */
    @Query("SELECT w.workflowId FROM Workflow w WHERE w.workflowId IN :workflowIds AND w.userStopped = TRUE")
    List<String> findUserStoppedIdsAmong(@Param("workflowIds") List<String> workflowIds);

    // 철회 표시는 비어 있는 행에만 적는다 — 두 번 눌러도, 두 요청이 겹쳐도 처음 철회한 시각이 남고 돌려준 수는 새로 철회한 turn 만 센다.
    @Transactional
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("UPDATE Workflow w SET w.retractedAt = :retractedAt"
         + " WHERE w.workflowId IN :workflowIds AND w.retractedAt IS NULL")
    int markRetracted(@Param("workflowIds") List<String> workflowIds, @Param("retractedAt") LocalDateTime retractedAt);

    @Transactional
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("UPDATE Workflow w SET w.retractedAt = :retractedAt, w.retractedKeepsQuestion = TRUE"
         + " WHERE w.workflowId = :workflowId AND w.retractedAt IS NULL")
    int markRetractedKeepingQuestion(@Param("workflowId") String workflowId,
                                     @Param("retractedAt") LocalDateTime retractedAt);

    // 철회 시각은 그대로 둔다 — 질문만 남겼던 turn 이 통째로 물러날 뿐 처음 철회한 시각은 바뀌지 않는다.
    @Transactional
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("UPDATE Workflow w SET w.retractedKeepsQuestion = NULL"
         + " WHERE w.workflowId IN :workflowIds AND w.retractedKeepsQuestion = TRUE")
    int clearRetractedKeepsQuestion(@Param("workflowIds") List<String> workflowIds);

    @Query("SELECT w.workflowId FROM Workflow w WHERE w.workflowId IN :workflowIds AND w.retractedAt IS NOT NULL")
    List<String> findRetractedIdsAmong(@Param("workflowIds") List<String> workflowIds);

    @Query("SELECT w.workflowId FROM Workflow w"
         + " WHERE w.workflowId IN :workflowIds AND w.retractedAt IS NOT NULL AND w.retractedKeepsQuestion = TRUE")
    List<String> findRetractedKeepingQuestionIdsAmong(@Param("workflowIds") List<String> workflowIds);

    /** 한 session 의 모든 turn id — 대화 보관 기간 정리가 session 째 지울 때 쓴다. */
    @Query("SELECT w.workflowId FROM Workflow w WHERE w.sessionId = :sessionId")
    List<String> findIdsBySessionId(@Param("sessionId") String sessionId);

    /**
     * session 에 속하지 않은 채 {@code cutoff} 앞에서 끝난(또는 끝나지 않은) 사람의 질의 turn 의 루트 id — direct caller 와
     * session 없이 연 MCP 질의의 trace 가 여기 든다. 하위 turn 은 부모를 따라 지운다.
     */
    // 부모가 없는 turn 만이 아니라 부모가 quvi-data 의 turn 이 아닌 turn 도 루트다 — 바깥 호출자가 실은 부모는 quvi-data 가 모르는 값이고,
    // 부모가 먼저 지워진 turn 도 있다. 그런 turn 은 Trace 목록에서도 최상위라, 루트로 안 잡으면 기간이 지나도 영영 남는다.
    @Query("SELECT w.workflowId FROM Workflow w WHERE w.sessionId IS NULL"
         + " AND (w.parentWorkflowId IS NULL"
         + " OR NOT EXISTS (SELECT 1 FROM Workflow tp WHERE tp.workflowId = w.parentWorkflowId))"
         + " AND w.workflowStart < :cutoff AND (w.workflowEnd IS NULL OR w.workflowEnd < :cutoff)"
         + " AND (w.workflowType IS NULL OR w.workflowType IN :types) ORDER BY w.workflowStart")
    List<String> findSessionlessRootIdsStartedBefore(@Param("cutoff") LocalDateTime cutoff,
                                                     @Param("types") List<String> types, Pageable pageable);

    @Modifying
    @Query("DELETE FROM Workflow w WHERE w.workflowId = :workflowId")
    int deleteByWorkflowId(@Param("workflowId") String workflowId);

    /** 부모가 아직 비어 있는 행에만 적는다 — 옛 기록을 옮기는 이관이 새 기록을 덮지 않게 한다. */
    @Transactional
    @Modifying
    @Query(value = "UPDATE quvi_workflow SET parent_workflow_id = :parentWorkflowId"
                 + " WHERE workflow_id = :workflowId AND parent_workflow_id IS NULL", nativeQuery = true)
    int setParentWorkflowIdIfAbsent(@Param("workflowId") String workflowId,
                                    @Param("parentWorkflowId") String parentWorkflowId);

    /** 부모가 적힌 행만 — {@code (자식 id, 부모 id)} 쌍. */
    @Query("SELECT w.workflowId, w.parentWorkflowId FROM Workflow w"
         + " WHERE w.workflowId IN :workflowIds AND w.parentWorkflowId IS NOT NULL")
    List<Object[]> findParentIdsOf(@Param("workflowIds") List<String> workflowIds);

    /** 한 session 의 끝난 workflow — {@code (id, 시작, 끝)}. 지난 대화의 답마다 소요 시간을 다는 재료다. */
    @Query("SELECT w.workflowId, w.workflowStart, w.workflowEnd FROM Workflow w"
         + " WHERE w.sessionId = :sessionId AND w.workflowStart IS NOT NULL AND w.workflowEnd IS NOT NULL")
    List<Object[]> findEndedTimesBySessionId(@Param("sessionId") String sessionId);

    /** 부모들이 띄운 하위 — {@code (부모 id, 자식 id)} 쌍. */
    @Query("SELECT w.parentWorkflowId, w.workflowId FROM Workflow w WHERE w.parentWorkflowId IN :parentIds")
    List<Object[]> findChildIdsOf(@Param("parentIds") List<String> parentIds);

    /**
     * 한 session 의 waiting 상태 workflow 조회 (chat resume 분기 판단용).
     * 한 session 은 최대 1개의 waiting workflow 만 가짐.
     */
    Optional<Workflow> findFirstBySessionIdAndWorkflowStatus(String sessionId,
            WorkflowStatus workflowStatus);

    /**
     * 한 session 의 모든 active workflow (cancel-and-replace 대상 식별용).
     */
    List<Workflow> findBySessionIdAndWorkflowStatusIn(String sessionId,
            List<WorkflowStatus> statuses);

    /** 한 session 에 {@code endedAfter} 뒤에 끝난 turn 이 있는지 — session 중단이 막 끝난 turn 에 늦게 닿았는지 가른다. */
    boolean existsBySessionIdAndWorkflowEndAfter(String sessionId, LocalDateTime endedAfter);

    /** 한 session 안의 turn 을 일어난 순서대로 — 운영자 콘솔의 session 상세가 그린다. */
    List<Workflow> findBySessionIdOrderByWorkflowStartAsc(String sessionId);

    /**
     * 상태 조건부 전이 — {@code from} 일 때만 {@code to} 로 바꾸고 바뀐 행 수를 돌려준다.
     *
     * <p>계약: 같은 turn 을 두 실행이 동시에 이어받는 것을 막는 유일한 장치다. 성공(=1)은 정확히
     * 한 호출에만 돌아간다. 벌크 UPDATE 라 영속성 컨텍스트를 우회하므로 flush/clear 를 붙인다.
     */
    @Transactional
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("UPDATE Workflow w SET w.workflowStatus = :to, w.workflowEnd = :endedAt "
         + "WHERE w.workflowId = :workflowId AND w.workflowStatus = :from")
    int compareAndSetStatus(@Param("workflowId") String workflowId,
                            @Param("from") WorkflowStatus from,
                            @Param("to") WorkflowStatus to,
                            @Param("endedAt") LocalDateTime endedAt);

    /**
     * 대기 turn 을 재개로 가져오며 owner 를 가져온 인스턴스로 옮긴다 — {@link #compareAndSetStatus} 와 같은 조건부
     * UPDATE 라 성공(=1)은 정확히 한 호출에만 돌아간다.
     */
    @Transactional
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("UPDATE Workflow w SET w.workflowStatus = :to, w.workflowEnd = null, w.ownerInstance = :owner, "
         + "w.ownerBootId = :boot WHERE w.workflowId = :workflowId AND w.workflowStatus = :from")
    int claim(@Param("workflowId") String workflowId, @Param("from") WorkflowStatus from,
              @Param("to") WorkflowStatus to, @Param("owner") String owner, @Param("boot") String boot);

    /**
     * 제출된 workflow 를 실행으로 가져온다 — 시작 시각도 지금으로 옮긴다. 제출 때 찍힌 시각을 두면 오래 줄 선 workflow 가 가져간
     * 직후 다른 인스턴스의 점검에 죽은 것(마지막 저장이 오래됨)으로 읽힌다. 조건부 UPDATE 라 성공(=1)은 한 호출에만 돌아간다.
     */
    @Transactional
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("UPDATE Workflow w SET w.workflowStatus = :to, w.workflowStart = :startedAt, w.ownerInstance = :owner, "
         + "w.ownerBootId = :boot WHERE w.workflowId = :workflowId AND w.workflowStatus = :from")
    int claimSubmitted(@Param("workflowId") String workflowId, @Param("from") WorkflowStatus from,
                       @Param("to") WorkflowStatus to, @Param("owner") String owner, @Param("boot") String boot,
                       @Param("startedAt") LocalDateTime startedAt);

    /**
     * 죽은 owner 의 turn 을 가져온다 — owner 쌍이 지금도 ({@code oldOwner}, {@code oldBoot}) 일 때만 옮긴다. {@link #claim} 과 같은
     * 조건부 UPDATE 라 같은 owner 를 두고 동시에 온 호출 중 한 곳만 1 을 받는다(두 호출의 새 owner 쌍이 서로 다를 때).
     */
    @Transactional
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("UPDATE Workflow w SET w.ownerInstance = :newOwner, w.ownerBootId = :newBoot "
         + "WHERE w.workflowId = :workflowId AND w.workflowStatus = :status AND w.ownerInstance = :oldOwner "
         + "AND w.ownerBootId = :oldBoot")
    int takeOver(@Param("workflowId") String workflowId, @Param("status") WorkflowStatus status,
                 @Param("oldOwner") String oldOwner, @Param("oldBoot") String oldBoot,
                 @Param("newOwner") String newOwner, @Param("newBoot") String newBoot);

    /** boot id 를 적지 않은 옛 행을 가져온다 — {@link #takeOver} 와 같은 계약. */
    @Transactional
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("UPDATE Workflow w SET w.ownerInstance = :newOwner, w.ownerBootId = :newBoot "
         + "WHERE w.workflowId = :workflowId AND w.workflowStatus = :status AND w.ownerInstance = :oldOwner "
         + "AND w.ownerBootId IS NULL")
    int takeOverBootless(@Param("workflowId") String workflowId, @Param("status") WorkflowStatus status,
                         @Param("oldOwner") String oldOwner, @Param("newOwner") String newOwner,
                         @Param("newBoot") String newBoot);

    /** owner 를 적지 않고 남은 옛 행을 가져온다 — {@link #takeOver} 와 같은 계약. */
    @Transactional
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("UPDATE Workflow w SET w.ownerInstance = :newOwner, w.ownerBootId = :newBoot "
         + "WHERE w.workflowId = :workflowId AND w.workflowStatus = :status AND w.ownerInstance IS NULL")
    int takeOverUnowned(@Param("workflowId") String workflowId, @Param("status") WorkflowStatus status,
                        @Param("newOwner") String newOwner, @Param("newBoot") String newBoot);

    List<Workflow> findByWorkflowStatusAndWorkflowTypeIn(WorkflowStatus status, Collection<String> types);

    /**
     * {@code owner} 가 owner 이되 boot id 가 {@code boot} 가 아니고, {@code startedBefore}(이 process 가 뜬 시각) 이전에 시작해 아직
     * {@code status} 인 turn — 이전 process 의 잔존물이다. 이 process 가 재개로 가져간 옛 turn 은 시작 시각이 옛것이어도 빠진다.
     */
    @Query("SELECT w.workflowId FROM Workflow w WHERE w.ownerInstance = :owner "
         + "AND (w.ownerBootId IS NULL OR w.ownerBootId <> :boot) AND w.workflowStatus = :status "
         + "AND w.workflowStart < :startedBefore AND (w.workflowType IS NULL OR w.workflowType IN :types) "
         + "ORDER BY w.workflowStart")
    List<String> findIdsByOwnerStatusStartedBefore(@Param("owner") String owner,
                                                   @Param("boot") String boot,
                                                   @Param("status") WorkflowStatus status,
                                                   @Param("startedBefore") LocalDateTime startedBefore,
                                                   @Param("types") List<String> types);

    /** {@code startedBefore} 이전에 시작해 아직 {@code status} 인 turn 의 id. type 이 비어 있는 옛 행도 NL2SQL 진입으로 본다. */
    @Query("SELECT w.workflowId FROM Workflow w WHERE w.workflowStatus = :status AND w.workflowStart < :startedBefore "
         + "AND (w.workflowType IS NULL OR w.workflowType IN :types) ORDER BY w.workflowStart")
    List<String> findIdsByStatusStartedBefore(@Param("status") WorkflowStatus status,
                                              @Param("startedBefore") LocalDateTime startedBefore,
                                              @Param("types") List<String> types);

    /** {@link #findIdsByStatusStartedBefore} 와 같되 type 이 비어 있는 옛 행(사람의 질의)은 넣지 않는다. */
    @Query("SELECT w.workflowId FROM Workflow w WHERE w.workflowStatus = :status AND w.workflowStart < :startedBefore "
         + "AND w.workflowType IN :types ORDER BY w.workflowStart")
    List<String> findIdsByStatusStartedBeforeOfTypes(@Param("status") WorkflowStatus status,
                                                     @Param("startedBefore") LocalDateTime startedBefore,
                                                     @Param("types") List<String> types);

    /**
     * 한 session 의 완료된 turn workflow 를 최신순 — chat history 재구성용
     * (quvi trace 가 history 의 authoritative source).
     * workflow_type 조건 없이 sessionId + completed 로만 추린다
     */
    List<Workflow> findBySessionIdAndWorkflowStatusInOrderByWorkflowStartDesc(
            String sessionId, List<WorkflowStatus> statuses, Pageable pageable);
}
