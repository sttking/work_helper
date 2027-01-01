package com.daquv.quvi.service.report;

import com.daquv.quvi.service.canvas.CanvasVirtualFs;
import com.daquv.quvi.dto.report.ChipDeleteImpactDto;
import com.daquv.quvi.dto.report.ReportAccessView;
import com.daquv.quvi.dto.report.ReportDetailResponse;
import com.daquv.quvi.dto.report.ReportSaveRequest;
import com.daquv.quvi.dto.report.ReportSummaryResponse;
import com.daquv.quvi.dto.report.ReportShareCandidate;
import com.daquv.quvi.dto.report.DatasetInfo;
import com.daquv.quvi.entity.Report;
import com.daquv.quvi.entity.ReportVisibility;
import com.daquv.quvi.entity.TextStoreEntityType;
import com.daquv.quvi.entity.User;
import com.daquv.quvi.entity.Workflow;
import com.daquv.quvi.entity.WorkflowType;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.exception.ExceptionMessage;
import com.daquv.quvi.repository.ReportRepository;
import com.daquv.quvi.repository.DashboardConfigRepository;
import com.daquv.quvi.repository.ReportAutoRefreshRepository;
import com.daquv.quvi.repository.UserRepository;
import com.daquv.quvi.repository.WorkflowRepository;
import com.daquv.quvi.service.SettingService;
import com.daquv.quvi.service.universe.UniverseShareGate;
import com.daquv.quvi.service.sl.SemanticAccessRuleService;
import com.daquv.quvi.service.TextStoreService;
import com.daquv.quvi.service.savedsql.SavedSqlBindingService;
import com.daquv.quvi.service.mcp.server.McpDataEndpointService;
import com.daquv.quvi.service.mcp.server.McpDataEndpointStore;
import com.daquv.quvi.service.workspace.WorkspaceHtmlData;
import com.daquv.quvi.service.user.UserDeletionParticipant;
import com.daquv.quvi.service.user.UserNameService;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.BooleanSupplier;
import java.util.function.Supplier;
import java.util.stream.Stream;
import java.util.function.Function;
import java.util.stream.Collectors;

@Slf4j
@Service
@RequiredArgsConstructor
public class ReportCrudService implements UserDeletionParticipant {

    // 가져오기·내보내기도 이 목록과 아래 writer 를 쓴다 — 따로 두면 번들이 읽고 쓰는 칸이 저장과 어긋난다.
    static final List<String> TEXT_FIELDS = List.of(
            "userQuestion", "sqlQuery", "columnMetadata",
            "formatFieldsJson", "templateSource", "datasetsJson"
    );

    private static final List<String> DATASET_FIELDS = List.of(
            "userQuestion", "sqlQuery", "columnMetadata", "datasetsJson"
    );

    private final ReportRepository reportRepository;
    private final DashboardConfigRepository dashboardConfigRepository;
    private final ReportAutoRefreshRepository autoRefreshRepository;
    private final TextStoreService textStoreService;
    private final ReportDataStorageService dataStorageService;
    private final ObjectMapper objectMapper;
    private final SavedSqlBindingService savedSqlBindingService;
    private final SettingService settingService;
    private final UserRepository quviUserRepository;
    private final UserNameService userNameService;
    // 이 범위가 권한 셰이핑을 쓰나 — 공유 보고서를 여는 사람 권한으로 다시 돌릴지의 게이트.
    private final SemanticAccessRuleService semanticAccessRuleService;
    private final UniverseShareGate universeShareGate;
    private final WorkflowRepository workflowRepository;
    private final ReportAccessPolicy accessPolicy;
    private final ReportDocumentRecorder documentRecorder;
    private final ReportVersionService versionService;
    private final ReportShareTargets shareTargets;
    // MCP 서버가 꺼진 배포에는 서비스가 없다 — 켜져 있던 동안 만든 endpoint 는 store 가 그대로 지운다.
    private final ObjectProvider<McpDataEndpointService> dataEndpoints;
    private final McpDataEndpointStore endpointStore;

    @Transactional
    public Report save(ReportSaveRequest request, String userId) {
        Set<Long> referenced = requireReportOwnedBookmarks(request, userId, null, Set.of());
        Report report = Report.builder()
                .userId(userId)
                .universeId(settingService.requireUniverseIdOf(userId))
                .title(request.getTitle())
                .bookmarkId(request.getBookmarkId())
                .build();
        Report saved = reportRepository.save(report);
        referenced.forEach(id -> savedSqlBindingService.recordMadeByReport(id, saved.getReportId()));
        Map<String, String> written = writeTextFields(saved.getReportId(), request, saved.getBookmarkId());
        versionService.afterWrite(saved, ReportVersionService.Trigger.SAVE, true, written);
        // 이 문서를 만든 턴에 적는다 — 운영자 화면이 그 턴 상세에서 보고서로
        // 건너가는 손잡이다. 보고서 행에 적지 않는 것은 호출 식별자가 data 의 속성이 되지 않게 하려는 것이다.
        // 여기서만 적는다 — 이후 수정의 턴에 옮겨 적으면 어제 열어 본 발화 상세에 있던 것이 오늘 사라진다.
        documentRecorder.recordMade(verifiedCreatingTurn(request.getWorkflowId(), userId), saved.getReportId());

        return saved;
    }

    /**
     * 브라우저가 실어 온 턴 id 를 그대로 믿지 않는다 — 이 칸은 운영자 화면이 "이 턴이 만든 문서"
     * 라고 <b>단언</b>하는 근거라, 남의 턴·없는 턴·보고서가 아닌 턴이 적히면 화면이 사실이 아닌
     * 말을 하게 된다(남의 발화 상세에 내가 고른 제목의 카드가 선다). 실어 온 값은 저장하는
     * 사람 자신의 REPORT 턴일 때만 남긴다.
     *
     * <p>어긋나면 저장을 막지 않고 빈 칸으로 둔다 — 손잡이 하나 때문에 사용자가 방금 만든
     * 문서를 잃는 편이 더 나쁘고, 손잡이가 없는 보고서는 이미 정상 상태다(가져오기·복사).
     */
    private String verifiedCreatingTurn(String workflowId, String userId) {
        if (workflowId == null || workflowId.isBlank()) {
            return null;
        }
        return workflowRepository.findByWorkflowId(workflowId)
                .filter(w -> Objects.equals(w.getUserId(), userId))
                .filter(w -> WorkflowType.REPORT.equals(w.getWorkflowType()))
                .map(Workflow::getWorkflowId)
                .orElseGet(() -> {
                    log.warn("보고서 저장이 실어 온 턴이 그 사람의 보고서 턴이 아니다 — 손잡이 생략"
                            + " (workflowId={}, userId={})", workflowId, userId);
                    return null;
                });
    }

