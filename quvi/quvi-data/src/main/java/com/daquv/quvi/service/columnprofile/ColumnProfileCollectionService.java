package com.daquv.quvi.service.columnprofile;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import com.daquv.quvi.dto.query.ColumnHeader;
import com.daquv.quvi.dto.query.SqlResult;
import com.daquv.quvi.entity.ColumnProfile;
import com.daquv.quvi.entity.DbSource;
import com.daquv.quvi.entity.LayerVersion;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.exception.DbRefusalText;
import com.daquv.quvi.exception.ExceptionMessage;
import com.daquv.quvi.exception.agent.AgentExceptions;
import com.daquv.quvi.repository.LayerVersionRepository;
import com.daquv.quvi.service.columnprofile.ColumnProfileTargets.Location;
import com.daquv.quvi.service.columnprofile.ColumnProfileTargets.Target;
import com.daquv.quvi.service.introspection.InformationSchemaService;
import com.daquv.quvi.service.sql.DesignatedOperator;
import com.daquv.quvi.service.sql.ExecutableSql;
import com.daquv.quvi.service.queryguard.gate.QueryGuardGateService;
import com.daquv.quvi.service.sql.PhysicalSqlGateway;
import com.daquv.quvi.service.sql.SqlExecutor;
import com.daquv.quvi.service.universe.UniverseService;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

