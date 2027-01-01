package com.daquv.quvi.service.report;

import com.daquv.quvi.dto.savedsql.ParameterOrigin;
import com.daquv.quvi.dto.savedsql.SavedSqlDetailResponse;
import com.daquv.quvi.dto.savedsql.SavedSqlBindingSaveRequest;
import com.daquv.quvi.dto.savedsql.SavedSqlBindingSaveResponse;
import com.daquv.quvi.dto.report.DatasetInfo;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.exception.ExceptionMessage;
import com.daquv.quvi.service.savedsql.FormatFieldResolver;
import com.daquv.quvi.service.savedsql.SavedSqlBindingService;
import com.daquv.quvi.service.savedsql.SavedSqlParameters;
import com.daquv.quvi.service.federation.federationsql.SequenceComposer;
import com.daquv.quvi.service.mcp.server.McpDataEndpointService;
import com.daquv.quvi.service.mcp.server.McpDataEndpointStore.Endpoint;
import com.daquv.quvi.service.nl2sql.Nl2sqlResultStorageService;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;

@Slf4j
@Component
@RequiredArgsConstructor
class ReportSavedSqlCoordinator {

    private final SavedSqlBindingService savedSqlBindingService;
    private final ReportDatasetSource reportDatasetSource;
    private final FormatFieldResolver formatFieldResolver;
    private final ObjectMapper objectMapper;
    private final ObjectProvider<McpDataEndpointService> dataEndpoints;
    private final SequenceComposer sequenceComposer;
    private final Nl2sqlResultStorageService resultStorage;

    /**
     * 한 번의 저장이 만든 Saved SQL(created)과 그 저장이 chip 에서 떼어 낸 옛 것(abandoned).
     * 호출자가 보고서 저장을 끝내기 전까지 created 는 아무 보고서에도 달리지 않았고, abandoned 는 아직 저장된 보고서가 물고 있다.
     */
    record Trail(List<Long> created, List<Long> abandoned) {
        Trail() {
            this(new ArrayList<>(), new ArrayList<>());
        }
    }

    // 각 createFor 는 제 트랜잭션으로 커밋한다 — 뒤 데이터셋이 실패하면 앞에서 만든 것이 보고서 없이 남아 여기서 거둔다.
    CompletableFuture<Trail> coordinateForSave(List<DatasetInfo> datasets, String userId) {
        Trail trail = new Trail();
        if (datasets == null || datasets.isEmpty()) {
            return CompletableFuture.completedFuture(trail);
        }
        return createMissing(datasets, userId, null, trail, false);
    }

    private CompletableFuture<Trail> createMissing(List<DatasetInfo> datasets, String userId, Long universeId,
                                                   Trail trail, boolean keepExisting) {
        CompletableFuture<Void> chain = CompletableFuture.completedFuture(null);
        for (DatasetInfo ds : datasets) {
            if (ds == null || isAttachment(ds)) continue;
            if (keepExisting && ds.getBookmarkId() != null) continue;
            if (ds.getSqlQuery() == null || ds.getSqlQuery().isBlank()) continue;
            chain = chain.thenCompose(v -> createFor(ds, userId, universeId).thenAccept(id -> {
                ds.setBookmarkId(id);
                trail.created().add(id);
            }));
        }
        return chain.whenComplete((v, failure) -> {
            if (failure != null) {
                discard(trail.created(), userId, null);
            }
        }).thenApply(v -> trail);
    }

    /**
     * 지우지 못해도 저장 결과는 바꾸지 않는다 — 남은 행은 로그로 찾는다.
     *
     * @param reportId 그 id 들을 물고 있던 보고서. 보고서에 한 번도 달리지 않은 id 면 {@code null} — 보고서가 만든 것으로
     *                 이미 기록된 id 는 {@code null} 로는 지워지지 않아, 저장이 커밋된 뒤의 실패가 저장된 보고서의 참조를
     *                 지우지 못한다
     */
    void discard(Collection<Long> bookmarkIds, String userId, Long reportId) {
        for (Long bookmarkId : bookmarkIds) {
            try {
                savedSqlBindingService.deleteInternal(bookmarkId, userId, reportId);
            } catch (RuntimeException e) {
                log.warn("[bookmark] 보고서에 달리지 않은 Saved SQL 을 지우지 못했다 (bookmarkId={}): {}", bookmarkId, e.toString());
            }
        }
    }