    /**
     * 지금 선 Universe 에서 이 사람에게 보이는 것 — 자기 것과 범위에 열린 것.
     *
     * <p>공용을 앞에 세운다(저장 SQL 목록과 같다). 시간순으로 섞으면 목록이 자란 뒤 범위가 함께
     * 보라고 올려 둔 것이 개인 보고서 사이에 묻힌다.
     *
     * <p>이 목록에는 자리를 정하는 축이 하나 더 있다 — ★ 기본 보고서를 맨 위로 고정하는 것은
     * 화면(sidebar-reports.js)이 이 순서 위에 얹는다. 그래서 최종 순서는 ★ → 공용 → 나머지이고,
     * 두 축이 같은 항목을 두고 다투지 않는다.
     */
    public List<ReportSummaryResponse> list(ReportActor actor) {
        String userId = actor.userId();
        Long universeId = settingService.universeIdOf(userId);
        if (universeId == null) {
            return List.of();
        }
        List<Report> reports = new ArrayList<>(accessPolicy.listReadable(userId, actor.operator()));
        // 안정 정렬이라 각 무리 안에서는 쿼리가 준 최신순이 그대로 남는다.
        reports.sort(Comparator.comparingInt(
                (Report r) -> r.isShared() ? 0 : 1));
        // userQuestion 은 text_store(CUSTOM_REPORT) 로 이전됨 — 목록 표시용으로 batch read.
        List<String> ids = reports.stream()
                .map(r -> String.valueOf(r.getReportId())).collect(Collectors.toList());
        Map<String, String> userQuestions = ids.isEmpty()
                ? Collections.emptyMap()
                : textStoreService.readBatch(TextStoreEntityType.CUSTOM_REPORT, ids, "userQuestion");
        // 질문과 연결은 dataset 의 것이다(CR-I12) — 목록은 dataset 목록에서 읽고, 목록이 빈 옛 보고서만 행의 칸을 읽는다(CR-I18).
        // 행의 칸은 N 개 중 하나를 대표로 고른 투영이라, 거기서 읽으면 뒤에 더한 dataset 의 질문은 검색되지 않는다.
        Map<String, String> datasetsJsons = ids.isEmpty()
                ? Collections.emptyMap()
                : textStoreService.readBatch(TextStoreEntityType.CUSTOM_REPORT, ids, "datasetsJson");
        Map<String, String> ownerNames = userNameService.namesOrIds(
                reports.stream().map(Report::getUserId).toList());
        // 범위 판정은 행마다 같다 — 한 번만 재고 돌려 쓴다.
        boolean accessRulesInUniverse = reports.stream().anyMatch(r -> !Objects.equals(r.getUserId(), userId))
                && semanticAccessRuleService.hasRulesInUniverse(universeId);
        return reports.stream()
                .map(r -> {
                    String id = String.valueOf(r.getReportId());
                    List<Map<String, Object>> datasets = parseDatasets(datasetsJsons.get(id), r.getReportId()).stream()
                            .filter(Objects::nonNull).toList();
                    return ReportSummaryResponse.builder()
                            .reportId(r.getReportId())
                            .title(r.getTitle())
                            .userQuestion(datasets.isEmpty() ? userQuestions.get(id) : questionsOf(datasets))
                            .createdAt(r.getCreatedAt())
                            .hasBookmark(datasets.isEmpty() ? r.getBookmarkId() != null
                                    : datasets.stream().anyMatch(d -> bookmarkIdOf(d) != null))
                            .access(accessViewOf(r, actor, ownerNames::get, () -> accessRulesInUniverse))
                            .build();
                })
                .collect(Collectors.toList());
    }

    public ReportDetailResponse getDetail(Long reportId, ReportActor actor) {
        return toDetailResponse(requireVisible(reportId, actor), actor, TEXT_FIELDS);
    }

    /**
     * {@link #getDetail} 과 같은 게이트로 열되 dataset 칸({@code userQuestion}·{@code sqlQuery}·{@code columnMetadata}·
     * {@code datasetsJson})과 {@code bookmarkId} 만 싣는다 — 그 밖의 필드와 {@code access} 는 null 이다.
     */
    public ReportDetailResponse getDatasetFields(Long reportId, ReportActor actor) {
        // 공유 보고서를 여는 사람의 칸은 /rows page 마다 확인한다 — 그때마다 본문(templateSource)까지 읽지 않는다.
        Report report = requireVisible(reportId, actor);
        Map<String, String> fields = textStoreService.readBatchMultiField(
                        TextStoreEntityType.CUSTOM_REPORT, List.of(String.valueOf(reportId)), DATASET_FIELDS)
                .getOrDefault(String.valueOf(reportId), Collections.emptyMap());
        return ReportDetailResponse.builder()
                .reportId(report.getReportId())
                .userQuestion(fields.get("userQuestion"))
                .sqlQuery(fields.get("sqlQuery"))
                .columnMetadata(fields.get("columnMetadata"))
                .datasetsJson(fields.get("datasetsJson"))
                .bookmarkId(report.getBookmarkId())
                .build();
    }

    /**
     * 쓰기 게이트. 운영자는 그 범위의 남의 보고서까지 지난다 — 고객이 못 하는 편집(칩·소스)을 대신
     * 해 주는 자리가 이것이다.
     *
     * <p><b>돌려주는 소유자로 이어서 쓴다.</b> 게이트를 지난 뒤의 소유 축(bookmark·text_store·저장되는
     * 행)은 전부 이 보고서의 소유자이지 부른 사람이 아니다 — {@link ReportAccessPolicy} 참조.
     */
    public Report requireWritable(Long reportId, ReportActor actor) {
        return accessPolicy.requireWritable(reportId, actor.userId(), actor.operator(), actor.universeId());
    }

