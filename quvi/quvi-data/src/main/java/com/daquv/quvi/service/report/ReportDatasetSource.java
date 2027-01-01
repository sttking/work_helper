package com.daquv.quvi.service.report;

import com.daquv.quvi.dto.report.DatasetInfo;
import com.daquv.quvi.entity.DbSource;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.exception.ExceptionMessage;
import com.daquv.quvi.service.DbSourceService;
import com.daquv.quvi.service.SettingService;
import com.daquv.quvi.service.universe.UniverseService;
import com.daquv.quvi.service.savedsql.SavedSqlBindingService;
import com.daquv.quvi.service.federation.federationsql.StatementSourcePlanner;
import com.daquv.quvi.service.mcp.server.McpDataEndpointService;
import com.daquv.quvi.service.mcp.server.McpDataEndpointStore.Endpoint;
import com.daquv.quvi.service.nl2sql.Nl2sqlResultStorageService;
import com.daquv.quvi.service.nl2sql.Nl2sqlResultStorageService.ItemIndexEntry;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;

import java.util.Objects;
import java.util.Optional;
import java.util.Set;

/**
 * 보고서 데이터셋의 SQL 이 돌 DB Source 를 정한다 — 그 SQL 의 Saved SQL 행에 박을 좌표이자, Saved SQL 이 아직 없는 데이터셋이
 * 미리보기·초안에서 도는 곳이다. 두 자리가 같은 답을 내야 저장 직전에 본 숫자와 저장한 보고서의 숫자가 같다.
 *
 * <p>소스를 여럿 든 Universe 에서 기본 좌표를 그대로 박으면, 다른 소스의 테이블을 읽는 데이터셋이 기본 소스
 * 계정으로 돌아 빈 표가 된다. 실패가 아니라 빈 결과라 저장도 갱신도 성공한 것처럼 보인다.
 *
 * <p>사용자 스레드가 아닌 곳(LLM 응답 스레드)에서도 불린다 — 그래서 사용자를 SecurityContext 가 아니라 인자로 받는다.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class ReportDatasetSource {

    private final Nl2sqlResultStorageService resultStorage;
    private final SettingService settingService;
    private final UniverseService universeService;
    private final StatementSourcePlanner sourcePlanner;
    private final DbSourceService dbConnectionService;
    private final SavedSqlBindingService savedSqlBindingService;
    private final ObjectProvider<McpDataEndpointService> dataEndpoints;

    /** @return 돈 소스도 유도도 없고 범위가 든 DB 소스가 하나가 아니면 {@code null} — 행의 좌표를 비워 둔다 */
    public Long forSave(String sql, String userId, String sourceWorkflowId, Integer sourceIndex,
                 Boolean sourceSqlEdited) {
        return forSave(sql, userId, settingService.universeIdOf(userId), sourceWorkflowId, sourceIndex, sourceSqlEdited);
    }

    /** 보고서의 Universe 로 푼다 — 소유자가 그 뒤 옮겨 갔어도 저장물은 보고서의 Universe 에 박힌다. */
    public Long forSave(String sql, String userId, Long universeId, String sourceWorkflowId, Integer sourceIndex,
                 Boolean sourceSqlEdited) {
        Long found = definite(sql, userId, universeId, sourceWorkflowId, sourceIndex, sourceSqlEdited);
        // 기본 좌표는 박지 않는다 — 첫 소스를 박으면 다시 돌릴 때 거절되지 않고 엉뚱한 소스에서 성공한다. 비워 두면 다시
        // 돌릴 때 거절되어 사람이 소스를 지목한다.
        return found != null ? found : universeService.findSoleDbBindingIdForUniverse(universeId);
    }

    /**
     * 저장된 보고서의 데이터셋 SQL 이 실제로 나가는 곳 — refresh 와 자동 갱신의 소스별 상한이 이것 하나로 묻는다.
     *
     * <p>Saved SQL 이 있으면 그 행을 {@code ownerId} 로 찾아 저장 시점에 남긴 좌표로 간다 — 실행하는 사람의 좌표로
     * 돌리면 같은 보고서가 누가 열었느냐에 따라 다른 수를 보인다. 좌표가 비었으면 그 행의 Universe 에서 유도하고,
     * 유도되지 않거나 못 쓰면 던진다. Saved SQL 이 없는 데이터셋도 {@code ownerId} 의 좌표에서 돈다 — 실행하는 사람은
     * 좌표를 정하지 않는다.
     *
     * <p>Saved SQL 이 없는 데이터셋은 {@code seatUniverseId} 에서 돈다(null 이면 소유자의 지금 Universe). 저장된 보고서를 돌리는
     * 자리는 보고서의 Universe 를 넘긴다 — 소유자가 옮겨 간 뒤 소비자마다 다른 Universe 에서 풀면 한 보고서가 다른 수를 보인다.
     */
    Optional<DbSource> target(DatasetInfo ds, String ownerId, Long seatUniverseId) {
        if (ds.getBookmarkId() != null) {
            return Optional.of(savedSqlBindingService.resolveExecutionTarget(ds.getBookmarkId(), ownerId));
        }
        // 저장하면 박힐 좌표에서 돈다 — 초안의 행은 저장할 때 다시 돌지 않고 그대로 옮겨 간다(ReportService#tryMigrateFromDraft).
        return forRun(ds, ownerId, seatUniverseId);
    }

    /**
     * Saved SQL 이 아직 없는 데이터셋이 돌 곳 — 저장하면 박힐 좌표와 같다. 소스가 여럿인 Universe 에서 박힐 좌표가 없으면
     * 던진다. 소스가 없으면 empty.
     */
    Optional<DbSource> forRun(DatasetInfo ds, String userId) {
        return forRun(ds, userId, null);
    }

    Optional<DbSource> forRun(DatasetInfo ds, String userId, Long seatUniverseId) {
        final Long universeId = seatUniverseId != null ? seatUniverseId : settingService.universeIdOf(userId);
        Long found = endpointCoordinate(ds, userId);
        if (found == null) {
            found = definite(ds.getSqlQuery(), userId, universeId,
                    ds.getSourceWorkflowId(), ds.getSourceIndex(), ds.getSourceSqlEdited());
        }
        if (found != null) {
            return seatUniverseId == null
                    ? dbConnectionService.dbSourceForTurn(userId, found)
                    : dbConnectionService.dbSourceForTurn(userId, seatUniverseId, found);
        }
        // 기본 좌표에서 돌리지 않는다 — 저장하면 좌표가 비어 그 Saved SQL 은 돌 때마다 거절되므로, 여기서 통과한 SQL 이
        // 저장 뒤에 실패한다. 소스가 하나면 기본 좌표가 곧 저장이 박을 그 소스다.
        if (universeService.dbSourceIdsOf(universeId).size() > 1) {
            throw new BusinessException(ExceptionMessage.INVALID_INPUT,
                    "이 SQL 을 어느 DB Source 에서 돌릴지 정해지지 않았습니다 — 대화에서 돈 결과가 아니고 읽는 테이블로도"
                            + " 정해지지 않는데, 이 Universe 의 DB Source 가 하나가 아닙니다. 저장하면 좌표가 비어 다시 돌릴 때"
                            + " 거절되므로 여기서도 돌리지 않습니다. 돌릴 DB Source 의 테이블을 읽는 SQL 로 고치거나, 그 DB Source"
                            + " 에서 돈 대화 결과로 데이터셋을 만드세요.");
        }
        return seatUniverseId == null
                ? dbConnectionService.defaultDbSourceForTurn(userId)
                : dbConnectionService.defaultDbSourceForTurn(userId, seatUniverseId);
    }

    /**
     * 이 좌표 수정이 생기기 전 저장이 기본 좌표에 박은 데이터셋 Saved SQL 을 그 SQL 의 소스로 옮긴다. Saved SQL 하나에 한 번만
     * 본다. 실패는 삼킨다 — 바로잡기가 갱신·저장을 막으면 안 된다.
     */
    void repairCoordinate(DatasetInfo ds, String ownerId) {
        repairCoordinate(ds, ownerId, null);
    }

    void repairCoordinate(DatasetInfo ds, String ownerId, Long seatUniverseId) {
        Long bookmarkId = ds.getBookmarkId();
        if (bookmarkId == null || savedSqlBindingService.isCoordinateChecked(bookmarkId)) {
            return;
        }
        try {
            Long universeId = seatUniverseId != null ? seatUniverseId : settingService.universeIdOf(ownerId);
            Long stored = savedSqlBindingService.coordinateOf(bookmarkId, ownerId);
            // 소스가 하나면 틀릴 수 없고, 기본 좌표가 아닌 좌표는 지목이나 유도로 정해진 것이다.
            if (stored != null && universeService.dbSourceIdsOf(universeId).size() > 1
                    && stored.equals(seatUniverseId == null
                            ? dbConnectionService.defaultBindingIdForTurn(ownerId)
                            : defaultBindingId(ownerId, seatUniverseId))) {
                Long found = definite(ds.getSqlQuery(), ownerId, universeId, ds.getSourceWorkflowId(),
                        ds.getSourceIndex(), ds.getSourceSqlEdited());
                if (found != null && !found.equals(stored)) {
                    savedSqlBindingService.repointReportCoordinate(bookmarkId, ownerId, found);
                    log.info("[report-source] 기본 좌표에 박힌 Saved SQL 을 옮겼다 (bookmarkId={}, {} → {})",
                            bookmarkId, stored, found);
                }
            }
            savedSqlBindingService.markCoordinateChecked(bookmarkId);
        } catch (RuntimeException e) {
            log.warn("[report-source] Saved SQL 좌표 확인 실패 — 다음에 다시 본다 (bookmarkId={}): {}",
                    bookmarkId, e.getMessage());
        }
    }

    private Long defaultBindingId(String userId, Long universeId) {
        return dbConnectionService.defaultDbSourceForTurn(userId, universeId)
                .map(conn -> universeService.universeSourceIdFor(universeId, conn.getId()))
                .orElse(null);
    }

    // Data Endpoint 에서 온 데이터셋은 저장이 그 endpoint Saved SQL 의 좌표를 그대로 복사한다(ReportSavedSqlCoordinator#fromEndpoint)
    // — 문장으로 유도하면 대화가 돈 소스에 박힌 endpoint 와 갈려, 저장이 옮겨 간 초안의 행이 박힌 소스의 것이 아니게 된다.
    // 좌표가 빈 endpoint 는 다른 데이터셋처럼 유도로 넘긴다.
    private Long endpointCoordinate(DatasetInfo ds, String userId) {
        McpDataEndpointService endpoints = ds.getEndpointId() == null ? null : dataEndpoints.getIfAvailable();
        if (endpoints == null) {
            return null;
        }
        return endpoints.find(userId, ds.getEndpointId())
                .map(Endpoint::bookmarkId)
                .flatMap(bookmarkId -> savedSqlBindingService.endpointSql(bookmarkId, userId))
                .map(SavedSqlBindingService.EndpointSql::universeSourceId)
                .orElse(null);
    }

    private Long definite(String sql, String userId, Long universeId, String sourceWorkflowId,
                          Integer sourceIndex, Boolean sourceSqlEdited) {
        Long ran = ranOn(universeId, sourceWorkflowId, sourceIndex, sourceSqlEdited);
        return ran != null ? ran : derive(sql, userId, universeId);
    }

    // 사람이 고친 SQL 은 그 turn 이 돌린 문장이 아니다 — 기록을 빌려 쓰지 않고 유도로 넘긴다.
    private Long ranOn(Long universeId, String workflowId, Integer index, Boolean edited) {
        if (universeId == null || workflowId == null || workflowId.isBlank() || index == null
                || Boolean.TRUE.equals(edited)) {
            return null;
        }
        // 조립은 어느 DB Source 에서도 돌지 않았다 — 그 항목에 남은 좌표는 앞 추출의 것이라 빌려 쓰면 한쪽 소스에 박힌다.
        Long bindingId = resultStorage.readItemIndexEntry(workflowId, index)
                .filter(ItemIndexEntry::successfulDataSql)
                .filter(e -> !e.dependent())
                .map(ItemIndexEntry::universeSourceId)
                .orElse(null);
        // 그 turn 이 지금과 다른 Universe 에서 돌았으면 그 좌표는 이 사용자가 박을 수 없다.
        if (bindingId == null || !Objects.equals(universeId, universeService.universeIdOfBinding(bindingId))) {
            return null;
        }
        return bindingId;
    }

    /** 참조 테이블로 유도한 좌표. 유도되지 않으면 {@code null} — 대신 정할 근거가 없는 자리가 쓴다. */
    Long derive(String sql, String userId, Long universeId) {
        return sourcePlanner.deriveBinding(sql, userId, universeId);
    }
}