    /**
     * 데이터셋 하나의 Saved SQL 을 만든다 — 사람이 선언했으면 그 선언, 자리가 있는 Data Endpoint 에서 왔으면 그 복사, 둘 다 아니면 문장 그대로.
     * 선언으로 만들면 chip 의 문장({@code sqlQuery})을 기본값으로 채운 문장으로 맞추고, 선언을 실어 온 칸을 비운다 — 저장한 뒤의
     * 정본은 Saved SQL 이고, 다음 저장의 일치 판정이 그 문장을 본다.
     *
     * @throws BusinessException 사람의 선언이 템플릿과 맞지 않을 때 — 선언 없는 것으로 대신하지 않는다
     */
    CompletableFuture<Long> createFor(DatasetInfo ds, String userId) {
        return createFor(ds, userId, null);
    }

    /** {@code universeId} 가 null 이 아니면 그 Universe 의 Saved SQL 을 만든다 — 소유자가 옮겨 간 보고서를 대신 저장하는 자리용. */
    CompletableFuture<Long> createFor(DatasetInfo ds, String userId, Long universeId) {
        Long id = fromDeclaration(ds, userId, universeId);
        if (id == null) {
            id = fromEndpoint(ds, userId, universeId);
        }
        ds.setEndpointId(null);
        ds.setSqlTemplate(null);
        ds.setParametersJson(null);
        if (id != null) {
            return CompletableFuture.completedFuture(id);
        }
        composeFromAnswer(ds, userId);
        return CompletableFuture.completedFuture(fixed(ds, userId, universeId));
    }

    // 선언이 없으면 문장 그대로 고정이다 — 날짜가 바뀌는 길은 선언뿐이고, 리터럴에서 자리를 짐작하지 않는다.
    // 선언하지 않은 {{…}} 는 서버가 매번 계산하는 날짜 표현식이라 그대로 둔다.
    private Long fixed(DatasetInfo ds, String userId, Long universeId) {
        String sql = ds.getSqlQuery();
        return saveIn(universeId, new SavedSqlBindingSaveRequest(sql, sql, "[]", ds.getUserQuestion(),
                coordinateForSave(sql, ds, userId, universeId),
                ds.getSourceWorkflowId(), ds.getSourceSqlEdited(), ds.getSourceIndex()), userId)
                .getBookmarkId();
    }

    private SavedSqlBindingSaveResponse saveIn(Long universeId, SavedSqlBindingSaveRequest request, String userId) {
        return universeId == null
                ? savedSqlBindingService.save(request, userId)
                : savedSqlBindingService.save(request, userId, universeId);
    }

    private Long coordinateForSave(String sql, DatasetInfo ds, String userId, Long universeId) {
        return universeId == null
                ? reportDatasetSource.forSave(sql, userId, ds.getSourceWorkflowId(), ds.getSourceIndex(),
                        ds.getSourceSqlEdited())
                : reportDatasetSource.forSave(sql, userId, universeId, ds.getSourceWorkflowId(), ds.getSourceIndex(),
                        ds.getSourceSqlEdited());
    }

    private Long fromDeclaration(DatasetInfo ds, String userId, Long universeId) {
        String template = ds.getSqlTemplate();
        if (template == null || template.isBlank()) {
            return null;
        }
        String fields;
        try {
            JsonNode declared = ds.getParametersJson() == null || ds.getParametersJson().isBlank()
                    ? null : objectMapper.readTree(ds.getParametersJson());
            fields = SavedSqlParameters.parseDeclared(objectMapper, declared, template, formatFieldResolver.catalogNames())
                    .formatFieldsJson(objectMapper);
        } catch (IllegalArgumentException | JsonProcessingException e) {
            throw new BusinessException(ExceptionMessage.INVALID_INPUT,
                    "데이터셋 '" + labelOf(ds) + "' 의 파라미터가 SQL 과 맞지 않습니다: " + e.getMessage());
        }
        String sql = formatFieldResolver.resolve(template, fields, null);
        Long id = saveIn(universeId, new SavedSqlBindingSaveRequest(template, sql, fields, ds.getUserQuestion(),
                coordinateForSave(sql, ds, userId, universeId),
                ds.getSourceWorkflowId(), ds.getSourceSqlEdited(), ds.getSourceIndex(), ParameterOrigin.PERSON),
                userId).getBookmarkId();
        ds.setSqlQuery(sql);
        return id;
    }