    /**
     * 이 사람이 이 보고서를 열면 <b>그 사람 권한으로 다시 조회</b>되나.
     *
     * <p>세 조건이 모두 맞을 때만 참이다 — 남의 것이고, 공유돼 있고(범위 전체든 지정이든), 그 범위가 권한 셰이핑을
     * 실제로 쓴다. 셋째를 묻는 이유는 규칙 없는 배포에서는 누가 돌려도 같은 행이 나와서, 재실행이
     * 값은 없고 비용만 있기 때문이다(열 때마다 SQL 이 도는 것과 저장된 행을 읽는 것의 차이).
     *
     * <p>이 판정이 한 자리에 있어야 하는 이유: 행을 어느 칸에서 읽을지와 화면이 어느 문장을 세울지가
     * 같은 답을 써야 한다. 갈리면 "내 권한으로 조회됐다" 고 적힌 화면이 남의 행을 보이게 된다.
     */
    public boolean needsViewerExecution(Report report, String userId) {
        return report != null && needsViewerExecution(report, userId,
                () -> semanticAccessRuleService.hasRulesInUniverse(report.getUniverseId()));
    }

    // 범위 판정은 마지막에 묻는다 — 목록은 한 번 잰 값을 넘기고, 상세는 앞의 두 조건이 맞을 때만 잰다.
    private static boolean needsViewerExecution(Report report, String userId, BooleanSupplier accessRulesInUniverse) {
        return !Objects.equals(report.getUserId(), userId)
                && report.isShared()
                && accessRulesInUniverse.getAsBoolean();
    }

    /**
     * 목록 행과 상세가 싣는 소유·공유 축의 유일한 출처 — 두 응답이 같은 보고서를 두고 다른 말을 하지 않게
     * 여기서만 만든다. {@code ownerNames} 는 남의 보고서일 때만 불린다.
     */
    private ReportAccessView accessViewOf(Report report, ReportActor actor,
                                          Function<String, String> ownerNames,
                                          BooleanSupplier accessRulesInUniverse) {
        String userId = actor.userId();
        boolean mine = Objects.equals(report.getUserId(), userId);
        return new ReportAccessView(
                report.isShared(),
                shareScopeOf(report),
                mine,
                // 남의 것을 열었는데 고칠 수 있는 상태 — 화면이 이것을 모르면 편집 버튼을 감춘 채
                // 열거나(대리 편집이 안 됨), 감추지 않은 채 열어 저장에서야 거절한다.
                accessPolicy.canWrite(report, userId, actor.operator()),
                mine ? null : report.getUserId(),
                mine ? null : ownerNames.apply(report.getUserId()),
                needsViewerExecution(report, userId, accessRulesInUniverse));
    }

    /**
     * 이 사람에게 보이는 보고서를 집어온다. 못 보는 것은 <b>없는 것</b>으로 떨어진다 — 남의 개인
     * 보고서가 있다는 사실 자체를 알려주지 않는다.
     */
    public Report requireVisible(Long reportId, ReportActor actor) {
        return accessPolicy.requireReadable(reportId, actor.userId(), actor.operator(), actor.universeId());
    }

    /**
     * 이 보고서를 범위 전체에 연다. 이후 그 범위에 선 사람의 목록에 함께 뜨지만, 그들에게는
     * <b>읽기로만</b> 열린다 — 고치려는 사람은 자기 것으로 복사해 간다
     * ({@code ReportExportImportService#copyReport}).
     *
     * <p><b>남의 보고서도 제자리에서 올린다.</b> 범위 전체에 올릴 수 있는 사람은 운영자뿐이고 그 밖의 사람은 자기
     * 것도 못 올리므로, 여기서 남의 것을 막아도 공개 여부의 결정이 그 사람에게 돌아가지 않는다 —
     * 운영자가 사본을 떠서 자기 이름으로 올리는 것으로 바뀔 뿐이고, 그 사본은 소유자가 원본을
     * 고치는 동안 공용 목록에서 조용히 낡는다. 제자리로 올리면 행이 하나라 늘 최신이고, 소유자는
     * 자기 목록에서 공유 배지를 보고 스스로 내릴 수 있다({@link #unshare}) — 사본은 그 둘 다 없다.
     *
     * <p>소유 축의 폭({@link ReportActor})을 인자로 받지 않는 것은 의도다: 역할은 요청이 실어 온
     * 값이 아니라 저장된 신원에서 읽어야 하고({@link UniverseShareGate}), 여기서는 바로 위
     * {@link #requireSharer} 를 지난 사실이 그 답이다.
     */
    @Transactional
    public void share(Long reportId, String userId) {
        requireSharer(userId);
        Report report = requireWritable(reportId, ReportActor.operator(userId));
        report.shareToUniverse();
        // 범위 전체가 지정한 사람들을 덮는다 — 남겨 두면 내렸을 때 옛 목록이 되살아난다.
        shareTargets.clear(reportId);
    }

    /**
     * 지정한 계정에게만 읽기로 연다. 넘긴 목록이 <b>받는 사람 전부</b>다(더하기가 아니라 바꾸기) —
     * 비우면 개인으로 돌아간다. 범위 전체 공유를 여기로 바꾸면 그 폭이 좁아진다.
     *
     * <p>{@link #share} 와 달리 {@link #requireSharer} 를 거치지 않는다 — 게이트는 쓰기 폭
     * ({@code requireWritable}) 하나다. 받는 사람은 {@link #shareCandidates} 와 같은 집합이어야 하고,
     * 밖의 계정은 어차피 안 보이므로 저장을 거절해 그 자리에서 알게 한다.
     *
     * @return 저장된 받는 사람 목록 (정규화 — 공백·중복·소유자 자신은 빠진다)
     */
    @Transactional
    public List<String> shareToUsers(Long reportId, List<String> targetUserIds, ReportActor actor) {
        Report report = requireWritable(reportId, actor);
        List<String> targets = (targetUserIds == null ? List.<String>of() : targetUserIds).stream()
                .filter(Objects::nonNull)
                .map(String::trim)
                .filter(id -> !id.isEmpty() && !id.equals(report.getUserId()))
                .distinct()
                .toList();
        if (targets.isEmpty()) {
            revertToPersonal(report);
            return List.of();
        }
        requireMembers(report.getUniverseId(), targets);
        openTo(report, targets);
        return targets;
    }