/**
 * Column Profile 수집 — 규칙이 지목한 물리 column 을 그 규칙의 Operator 권한으로 세어 profile 을 갈아 끼운다.
 *
 * <p>수집은 관측이지 편집이 아니다: version 의 행을 쓰지 않으므로 어느 version(active main 포함)의 규칙에서 불러도 된다.
 * ⛔ 값은 로그에 남기지 않는다 — 건수만 남긴다.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class ColumnProfileCollectionService {

    private final ColumnProfileTargets targets;
    private final ColumnProfileStore store;
    private final DesignatedOperator designatedOperator;
    private final PhysicalSqlGateway physicalSqlGateway;
    private final SqlExecutor sqlExecutor;
    private final UniverseService universeService;
    private final MappedSemanticColumns mappedColumns;
    private final LayerVersionRepository versionRepository;
    private final InformationSchemaService informationSchemaService;

    // Query Guard 를 끈 배포에는 bean 이 없어 생성자 밖에서 받는다. null 이면 판정하지 않는다.
    private QueryGuardGateService queryGuardGate;

    @Autowired(required = false)
    void setQueryGuardGate(QueryGuardGateService queryGuardGate) {
        this.queryGuardGate = queryGuardGate;
    }

    /**
     * 계약: 수집이 실패하면 던지지 않고 그 사유를 profile 에 남겨 돌려준다. 던지는 것은 수집할 profile 이 정해지지 않을 때
     * (규칙이 column 을 지목하지 않음 · Operator 가 비었음)와 Universe 가 해체 중일 때뿐이고, 그때는 아무것도 쓰지 않는다. 그 version 에서 target 을 싣는
     * semantic column 이 없어도 모은다 — profile 은 Physical Column 의 관측이다.
     */
    public ColumnProfile collect(Long ruleId) {
        Target target = targets.forRule(ruleId);
        if (!ColumnProfileTargets.requiresProfile(target.rule())) {
            throw new BusinessException(ExceptionMessage.INVALID_INPUT,
                    "이 Decoding Rule 은 column 을 지목하지 않아 수집할 Column Profile 이 없습니다.");
        }
        return collectAt(target.rule().getUniverseId(), target.rule().getVersionId(), target.location(),
                target.operatorUserId(), "ruleId=" + ruleId);
    }

    /**
     * 아직 저장하지 않은 규칙이 지목할 column 을 지금 모은다 — 값을 보고 강도를 정한 뒤 저장하게 한다. 계약: {@code location} 은
     * {@code versionId} 의 활성 semantic column 이 싣는 Physical Column 이어야 하고, 아니면 아무것도 쓰지 않고 던진다. 실패는
     * {@link #collect} 처럼 profile 에 남긴다.
     */
    public ColumnProfile collectDraft(Long versionId, Location location, String operator) {
        if (!mappedColumns.semanticNames(versionId).containsKey(location)) {
            throw new BusinessException(ExceptionMessage.INVALID_INPUT,
                    "이 Version 의 Semantic Layer 에 없는 column 이라 수집할 수 없습니다: " + location.display());
        }
        Long universeId = versionRepository.findById(versionId).map(LayerVersion::getUniverseId)
                .orElseThrow(() -> new BusinessException(ExceptionMessage.NOT_FOUND, "Version 을 찾을 수 없습니다: " + versionId));
        return collectAt(universeId, versionId, location, operator, "draft " + location.display());
    }

    private ColumnProfile collectAt(Long universeId, Long versionId, Location location, String operator,
                                    String subject) {
        if (operator == null || operator.isBlank()) {
            // profile 은 Operator 로 갈린다 — Operator 가 없으면 실패를 남길 profile 도 없다.
            throw new BusinessException(ExceptionMessage.INVALID_INPUT, designatedOperator.rejectionFor(operator));
        }
        ColumnProfile profile = store.ensure(universeId, location, operator);

        // Operator 가 무효면 멈추고 남긴다 — 다른 신원으로 대신 돌리지 않는다.
        String rejection = designatedOperator.rejectionFor(operator);
        if (rejection != null) {
            log.warn("Column Profile 수집을 하지 않음 - {}, profileId={}: {}", subject, profile.getId(), rejection);
            return store.recordFailure(profile.getId(), rejection);
        }
        try {
            ColumnProfileStore.Measured measured = measure(versionId, location, operator);
            ColumnProfile saved = store.recordSuccess(profile.getId(), measured);
            log.info("Column Profile 수집 완료 - {}, profileId={}, groups={}, capped={}",
                    subject, profile.getId(), measured.groups().size(), measured.capped());
            return saved;
        } catch (Exception e) {
            return store.recordFailure(profile.getId(), shownFailure(e, subject));
        }
    }

    // 사람이 고칠 거절(막힌 문장·없는 소스 등 4xx)은 그 문장 그대로 화면에 둔다. 그 밖은 원문에 내부 주소·드라이버 문구가 실리므로
    // 정해진 문구와 오류 ID 만 남긴다 — 원문은 그 ID 가 찍힌 오류 로그 줄에 있다. 문장은 제품이 짠 것이라 DB 의 거부도
    // 4xx 로 오지만 사람이 고칠 수 있는 것이 아니다 — 여기서도 서버 사건으로 다루되, 그 원문은 로그에도 싣지 않는다.
    private static String shownFailure(Exception e, String subject) {
        String dbRefusal = DbRefusalText.loggableShape(e);
        if (dbRefusal == null && e instanceof BusinessException refusal
                && refusal.getHttpStatus().is4xxClientError()) {
            log.warn("Column Profile 수집이 거절됨 - {}: {}", subject, refusal.getMessage());
            return refusal.getMessage();
        }
        if (e instanceof IllegalArgumentException refusal) {
            log.warn("Column Profile 수집 문장이 거절됨 - {}: {}", subject, refusal.getMessage());
            return refusal.getMessage();
        }
        String errorId = Optional.ofNullable(AgentExceptions.currentReferenceId())
                .orElseGet(() -> UUID.randomUUID().toString());
        if (dbRefusal != null) {
            log.error("Column Profile 수집 실패 [오류 ID: {}] - {}: {}", errorId, subject, dbRefusal);
        } else {
            log.error("Column Profile 수집 실패 [오류 ID: {}] - {}: {}", errorId, subject, e.getMessage(), e);
        }
        return "수집하지 못했습니다 (오류 ID: " + errorId + ")";
    }

    private ColumnProfileStore.Measured measure(Long versionId, Location location, String operator) {
        DbSource connection = universeService.dbConnectionForBinding(location.universeSourceId())
                .orElseThrow(() -> new BusinessException(ExceptionMessage.INVALID_INPUT,
                        "Column Profile 의 DB Source 를 찾을 수 없습니다 — 그 소스가 Universe 에서 빠졌거나 지워졌습니다."));
        ProfilingStatement statement = ProfilingStatement.of(connection, location,
                informationSchemaService.resolveSchema(null, connection));
        PhysicalSqlGateway.RelationAddress address =
                new PhysicalSqlGateway.RelationAddress(versionId, location.universeSourceId());
        String workflowId = "column-profile-collect-" + UUID.randomUUID();

        // 컬럼 전체를 세는 문장이라 고객 DB 를 붙잡을 수 있다 — 두 문장 다 그 DB Source 의 Query Guard 판정을 받는다.
        ExecutableSql countsSql = unshaped(statement.countsSql(), connection, operator, address);
        SqlResult counts = admitted(countsSql, connection, operator, workflowId).run(clearance ->
                sqlExecutor.execute(countsSql, connection, workflowId, operator, clearance));
        // 행 수는 전부여야 한다 — 소스가 자른 결과를 세면 오류 없이 틀린 수가 남는다.
        SqlExecutor.requireWhole(counts);
        Object[] countRow = counts.rows().isEmpty() ? new Object[0] : counts.rows().get(0);
        Long rowCount = countAt(countRow, 0);
        Long nonNull = countAt(countRow, 1);

        // 상한 + 1행을 읽어 그 한 행의 실재로 "더 있음" 을 안다 — 상한은 읽는 쪽이 걸고, PROXY 만 문장이 싣는다.
        Groups groups = new Groups();
        ExecutableSql valuesSql = unshaped(statement.valuesSql(), connection, operator, address);
        boolean capped = admitted(valuesSql, connection, operator, workflowId).run(clearance ->
                sqlExecutor.streamBounded(valuesSql, connection,
                        new SqlExecutor.BoundedRead(statement.valueCap()), workflowId, operator, groups,
                        clearance));
        return new ColumnProfileStore.Measured(rowCount,
                rowCount == null || nonNull == null ? null : rowCount - nonNull, groups.rows, capped);
    }

    // 막힌 문장은 Code Mapping 수집처럼 수집 실패로 남는다 — 사람이 고칠 거절이라 그 문구가 profile 에 보인다.
    private QueryGuardGateService.Admission admitted(ExecutableSql sql, DbSource connection, String operator,
                                                     String workflowId) {
        QueryGuardGateService.Admission admission = QueryGuardGateService.admit(queryGuardGate, sql, connection,
                operator, workflowId, QueryGuardGateService.Stage.BLOCK);
        if (admission.blocked()) {
            log.info("Query Guard gate BLOCK (Column Profile 수집): workflowId={}, reason={}", workflowId,
                    admission.decision().getErrorMessageText());
            throw new BusinessException(ExceptionMessage.INVALID_INPUT,
                    "수집 문장을 실행할 수 없습니다: " + admission.decision().getErrorMessageText());
        }
        return admission;
    }

    // quvi-data 가 물리 이름으로 짠 집계 문장이다 — 전개를 태우면 다른 표를 가리킬 수 있다.
    // 값은 운영자 화면과 모델에 가고 묻는 사용자에게 행으로 돌아가지 않으므로 권한 축 밖에 선다.
    // 관계형 형태는 권한이 아니라 물리 주소라 넣는다.
    private ExecutableSql unshaped(String sql, DbSource connection, String operator,
                                   PhysicalSqlGateway.RelationAddress address) {
        return physicalSqlGateway.unshaped(sql, connection,
                "Column Profile 수집 — 센 값은 Operator 화면과 Decoding Rule 의 입력이지 사용자 질의 결과가 아니다.",
                operator, address);
    }

    private static Long countAt(Object[] row, int index) {
        if (index >= row.length || row[index] == null) return null;
        return row[index] instanceof Number n ? n.longValue() : Long.valueOf(row[index].toString().trim());
    }

    private static final class Groups implements SqlExecutor.RowBatchHandler {
        private final List<Object[]> rows = new ArrayList<>();

        @Override
        public void onHeader(List<ColumnHeader> columns) {
        }

        @Override
        public void onBatch(List<Object[]> batch) {
            rows.addAll(batch);
        }
    }
}