    /**
     * 적재 표를 읽는 대화 답에서 온 데이터셋은 그 turn 밖에서 돌지 않는다 — 추출을 앞에 둔 한 문장으로 바꿔 둔다. 사람이
     * 고친 SQL 은 그 답의 문장이 아니라 바꾸지 않는다.
     *
     * @throws BusinessException 그 답을 한 문장으로 쓸 수 없을 때 — 다시 돌 수 없는 데이터셋을 저장하지 않는다
     */
    private void composeFromAnswer(DatasetInfo ds, String userId) {
        String workflowId = ds.getSourceWorkflowId();
        if (workflowId == null || workflowId.isBlank() || ds.getSourceIndex() == null
                || Boolean.TRUE.equals(ds.getSourceSqlEdited()) || !resultStorage.isOwnedBy(workflowId, userId)) {
            return;
        }
        try {
            sequenceComposer.compose(workflowId, ds.getSourceIndex(), userId).ifPresent(ds::setSqlQuery);
        } catch (IllegalArgumentException e) {
            throw new BusinessException(ExceptionMessage.INVALID_INPUT,
                    "데이터셋 '" + labelOf(ds) + "' 은(는) 불러 둔 표를 합친 답이라 한 문장으로 다시 돌릴 수"
                            + " 있어야 하는데, 그렇게 쓸 수 없습니다: " + e.getMessage());
        }
    }

    // 초안의 문장은 기본값을 채운 것이라 그대로 두면 선언(목록의 값, 바꿀 수 있는 기간)이 사라진다. 복사본은 보고서 것이라 endpoint 를
    // 나중에 고쳐도 보고서는 바뀌지 않는다. 찾지 못하면(지워졌거나 Saved SQL 이 생기기 전 endpoint) 초안의 문장 그대로 간다.
    // 자리가 하나도 없는 endpoint(선언한 파라미터도, 매번 계산하는 날짜 표현식도 없다)도 초안의 문장 그대로 고정이다 — 복사하면
    // 초안 뒤에 고친 endpoint 의 문장이 초안이 보여 준 문장을 대신하고, 없는 자리를 Data Endpoint 에서 복사했다고 남긴다. 좌표는
    // 그때도 endpoint 의 것이다: 초안의 행이 그 좌표에서 돌았다(ReportDatasetSource#forRun).
    private Long fromEndpoint(DatasetInfo ds, String userId, Long universeId) {
        McpDataEndpointService endpoints = ds.getEndpointId() == null ? null : dataEndpoints.getIfAvailable();
        if (endpoints == null) {
            return null;
        }
        Optional<SavedSqlBindingService.EndpointSql> found = endpoints.find(userId, ds.getEndpointId())
                .map(Endpoint::bookmarkId)
                .flatMap(bookmarkId -> savedSqlBindingService.endpointSql(bookmarkId, userId));
        if (found.isEmpty()) {
            log.info("[bookmark] Data Endpoint {} 의 Saved SQL 이 없어 초안의 문장 그대로 저장한다", ds.getEndpointId());
            return null;
        }
        SavedSqlBindingService.EndpointSql endpointSql = found.get();
        String sql = formatFieldResolver.resolve(endpointSql.sqlTemplate(), endpointSql.formatFieldsJson(), null);
        if (Objects.equals(sql, endpointSql.sqlTemplate())) {
            String statement = ds.getSqlQuery();
            return saveIn(universeId, new SavedSqlBindingSaveRequest(statement, statement, "[]",
                    ds.getUserQuestion(), endpointSql.universeSourceId(), null, false, null), userId)
                    .getBookmarkId();
        }
        Long id = saveIn(universeId, new SavedSqlBindingSaveRequest(endpointSql.sqlTemplate(), sql,
                endpointSql.formatFieldsJson(), ds.getUserQuestion(), endpointSql.universeSourceId(),
                null, false, null, ParameterOrigin.DATA_ENDPOINT), userId).getBookmarkId();
        ds.setSqlQuery(sql);
        return id;
    }

    /** 이 사람의 Data Endpoint 를 마지막으로 고친 시각. 고친 적이 없거나 찾지 못하면 empty. */
    Optional<Instant> endpointUpdatedAt(String endpointId, String userId) {
        McpDataEndpointService endpoints = endpointId == null ? null : dataEndpoints.getIfAvailable();
        if (endpoints == null) {
            return Optional.empty();
        }
        return endpoints.find(userId, endpointId).map(Endpoint::updatedAt);
    }