    /**
     * 지정한 계정을 지금의 받는 사람에 <b>더한다</b>({@link #shareToUsers} 는 바꾼다). 알림이 보고서 링크를 실을 때 쓴다: 알림마다
     * 받는 곳이 다르고, 이미 열어 둔 사람을 알림 하나가 닫으면 안 된다.
     *
     * <p>이미 Universe 전체에 열린 보고서는 그대로 둔다 — 좁히지 않는다. 쓰기 폭은 {@link #shareToUsers} 와 같다(소유자).
     *
     * @return 저장된 받는 사람 목록. Universe 전체에 열린 보고서면 빈 목록(받는 사람 칸을 쓰지 않는다)
     */
    @Transactional
    public List<String> shareToUsersAdding(Long reportId, List<String> targetUserIds, ReportActor actor) {
        Report report = requireWritable(reportId, actor);
        if (report.resolveVisibility() == ReportVisibility.UNIVERSE) {
            return List.of();
        }
        List<String> current = report.resolveVisibility() == ReportVisibility.USERS ? shareTargets.read(reportId) : List.of();
        List<String> added = (targetUserIds == null ? List.<String>of() : targetUserIds).stream()
                .filter(Objects::nonNull)
                .map(String::trim)
                .filter(id -> !id.isEmpty() && !id.equals(report.getUserId()))
                .distinct()
                .toList();
        List<String> merged = Stream.concat(current.stream(), added.stream()).distinct().toList();
        if (merged.equals(current)) {
            return current;
        }
        // 새로 더하는 계정만 묻는다 — 받은 뒤 다른 Universe 로 옮겨 간 사람은 계정 삭제 때까지 목록에 남아,
        // 목록 전체를 물으면 그 한 사람이 새 계정을 모두 막는다. 남은 그 사람을 닫지도 않는다(더하기다).
        List<String> fresh = added.stream().filter(id -> !current.contains(id)).toList();
        requireMembers(report.getUniverseId(), fresh);
        report.shareToUsers();
        // 새 행만 넣는다 — 목록을 통째로 다시 쓰면 함께 더한 다른 쪽의 받는 사람을 지운다.
        shareTargets.add(reportId, fresh);
        dataStorageService.deleteViewerSnapshots(reportId);
        return shareTargets.read(reportId);
    }

    private void requireMembers(Long universeId, List<String> userIds) {
        Set<String> members = universeMembers(universeId).stream()
                .map(User::getUserId)
                .collect(Collectors.toSet());
        List<String> outside = userIds.stream().filter(id -> !members.contains(id)).toList();
        if (!outside.isEmpty()) {
            throw new BusinessException(ExceptionMessage.INVALID_INPUT,
                    "이 Universe 에 없는 계정입니다: " + String.join(", ", outside));
        }
    }

    private void openTo(Report report, List<String> targets) {
        report.shareToUsers();
        shareTargets.write(report.getReportId(), targets);
        // 빠진 사람의 칸이 남으면 다시 넣었을 때 그때 조회된 옛 행이 되살아난다.
        dataStorageService.deleteViewerSnapshots(report.getReportId());
    }

    @Override
    @Transactional
    public void purgeForUserDeletion(String userId) {
        purgeShareTargetForUserDeletion(userId);
        purgePersonalForUserDeletion(userId);
    }

    /**
     * 계정 삭제 때 그 id 를 모든 지정 공유의 받는 사람에서 뺀다 — 로그인 id 는 삭제 즉시 다시 쓸 수
     * 있어, 남겨 두면 같은 id 의 새 계정이 전 사람이 받던 보고서를 승계한다. 빼고 나서 받는 사람이
     * 비면 개인으로 돌아간다({@link #shareToUsers} 에 빈 목록을 넘긴 것과 같다).
     */
    private void purgeShareTargetForUserDeletion(String userId) {
        // 범위로 좁히지 않는다 — 받은 뒤 다른 Universe 로 옮겨 간 사람의 id 도 옛 범위의 받는 사람에 남아 있다.
        for (Long reportId : shareTargets.reportsSharedWith(userId)) {
            shareTargets.remove(reportId, userId);
            reportRepository.findById(reportId)
                    .filter(report -> report.resolveVisibility() == ReportVisibility.USERS)
                    .filter(report -> shareTargets.read(reportId).isEmpty())
                    .ifPresent(this::revertToPersonal);
        }
    }

    /**
     * 계정 삭제용 — 그 사람의 <b>개인</b> 보고서를 같은 사슬로 지운다. 공유된 것(범위 전체·지정)은 소유자 없이 남긴다:
     * 받는 사람들이 쓰고 있고, 소유를 넘기는 정책은 정하지 않았다. 남은 것은 지운 id 를 막아 새 계정이 승계하지 못하게 한다.
     */
    private void purgePersonalForUserDeletion(String userId) {
        for (Report report : reportRepository.findByUserId(userId)) {
            if (report.resolveVisibility() == ReportVisibility.PERSONAL) {
                cascadeDelete(report, false);
            }
        }
    }

    private void revertToPersonal(Report report) {
        report.makePersonal();
        shareTargets.clear(report.getReportId());
        dataStorageService.deleteViewerSnapshots(report.getReportId());
    }

    /**
     * 지정 공유에서 고를 수 있는 계정 — 부른 사람이 선 범위의 계정 전부(자기 자신은 빼고). 역할을
     * 묻지 않는다(운영자가 아닌 사람에게도 보인다). 함정: {@link #shareToUsers} 의 저장 검증과 같은 집합이어야 한다 —
     * 어느 한쪽만 넓히면 목록에서 고른 계정이 저장에서 거절된다.
     */
    public List<ReportShareCandidate> shareCandidates(String userId) {
        Long universeId = settingService.universeIdOf(userId);
        if (universeId == null) {
            return List.of();
        }
        return universeMembers(universeId).stream()
                .filter(u -> !Objects.equals(u.getUserId(), userId))
                .map(u -> new ReportShareCandidate(u.getUserId(),
                        u.getUserNm() == null || u.getUserNm().isBlank() ? null : u.getUserNm()))
                .toList();
    }

