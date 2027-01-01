package com.daquv.quvi.service.federation.federationsql;

import com.daquv.quvi.dto.query.ColumnHeader;
import com.daquv.quvi.dto.query.ExecutionRewrite;
import com.daquv.quvi.entity.DbSource;
import com.daquv.quvi.entity.MaskFormat;
import com.daquv.quvi.exception.AccessRefusalException;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.exception.ExceptionMessage;
import com.daquv.quvi.service.federation.FederationQueryExecutor;
import com.daquv.quvi.service.federation.LoadLineageRegistry;
import com.daquv.quvi.service.federation.FederationSqlPath;
import com.daquv.quvi.service.sql.access.AccessDenialGrade;
import com.daquv.quvi.service.sql.access.AccessShaper;
import com.daquv.quvi.service.sql.SemanticSqlGateway;
import com.daquv.quvi.service.sql.SqlExecutor;
import com.daquv.quvi.service.sql.analyze.SqlAnalysisService;
import com.daquv.quvi.service.sql.mask.SensitiveMasker;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/**
 * 보고서·Data Endpoint 가 든 문장이 소스를 걸칠 때의 실행 — Gold 와 같은 분할로 나누고, 조각 하나하나는 단일 소스 문장과
 * 같은 관문({@link FederationQueryExecutor#shape})을 지난다. 그래서 조각마다 그 소스의 Access Rule 이 걸린다.
 *
 * <p>가릴 판정은 조합 결과의 컬럼을 조각의 Masking 되짚기로 원본 물리 컬럼까지 이어서 내린다. 되짚기가 끊긴 컬럼은 문장이
 * 민감 컬럼을 짚었으면 통째로 가려진다 — 단일 소스 문장의 식 컬럼과 같은 규칙이다.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class FederationSqlStreams implements FederationSqlPath {

    private static final String SUBJECT = "이 SQL";

    private final FederationSqlRunner runner;
    private final FederationQueryExecutor federation;

    @Override
    public Attempt stream(String rawSql, Long versionId, String workflowId, String userId,
            SqlExecutor.RowBatchHandler sink) {
        // 보고서·알림의 문장 하나하나가 여기를 먼저 지난다 — 나눌 범위가 없는 문장은 semantic table 이름도 묻지 않는다.
        if (versionId == null || !FederationSqlRunner.mightBeFederationSql(rawSql)) {
            return Attempt.NOT_FEDERATION_SQL;
        }
        Optional<FederationSqlRunner.Prepared> prepared;
        try {
            prepared = runner.prepare(rawSql, versionId);
        } catch (IllegalArgumentException e) {
            return new Attempt(null, e.getMessage());
        } catch (RuntimeException e) {
            // 나눌지 판정하다 난 사고가 한 소스로 끝나는 문장의 실행까지 막지 않게 한다 — 갈린 문장이면 단일 소스 관문이 거부한다.
            log.warn("[federation-sql] 나눌지 판정 실패 — 단일 소스 경로로 넘긴다 (workflowId={})", workflowId, e);
            return Attempt.NOT_FEDERATION_SQL;
        }
        if (prepared.isEmpty()) {
            return Attempt.NOT_FEDERATION_SQL;
        }
        Gates gates = new Gates(userId, workflowId, versionId);
        FederationSqlRunner.Streamed streamed;
        try {
            streamed = runner.runStreaming(prepared.get(), versionId, userId, workflowId, SUBJECT, gates::gate, sink);
        } catch (FederationSqlRunner.ExtractionRefused e) {
            // 조각은 하나씩 관문과 추출을 지나 DB 가 거부한 것은 마지막 조각이다. 모은 규칙으로 가르면 그 조각의 오타가 다른
            // 조각이 가린 이름과 같을 때 권한 거부로 읽힌다.
            throwIfColumnDenied(gates.lastPieceColumnRules, gates.lastPieceNames, e.failure());
            BusinessException withoutRowValues = AccessDenialGrade.withoutRowValues(gates.accessApplied,
                    gates.accessRules, e.failure());
            BusinessException withoutValues = withoutRowValues == null && gates.touchesMasked
                    ? AccessDenialGrade.withoutMaskedValues(e.failure()) : withoutRowValues;
            throw withoutValues == null ? e
                    : new BusinessException(ExceptionMessage.INVALID_INPUT, withoutValues.getMessage());
        } catch (FederationSqlRunner.AssemblyFailed e) {
            throwIfColumnDenied(gates.columnRuleTables, gates.appliedRewrites, e.failure());
            String error = gates.touchesMasked ? e.failure().assemblyErrorWithValues() : null;
            throw error == null ? e : new FederationSqlRunner.AssemblyFailed(SUBJECT + " 의 조합이 실패했습니다 (" + error
                    + "). Masking 이 걸린 컬럼을 읽은 결과라 오류 원문은 싣지 않습니다 — 원문에 가려야 할 값이 실릴 수 "
                    + "있습니다. 형변환처럼 값에 따라 실패하는 식을 확인하세요.", e.failure());
        }
        String scanned = FederationSqlRunner.maskingScanText(streamed.fragmentSql(), streamed.assemblySql());
        List<ColumnHeader> columns = streamed.columns();
        return new Attempt(new FederationQueryExecutor.ShapedStream(columns, gates.accessApplied, gates.distortions,
                maskPlan(gates.shaper == null ? null : gates.shaper.operatorCatalog(), scanned,
                        streamed.maskingTrace(), columns),
                maskPlan(gates.shaper == null ? null : gates.shaper.userCatalog(), scanned,
                        streamed.maskingTrace(), columns), gates.accessRules, gates.rewrites, false,
                streamed.breakdown()), null);
    }

    // 열 권한이 걸린 문장의 "그런 컬럼 없음" 은 단일 소스 문장과 같은 등급의 권한 거부다.
    private static void throwIfColumnDenied(AccessDenialGrade.ColumnRuleTables columnRules,
            List<SqlAnalysisService.AppliedRewrite> names, FederationQueryExecutor.FederationException failure) {
        AccessDenialGrade.ColumnDenied denied = AccessDenialGrade.fromDbError(columnRules, names, failure);
        if (denied != null) {
            throw new AccessRefusalException(AccessDenialGrade.ACCESS_COLUMN_DENIED, denied.detail(), failure);
        }
    }

    private static Map<Integer, MaskFormat> maskPlan(SensitiveMasker.Catalog catalog, String sql,
            Map<String, String> trace, List<ColumnHeader> columns) {
        SensitiveMasker.BatchMasker masker = SensitiveMasker.newBatchMasker(catalog, sql, trace);
        return masker == null ? Map.of() : masker.columnPlan(columns);
    }

    /** 한 문장의 조각들이 지나는 관문 — 조각마다 걸린 셰이핑을 문장 하나의 사실로 모은다. */
    private final class Gates {
        private final String userId;
        private final String workflowId;
        private final Long versionId;
        private boolean accessApplied;
        // 조합 문장은 적재 이름만 짚어 조각으로 본다.
        private boolean touchesMasked;
        private final Set<String> distortions = new LinkedHashSet<>();
        private final List<AccessShaper.AppliedRule> accessRules = new ArrayList<>();
        private final List<ExecutionRewrite> rewrites = new ArrayList<>();
        private AccessDenialGrade.ColumnRuleTables columnRuleTables = AccessDenialGrade.ColumnRuleTables.NONE;
        private final List<SqlAnalysisService.AppliedRewrite> appliedRewrites = new ArrayList<>();
        private AccessDenialGrade.ColumnRuleTables lastPieceColumnRules = AccessDenialGrade.ColumnRuleTables.NONE;
        private List<SqlAnalysisService.AppliedRewrite> lastPieceNames = List.of();
        private AccessShaper shaper;

        private Gates(String userId, String workflowId, Long versionId) {
            this.userId = userId;
            this.workflowId = workflowId;
            this.versionId = versionId;
        }

        FederationSqlRunner.Gated gate(String fragmentSql, DbSource start) {
            if (!start.isActive()) {
                throw new FederationSqlRunner.Refused("DB Source 가 비활성 상태입니다.");
            }
            FederationQueryExecutor.Shaped shaped;
            try {
                // 조각은 문장의 version 으로 지난다 — 조각의 DB Source 로 다시 풀면 실행하는 사람의 Universe 가 그 DB Source 를
                // 묶을 때 그 Universe 의 이름·Access Rule 로 간다.
                shaped = federation.shape(fragmentSql, start, workflowId, userId, versionId);
            } catch (AccessRefusalException e) {
                // 권한 거부는 등급 그대로 올린다 — 조각 거부로 접으면 등급을 잃고, 그 문구가 조각이 읽는 table 이름을 싣는다.
                throw e;
            } catch (BusinessException e) {
                throw new FederationSqlRunner.Refused(e.getMessage(), e);
            }
            SemanticSqlGateway.Rewritten rewritten = shaped.rewritten();
            SemanticSqlGateway.Executable executable = shaped.executable();
            accessApplied |= executable.accessApplied();
            touchesMasked |= FederationQueryExecutor.touchesMasked(rewritten);
            distortions.addAll(executable.distortionContexts());
            accessRules.addAll(executable.accessRules());
            rewrites.addAll(executable.rewrites());
            lastPieceColumnRules = AccessDenialGrade.columnRuleTables(executable);
            lastPieceNames = rewritten.names();
            columnRuleTables = columnRuleTables.plus(lastPieceColumnRules);
            appliedRewrites.addAll(lastPieceNames);
            // 가릴 사전은 사람과 version 의 것이라 조각마다 같다.
            if (shaper == null && rewritten.target() != null) {
                shaper = rewritten.target().accessShaper();
            }
            DbSource runOn = rewritten.target() != null && rewritten.target().connection() != null
                    ? rewritten.target().connection() : start;
            String semanticTableName = rewritten.route().semanticTableNames().isEmpty() ? null : rewritten.route().semanticTableNames().get(0);
            return new FederationSqlRunner.Gated(executable.sql(), runOn, semanticTableName,
                    LoadLineageRegistry.semanticTableByTable(rewritten.names(), rewritten.route()),
                    rewritten.lineageAliasTrace(), rewritten.selectSourceTables(), rewritten.concatenations(),
                    executable.rewrites(), false, executable.loadMaskingTrace(rewritten),
                    rewritten.valueSources());
        }
    }
}