    private static String labelOf(DatasetInfo ds) {
        return ds.getLabel() != null ? ds.getLabel() : String.valueOf(ds.getUserQuestion());
    }

    // self-heal: bookmarkId가 chip 의도와 어긋나면 (frontend reconciliation 버그 등) reset 후 다시 만든다.
    // 검증 불가 케이스(조회 실패, originalSql null)도 보수적으로 reset — false positive보다 sync 우선.
    CompletableFuture<Trail> coordinateForUpdate(List<DatasetInfo> datasets, String userId) {
        return coordinateForUpdate(datasets, userId, null);
    }

    /** {@code universeId} 가 null 이 아니면 새로 만드는 Saved SQL 을 그 Universe 에 둔다 — 소유자가 옮겨 간 보고서의 대리 저장용. */
    CompletableFuture<Trail> coordinateForUpdate(List<DatasetInfo> datasets, String userId, Long universeId) {
        Trail trail = new Trail();
        if (datasets == null || datasets.isEmpty()) {
            return CompletableFuture.completedFuture(trail);
        }

        // 1) 검증 패스: 어긋난 bookmarkId는 null로 reset해서 2단계에서 다시 만들게 함.
        for (DatasetInfo ds : datasets) {
            if (ds == null || ds.getBookmarkId() == null) continue;
            // 선언을 실어 온 chip 은 그 선언으로 다시 만든다 — 기본값으로 채운 문장이 옛 Saved SQL 과 같아도 선언(목록의 값,
            // 파라미터 형식)은 바뀌었을 수 있어, 일치 판정에 맡기면 선언이 말없이 버려진다.
            if (carriesDeclaration(ds)) {
                trail.abandoned().add(ds.getBookmarkId());
                ds.setBookmarkId(null);
                continue;
            }
            if (isBookmarkConsistentWithChip(ds, userId)) {
                reportDatasetSource.repairCoordinate(ds, userId, universeId);
                continue;
            }
            log.info("[update] bookmark/chip mismatch — recreating. bookmarkId={}, "
                            + "chip.userQuestionLength={}, chip.sqlQueryHash={}",
                    ds.getBookmarkId(),
                    ds.getUserQuestion() != null ? ds.getUserQuestion().length() : null,
                    ds.getSqlQuery() != null ? ds.getSqlQuery().hashCode() : null);
            trail.abandoned().add(ds.getBookmarkId());
            ds.setBookmarkId(null);
        }

        // 2) Saved SQL 이 없는 chip 만 만든다 — 선언이 있으면 그것으로, 없으면 문장 그대로(createFor).
        return createMissing(datasets, userId, universeId, trail, true).thenApply(made -> {
            // 다른 chip 이 그대로 쥔 id 는 버린 것이 아니다.
            trail.abandoned().removeIf(id -> datasets.stream().anyMatch(d -> d != null && id.equals(d.getBookmarkId())));
            return trail;
        });
    }

    private static boolean carriesDeclaration(DatasetInfo ds) {
        return ds.getEndpointId() != null
                || (ds.getSqlTemplate() != null && !ds.getSqlTemplate().isBlank());
    }

    // 첨부 표 SQL 은 다시 실행할 문장이 아니다 — 표시는 호출자가 서버 판정으로 세워 둔 것이다.
    private static boolean isAttachment(DatasetInfo ds) {
        return Boolean.TRUE.equals(ds.getFromAttachment());
    }

    // 조회 실패는 보수적으로 false → orphan도 self-heal로 다시 만든다.
    private boolean isBookmarkConsistentWithChip(DatasetInfo ds, String userId) {
        SavedSqlDetailResponse bookmark;
        try {
            bookmark = savedSqlBindingService.getBookmark(ds.getBookmarkId(), userId);
        } catch (BusinessException e) {
            log.info("[update] bookmark lookup 실패 (bookmarkId={}): {} — treating as mismatch",
                    ds.getBookmarkId(), e.getMessage());
            return false;
        }
        return textEquals(bookmark.getOriginalSql(), ds.getSqlQuery())
                && textEquals(bookmark.getOriginalQuestion(), ds.getUserQuestion());
    }

    // null과 빈 문자열을 동등으로 간주 — null/empty 표현 차이가 mismatch로 잡히지 않도록.
    private static boolean textEquals(String a, String b) {
        String aa = a == null ? "" : a.trim();
        String bb = b == null ? "" : b.trim();
        return Objects.equals(aa, bb);
    }
}