    /** 지정 공유가 받아들이는 계정 id 의 집합 — 다른 곳에서 같은 판정이 필요하면 이것을 쓴다(따로 만들면 집합이 갈라진다). */
    public Set<String> memberIds(Long universeId) {
        if (universeId == null) {
            return Set.of();
        }
        return universeMembers(universeId).stream().map(User::getUserId).collect(Collectors.toSet());
    }

    /** 그 범위에 선 계정 — 배정된 사람과, 그 범위가 배포 기본이면 배정이 빈 사람까지. */
    private List<User> universeMembers(Long universeId) {
        List<User> members = new ArrayList<>(quviUserRepository.findLiveByUniverseId(universeId));
        if (Objects.equals(universeId, settingService.deploymentDefaultUniverseId())) {
            members.addAll(quviUserRepository.findLiveUnassigned());
            members.sort(Comparator.comparing(User::getUserId));
        }
        return members;
    }

    /** 받는 사람 목록 — 고칠 수 있는 사람에게만. 받는 사람끼리는 서로를 모른다. */
    public List<String> shareTargets(Long reportId, ReportActor actor) {
        Report report = requireWritable(reportId, actor);
        return report.resolveVisibility() == ReportVisibility.USERS
                ? shareTargets.read(reportId) : List.of();
    }

    /**
     * 공유를 내린다(범위 전체든 지정이든) — 행은 소유자의 개인 보고서로 남는다.
     *
     * <p><b>Universe 공유는 여는 쪽보다 한 사람 넓다</b> — 올리는 것은 운영자뿐이지만 내리는 것은
     * 소유자도 한다(지정 공유는 여는 사람과 내리는 사람이 같다).
     * 소유자가 계정과 함께 사라져도 공유물은 목록에 남는데, 내리는 것까지 소유자에 묶으면 그것을
     * 치울 사람이 아무도 없다. 그래도 삭제로는 넓히지 않는다: 지우는 것은 되돌릴 수 없고, 내리는
     * 것은 다시 열면 된다.
     *
     * <p>내릴 것이 있는 것만 내린다 — 이미 개인인 보고서는 여기서 <b>없는 것</b>이다. 운영자가
     * 남의 개인 보고서를 볼 수 있게 된 지금도 이 순서를 유지하는 이유는, 내리기가 "무엇이 공용인가"
     * 를 묻는 표면으로 남아야 하기 때문이다.
     *
     * <p>내린 보고서를 자기 홈(대시보드)으로 걸어 둔 사람은 다음 진입에서 "보고서를 찾을 수 없다" 를
     * 만난다 — 참조를 대신 끊어주지 않는다. 다시 열면 그대로 돌아오는 상태라, 지우는 쪽이 더 크다.
     */
    @Transactional
    public void unshare(Long reportId, String userId) {
        Report report = reportRepository.findById(reportId)
                .orElseThrow(() -> new BusinessException(ExceptionMessage.NOT_FOUND));
        if (!Objects.equals(report.getUserId(), userId)) {
            // 역할 거절보다 읽기 판정이 먼저다 — 지정되지 않은 사람이 역할 거절을 받으면 그 거절이
            // 지정 공유된 보고서가 있다는 것을 알려준다.
            if (!report.isShared() || accessPolicy.readable(
                    reportId, userId, universeShareGate.isSharer(userId)).isEmpty()) {
                throw new BusinessException(ExceptionMessage.NOT_FOUND);
            }
            requireSharer(userId);
        }
        report.makePersonal();
        shareTargets.clear(reportId);
        // 사람 칸은 공유가 열려 있는 동안에만 뜻이 있다 — 내린 뒤 남겨 두면 다시 열었을 때 그때
        // 조회된 옛 행이 되살아난다.
        dataStorageService.deleteViewerSnapshots(reportId);
    }

    /**
     * 공유를 여는 역할인가. 이 목록은 범위 전원의 눈에 걸려서, 아무나 밀어 올릴 수 있으면 "공용" 이
     * 개인 메모의 합이 되고 그때는 다시 좁힐 방법이 없다. 역할 집합 자체는 저장 SQL 과 한 자리에서
     * 판정한다({@link UniverseShareGate}).
     *
     * <p>이 집합은 {@code AuthContext.hasUniverseAdminAccess()} 와 같아야 한다 — {@link #share} 가 이 게이트를
     * 지난 사실만으로 소유 축을 운영자 폭으로 열기 때문이다. 여기가 더 넓어지면 공유를 열 수 있는
     * 사람이 남의 보고서까지 집어 가게 된다.
     */
    private void requireSharer(String userId) {
        universeShareGate.requireSharer(userId,
                "보고서를 Universe 에 공유하는 것은 운영자만 할 수 있습니다.");
    }

    /**
     * commit 없는 순수 read — inUse 면 화면이 "빈 데이터로 그려진다" 는 확인을 받는다.
     *
     * @param templateSource 이 저장이 쓸 view spec(화면 상태). 저장된 본문으로 판정하면 소스 편집·Report Version
     *                       불러오기·Orchestrator draft 를 연 뒤의 저장과 어긋난다
     */
    public ChipDeleteImpactDto previewChipDelete(Long reportId, int datasetIdx, String templateSource,
                                                 ReportActor actor) {
        requireWritable(reportId, actor);
        if (datasetIdx < 0) {
            throw new BusinessException(ExceptionMessage.INVALID_INPUT, "잘못된 인덱스입니다.");
        }
        return ChipDeleteImpactDto.builder()
                .targetIndex(datasetIdx)
                .inUse(ChipUsageAnalyzer.countReferences(templateSource, datasetIdx) > 0)
                .build();
    }

    @Transactional
    public void updateTitle(Long reportId, ReportActor actor, String title) {
        Report report = requireWritable(reportId, actor);
        report.rename(title);
    }

    /** Report Version 에 남는 저장의 출처. */
    public enum SaveOrigin { OWNER, DELEGATED }

    /**
     * {@code actor} 는 게이트만 연다 — 대리 저장은 소유자로 풀린 뒤에 내려오므로 누가 시켰는지는 {@code origin} 으로 받는다.
     * actor 에서 끌어내면 대리 저장의 게이트가 부른 사람의 Universe 로 서게 된다.
     */
    @Transactional
    public Report update(Long reportId, ReportSaveRequest request, ReportActor actor, SaveOrigin origin) {
        return overwrite(requireWritable(reportId, actor), request, origin == SaveOrigin.OWNER);
    }

    private Report overwrite(Report report, ReportSaveRequest request, boolean byOwner) {
        // 이미 이 보고서에 앉아 있던 참조는 다시 묻지 않는다 — 입구가 생기기 전의 행이 저장을 못 하게 된다.
        Set<Long> added = requireReportOwnedBookmarks(request, report.getUserId(), report.getReportId(),
                referencedBookmarkIds(
                        parseDatasets(textStoreService.read(TextStoreEntityType.CUSTOM_REPORT,
                                String.valueOf(report.getReportId()), "datasetsJson"), report.getReportId()),
                        report.getBookmarkId()));
        added.forEach(id -> savedSqlBindingService.recordMadeByReport(id, report.getReportId()));
        versionService.beforeOverwrite(report);
        report.rename(request.getTitle());
        if (request.getBookmarkId() != null) {
            report.attachSavedSql(request.getBookmarkId());
        }
        // workflow_id 컬럼은 호출별 workflow 모델 도입 이후 의미 약화 — touch 안 함.
        Map<String, String> written = writeTextFields(report.getReportId(), request, report.getBookmarkId());
        versionService.afterWrite(report, ReportVersionService.Trigger.SAVE, byOwner, written);

        return report;
    }

    /**
     * Report Version 목록 — 고칠 수 있는 사람에게만. 공유로 읽기만 열린 사람에게는 없는 것이다: 불러오는 일은
     * 고치는 일이다.
     */
    @Transactional(readOnly = true)
    public List<ReportVersionService.VersionHead> versions(Long reportId, ReportActor actor) {
        return versionService.log(requireWritable(reportId, actor).getReportId());
    }

    @Transactional(readOnly = true)
    public ReportVersionService.Definition version(Long reportId, long versionId, ReportActor actor) {
        return versionService.read(requireWritable(reportId, actor).getReportId(), versionId);
    }

    @Transactional
    public void delete(Long reportId, ReportActor actor) {
        cascadeDelete(requireWritable(reportId, actor), false);
    }

    /**
     * @param keepEndpoints 참이면 이 보고서만 끼운 Data Endpoint 도 지우지 않는다 — 부른 쪽이 그것을 아직 다른 곳(옮긴 앱)에서
     *                      부른다고 밝힌 것이다
     */
    @Transactional
    public void delete(Long reportId, ReportActor actor, boolean keepEndpoints) {
        cascadeDelete(requireWritable(reportId, actor), keepEndpoints);
    }

    /** 해체 요약이 읽는 수 — 소유자를 가리지 않는다. */
    @Transactional(readOnly = true)
    public long countInUniverse(Long universeId) {
        return universeId == null ? 0 : reportRepository.findByUniverseId(universeId).size();
    }

    /**
     * 범위 해체용 — 소유자를 묻지 않고 그 범위의 리포트를 <b>같은 사슬로</b> 지운다. 소유자 검사가
     * 빠진 자리는 호출자(범위 해체)가 이미 범위 하나를 통째로 지우기로 결정한 지점이다.
     *
     * <p>멱등 — 이미 빈 범위면 no-op.
     */
    @Transactional
    public void deleteReportsInUniverse(Long universeId) {
        if (universeId == null) return;
        for (Report report : reportRepository.findByUniverseId(universeId)) {
            cascadeDelete(report, false);
        }
    }

    private void cascadeDelete(Report report, boolean keepEndpoints) {
        Long reportId = report.getReportId();
        // bookmark GC (bookmark 는 report 전용 — 결정 2026-06-30): report 가 소유한 chip bookmark 를 모두
        // 정리. cross-report 공유는 없음(생성·import 모두 새 bookmark, 복제 경로 없음 — 코드 검증). datasetsJson
        // text_store 가 삭제되기 전에 id 를 먼저 수집한다.
        Set<Long> bookmarkIds = referencedBookmarkIds(
                parseDatasets(textStoreService.read(TextStoreEntityType.CUSTOM_REPORT,
                        String.valueOf(reportId), "datasetsJson"), reportId),
                report.getBookmarkId());
        List<String> endpointIds = keepEndpoints ? List.of() : embeddedEndpointIds(reportId);
        // 참조무결성은 app 소유 — 자식(dashboard_config)을 명시 정리, DB FK cascade 의존 금지.
        dashboardConfigRepository.deleteByReportId(reportId);
        autoRefreshRepository.deleteByReportId(reportId);
        shareTargets.clear(reportId);
        textStoreService.deleteByEntity(TextStoreEntityType.CUSTOM_REPORT, String.valueOf(reportId));
        versionService.purge(reportId);
        dataStorageService.deleteByReport(reportId);
        reportRepository.delete(report);
        bookmarkIds.forEach(bookmarkId -> savedSqlBindingService.deleteInternal(bookmarkId, report.getUserId(), reportId));
        deleteEndpointsLeftBy(report, endpointIds);
    }

    // 저장한 보고서는 endpoint 의 SQL 을 자기 dataset 으로 옮겨 두고 그것을 다시 돌린다 — 보고서가 지워지면 endpoint 는 주인의
    // 한도만 차지한다. 같은 주인의 다른 보고서에 끼워 있는 것은 그 보고서가 지워질 때 지운다.
    private void deleteEndpointsLeftBy(Report report, List<String> endpointIds) {
        if (endpointIds.isEmpty()) {
            return;
        }
        McpDataEndpointService endpoints = dataEndpoints.getIfAvailable();
        Long reportId = report.getReportId();
        String owner = report.getUserId();
        Runnable task = () -> {
            Supplier<Set<String>> stillEmbedded = () -> {
                Set<String> embedded = new HashSet<>();
                for (Report other : reportRepository.findByUserId(owner)) {
                    if (!Objects.equals(other.getReportId(), reportId)) {
                        embedded.addAll(embeddedEndpointIds(other.getReportId()));
                    }
                }
                return embedded;
            };
            // 서버가 꺼져 있으면 endpoint 를 만들고 고치는 쪽이 없어 주인의 줄이 필요 없다.
            List<String> deleted = endpoints != null
                    ? endpoints.deleteLeftByReport(owner, endpointIds, stillEmbedded)
                    : endpointStore.deleteLeftByReport(owner, endpointIds, stillEmbedded);
            if (!deleted.isEmpty()) {
                log.info("보고서 {} 를 지우며 Data Endpoint {} 를 지웠다 (owner={})", reportId, deleted, owner);
            }
        };
        if (!TransactionSynchronizationManager.isSynchronizationActive()) {
            task.run();
            return;
        }
        // endpoint 지우기는 주인의 줄 안에서 제 트랜잭션으로 commit 한다 — 보고서 삭제의 트랜잭션이 열린 채 부르면 새 트랜잭션이
        // 그 트랜잭션이 쥔 잠금을 기다릴 수 있고, 보고서 삭제가 rollback 되어도 endpoint 는 이미 지워져 있다.
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override
            public void afterCommit() {
                try {
                    task.run();
                } catch (RuntimeException e) {
                    // 보고서는 이미 지워졌다 — 던지면 지운 보고서가 실패로 뜬다. 남은 endpoint 는 주인이 DeleteDataEndpoint 로 지운다.
                    log.warn("보고서 {} 를 지운 뒤 Data Endpoint 를 지우지 못했다 (owner={}, endpointIds={})", reportId, owner,
                            endpointIds, e);
                }
            }
        });
    }

    private List<String> embeddedEndpointIds(Long reportId) {
        String source = textStoreService.read(TextStoreEntityType.CUSTOM_REPORT, String.valueOf(reportId), "templateSource");
        if (source == null || source.isBlank()) {
            return List.of();
        }
        return WorkspaceHtmlData.endpointIdsOf(CanvasVirtualFs.fromSerialized(source).snapshot().get("index.html"));
    }

    // ===== bookmark GC helpers (bookmark 는 report 전용 — cross-report 공유 없음, intra-report flat 미러만, 코드 검증) =====

    /** datasetsJson 문자열 → dataset map 리스트 (null/빈/파싱실패 시 빈 리스트). */
    /** dataset 들의 질문 — 목록 표시와 검색이 쓴다. 질문이 하나도 없으면 null. */
    private static String questionsOf(List<Map<String, Object>> datasets) {
        String joined = datasets.stream()
                .map(d -> d.get("userQuestion") instanceof String q ? q.strip() : null)
                .filter(q -> q != null && !q.isEmpty())
                .distinct()
                .collect(Collectors.joining(" / "));
        return joined.isEmpty() ? null : joined;
    }

    private List<Map<String, Object>> parseDatasets(String datasetsJson, Long reportId) {
        if (datasetsJson == null || datasetsJson.isEmpty()) return List.of();
        try {
            List<Map<String, Object>> parsed = objectMapper.readValue(datasetsJson, new TypeReference<>() {});
            return parsed != null ? parsed : List.of();
        } catch (Exception e) {
            log.warn("datasetsJson 파싱 실패 (bookmark GC) — skip (reportId={})", reportId, e);
            return List.of();
        }
    }

    private Long bookmarkIdOf(Map<String, Object> dataset) {
        if (dataset == null) return null;
        Object v = dataset.get("bookmarkId");
        if (v == null) return null;
        // 저장은 datasetsJson 을 DatasetInfo 로 다시 읽어 쓴다 — "123" 같은 문자열도 거기서 Long 참조가 되므로 같은 mapper 의 변환으로 읽어 문 앞에서 놓치지 않는다.
        try {
            return objectMapper.convertValue(v, Long.class);
        } catch (IllegalArgumentException e) {
            return null; // 변환되지 않는 값은 저장 단계의 DatasetInfo 읽기가 거절한다
        }
    }

    /** report 안에서 현재 참조 중인 bookmarkId 집합 (flat 미러 + 각 dataset). */
    private Set<Long> referencedBookmarkIds(List<Map<String, Object>> datasets, Long flatBookmarkId) {
        Set<Long> ids = new HashSet<>();
        if (flatBookmarkId != null) ids.add(flatBookmarkId);
        for (Map<String, Object> ds : datasets) {
            Long id = bookmarkIdOf(ds);
            if (id != null) ids.add(id);
        }
        return ids;
    }

    /**
     * 요청이 실어 온 bookmark 참조(flat·datasetsJson 의 각 dataset)는 저장하는 보고서 소유자의, <b>이
     * 보고서가 만든</b> 보고서 생성물일 때만 받는다 — 서버가 이 저장 직전에 만든 것(coordinator)이
     * 그렇다. 남의 행·사용자 저장물·다른 보고서가 만든 id 가 앉으면 이 보고서를 지울 때 그것이 함께
     * 지워진다.
     *
     * @param reportId 신규 저장이면 {@code null}
     * @return 이번에 새로 받은 참조 — 호출자가 보고서 id 가 정해진 뒤 만든 이로 기록한다
     */
    private Set<Long> requireReportOwnedBookmarks(ReportSaveRequest request, String ownerUserId,
                                                  Long reportId, Set<Long> alreadyReferenced) {
        Set<Long> ids = referencedBookmarkIds(parseDatasets(request.getDatasetsJson(), reportId), request.getBookmarkId());
        ids.removeAll(alreadyReferenced);
        ids.forEach(id -> savedSqlBindingService.requireReportOwned(id, ownerUserId, reportId));
        return ids;
    }

    /** @return 쓴 칸 중 {@link ReportVersionService#FIELDS} 의 값 — Report Version 이 다시 읽지 않고 받는다 */
    private Map<String, String> writeTextFields(Long reportId, ReportSaveRequest request, Long bookmarkId) {
        return writeTextFields(textStoreService, objectMapper, reportId, request, bookmarkId);
    }

    // static — 가져오기가 이 bean 을 거치지 않고 같은 writer 로 쓴다.
    static Map<String, String> writeTextFields(TextStoreService textStoreService, ObjectMapper objectMapper,
                                               Long reportId, ReportSaveRequest request, Long bookmarkId) {
        String id = String.valueOf(reportId);
        Map<String, String> written = new HashMap<>();
        written.put("userQuestion", request.getUserQuestion());
        written.put("sqlQuery", request.getSqlQuery());
        written.put("columnMetadata", request.getColumnMetadata());
        written.put("templateSource", request.getTemplateSource());
        written.put("datasetsJson", stripRawDataFromDatasets(objectMapper,
                promoteFlatToDatasets(objectMapper, request, bookmarkId, reportId), reportId));
        Map<String, String> fields = new HashMap<>(written);
        fields.put("formatFieldsJson", request.getFormatFieldsJson());
        textStoreService.writeBatchFields(TextStoreEntityType.CUSTOM_REPORT, id, fields);
        return written;
    }

    /**
     * dataApi 를 flat 필드에만 실어 온 저장 요청(가져오기의 옛 번들 포함)을 1-element datasetsJson 으로 승격한다.
     *
     * <p>chip 이 하나이고 chip SQL 을 안 고쳤으면 화면은 지금도 datasetsJson 없이 flat 필드만
     * 보낸다. 승격이 없으면 그 저장은 dataApi 를 flat 에만 남기므로 — 옛 보고서는 사용자가 몇 번을
     * 다시 저장해도 낫지 않고, 이관을 끝낸 뒤에도 새 flat-only 보고서가 계속 생겨 flat 을 걷을
     * 시점이 오지 않는다. 모든 저장이 지나는 이 자리에 두면 화면·클라이언트 version 과 무관하게
     * 정본이 하나로 모인다.
     *
     * <p>승격 대상이 아닌 것: 요청이 이미 비지 않은 datasetsJson 을 실어 왔거나(그게 정본), 실을 dataApi
     * 자체가 없는 경우(SQL·bookmark 둘 다 없음 — 데이터 없는 보고서).
     *
     * <p>flat 제거 배포 때 이 메서드째 지운다.
     */
    static String promoteFlatToDatasets(ObjectMapper objectMapper, ReportSaveRequest request,
                                        Long bookmarkId, Long reportId) {
        String datasetsJson = request.getDatasetsJson();
        // "[]" 를 정본으로 받으면 같이 실린 flat SQL·bookmark 가 flat 에만 남는다 — 빈 목록은 없는 목록과 같다.
        if (datasetsJson != null && !datasetsJson.isBlank() && !isEmptyList(objectMapper, datasetsJson)) return datasetsJson;

        boolean hasSql = request.getSqlQuery() != null && !request.getSqlQuery().isBlank();
        if (!hasSql && bookmarkId == null) return datasetsJson;

        DatasetInfo ds = new DatasetInfo();
        ds.setLabel(ReportService.chipLabel(request.getUserQuestion()));
        ds.setUserQuestion(request.getUserQuestion());
        ds.setSqlQuery(request.getSqlQuery());
        ds.setColumnMetadata(request.getColumnMetadata());
        ds.setBookmarkId(bookmarkId);
        ds.setSourceWorkflowId(request.getSourceWorkflowId());
        ds.setSourceSqlEdited(request.getSourceSqlEdited());
        ds.setSourceIndex(request.getSourceIndex());
        try {
            return objectMapper.writeValueAsString(List.of(ds));
        } catch (Exception e) {
            // 승격 실패는 저장을 깨지 않는다 — flat 로 남고 read 경로가 그대로 합성한다(백필 대상).
            log.warn("flat → datasetsJson 승격 실패, flat 유지 (reportId={})", reportId, e);
            return datasetsJson;
        }
    }

    // 읽을 수 없는 본문은 빈 목록이 아니다 — 그대로 넘겨 stripRawDataFromDatasets 가 거절하게 둔다.
    private static boolean isEmptyList(ObjectMapper objectMapper, String datasetsJson) {
        try {
            JsonNode node = objectMapper.readTree(datasetsJson);
            return node != null && node.isArray() && node.isEmpty();
        } catch (Exception e) {
            return false;
        }
    }

    private static String stripRawDataFromDatasets(ObjectMapper objectMapper, String datasetsJson, Long reportId) {
        if (datasetsJson == null || datasetsJson.isBlank()) return datasetsJson;
        try {
            List<DatasetInfo> datasets = objectMapper.readValue(datasetsJson,
                    new TypeReference<>() {});
            for (DatasetInfo ds : datasets) {
                if (ds == null) continue;
                ds.setRows(null, null);
            }
            return objectMapper.writeValueAsString(datasets);
        } catch (Exception e) {
            // null 로 쓰면 보고서의 chip 이 모두 사라지고 그 chip 이 든 Saved SQL 은 어느 보고서도 가리키지 않게 된다(지울 때 datasetsJson 에서
            // 모으므로 고아로 남는다). 읽을 수 없는 본문은 저장하지 않고 거절한다.
            log.warn("datasetsJson 을 읽을 수 없어 저장을 거절한다 (reportId={})", reportId, e);
            throw new BusinessException(ExceptionMessage.INVALID_INPUT, "datasetsJson 을 읽을 수 없습니다.", e);
        }
    }

    /** 개인이면 null, 공유면 {@link ReportVisibility} 이름 — 화면이 이 값으로 배지 문장을 가른다. */
    private static String shareScopeOf(Report report) {
        return report.isShared() ? report.resolveVisibility().name() : null;
    }

    private ReportDetailResponse toDetailResponse(Report report, ReportActor actor, List<String> textFields) {
        String id = String.valueOf(report.getReportId());
        Map<String, String> fields = textStoreService.readBatchMultiField(
                        TextStoreEntityType.CUSTOM_REPORT, List.of(id), textFields)
                .getOrDefault(id, Collections.emptyMap());

        return ReportDetailResponse.builder()
                .reportId(report.getReportId())
                .title(report.getTitle())
                .userQuestion(fields.get("userQuestion"))
                .sqlQuery(fields.get("sqlQuery"))
                .columnMetadata(fields.get("columnMetadata"))
                .templateSource(fields.get("templateSource"))
                .datasetsJson(fields.get("datasetsJson"))
                .formatFieldsJson(fields.get("formatFieldsJson"))
                .bookmarkId(report.getBookmarkId())
                .createdAt(report.getCreatedAt())
                .updatedAt(report.getUpdatedAt())
                .access(accessViewOf(report, actor,
                        owner -> userNameService.namesOrIds(List.of(owner)).get(owner),
                        () -> semanticAccessRuleService.hasRulesInUniverse(report.getUniverseId())))
                .build();
    }
}
