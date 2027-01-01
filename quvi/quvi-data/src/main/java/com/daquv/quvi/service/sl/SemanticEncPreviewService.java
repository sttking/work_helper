package com.daquv.quvi.service.sl;

import com.daquv.quvi.entity.DbSource;
import com.daquv.quvi.entity.SemanticColumn;
import com.daquv.quvi.entity.SemanticTable;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.exception.ExceptionMessage;
import com.daquv.quvi.repository.SemanticColumnRepository;
import com.daquv.quvi.repository.SemanticTableRepository;
import com.daquv.quvi.service.universe.UniverseService;
import com.daquv.quvi.service.sl.manifest.ManifestColumns;
import com.daquv.quvi.util.Strings;
import com.daquv.quvi.service.sl.SemanticAccessRuleService.PreviewTarget;
import com.daquv.quvi.service.sql.EncWrapper;
import com.daquv.quvi.service.sql.analyze.SqlAnalyzer;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 암호화 컬럼 미리보기 — 이 테이블의 정책명이 실제로 어떤 SQL·게이트웨이 요청으로 나가는지 보여준다.
 * 감싸기만 하고 실행하지 않으며 권한 셰이핑도 거치지 않는다 — 보려는 것은 정책명이 어느 자리에 어떻게
 * 붙는가라, 셰이핑이 끼면 그 자리를 찾기 어렵다.
 *
 * <p>PROXY 연결이 아니면 런타임이 감싸지 않으므로 여기서도 감싸지 않는다 — 미리보기가 "적용됨" 인데
 * 실행은 평문으로 나가면 운영자가 화면을 믿고 정책명을 넣는다.
 */
@Slf4j
@Service
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class SemanticEncPreviewService {

    private static final int MAX_SHOW = 20;

    private final SemanticTableRepository tableRepository;
    private final SemanticColumnRepository columnRepository;
    private final SlVersionSerializer slVersionSerializer;
    private final SemanticAccessRuleService accessRuleService;
    private final UniverseService universeService;

    /**
     * @param sql 비우면 이 테이블을 참조하는 gold SQL 상위 {@value #MAX_SHOW}건을 표본으로 쓴다
     * @return {@code proxy=false} 면 {@code cases} 는 비고 {@code disabledReason} 이 실린다
     */
    public Map<String, Object> preview(Long versionId, Long tableId, String sql) {
        return preview(versionId, tableId, sql, null);
    }

    /**
     * 저장하기 전의 키 이름으로 본 미리보기 — 그 컬럼의 키 이름만 바꿔 gold SQL 표본을 감싼다.
     *
     * @param keyNames 그 컬럼에 걸 키 이름. 칸이 null 이면 저장된 값 그대로, 빈 문자열이면 지운 것으로 본다
     */
    public Map<String, Object> previewWithKeyNames(Long versionId, Long tableId, KeyNames keyNames) {
        return preview(versionId, tableId, null, keyNames);
    }

    /** 한 컬럼에 걸 Encryption Key Name·Decryption Key Name — {@link SemanticColumn#updatePolicyKeys} 와 같은 null·빈 값 규약. */
    public record KeyNames(Long columnId, String encKey, String decKey) {
    }

    private Map<String, Object> preview(Long versionId, Long tableId, String sql, KeyNames keyNames) {
        SemanticTable table = tableRepository.findById(new SemanticTable.PK(tableId, versionId))
                .orElseThrow(() -> new BusinessException(ExceptionMessage.NOT_FOUND,
                        "Semantic Table 을 찾을 수 없습니다: " + tableId));
        // 연결은 그 semantic table 이 가리키는 소스에서 푼다 — 소스를 여럿 든 Universe 에서 version 에 단수형을 물으면 답이 없다.
        DbSource connection = universeService.dbConnectionForBinding(table.getUniverseSourceId())
                .orElseThrow(() -> new BusinessException(ExceptionMessage.NOT_FOUND,
                        "Semantic Table 이 가리키는 DB Source 를 찾을 수 없습니다: tableId=" + tableId));

        Map<String, Object> out = new LinkedHashMap<>();
        out.put("columns", encColumns(versionId, tableId, keyNames));
        out.put("proxy", connection.isProxy());
        if (!connection.isProxy()) {
            out.put("disabledReason", "This DB Source is not a gateway (PROXY) connection, so encrypted columns "
                    + "are not handled. Queries run with plain values even if policy names are set.");
            out.put("matchedCount", 0);
            out.put("appliedCount", 0);
            out.put("rejectedCount", 0);
            out.put("cases", List.of());
            return out;
        }

        String dialect = connection.resolveDialect();
        Map<String, Object> manifest = slVersionSerializer.serialize(versionId);
        if (keyNames != null) {
            withKeyNames(manifest, table, keyNames);
        }
        List<PreviewTarget> samples = sql != null && !sql.isBlank()
                ? List.of(new PreviewTarget(null, null, sql.trim()))
                : accessRuleService.goldTargets(table, versionId, MAX_SHOW);

        List<Map<String, Object>> cases = new ArrayList<>();
        int applied = 0;
        int rejected = 0;
        for (PreviewTarget sample : samples) {
            if (cases.size() >= MAX_SHOW) break;
            EncWrapper.Result r = wrapAsRun(sample.sql(), dialect, manifest, table.getUniverseSourceId());
            Map<String, Object> c = new LinkedHashMap<>();
            c.put("evalCaseId", sample.caseNo());
            c.put("question", sample.question());
            c.put("originalSql", sample.sql());
            c.put("wrappedSql", r.sql());
            c.put("applied", r.applied());
            c.put("rejected", r.isRejected());
            c.put("rejection", r.rejection());
            c.put("sites", sites(r));
            c.put("decryptColumns", decryptColumns(r));
            if (!r.isRejected()) {
                // 게이트웨이로 나가는 요청 그대로 — 운영자가 이 JSON 을 상대편과 맞춰 본다.
                Map<String, Object> request = new LinkedHashMap<>();
                request.put("sql", r.sql());
                request.put("workflowId", "");
                request.put("userId", "");
                request.put("params", r.toRequestParams());
                c.put("request", request);
            }
            if (r.applied()) applied++;
            if (r.isRejected()) rejected++;
            cases.add(c);
        }

        log.debug("[enc preview] tableId={} samples={} shown={} applied={} rejected={}",
                tableId, samples.size(), cases.size(), applied, rejected);

        out.put("matchedCount", samples.size());
        out.put("appliedCount", applied);
        out.put("rejectedCount", rejected);
        out.put("cases", cases);
        return out;
    }

    // 런타임은 이름 해소(EXPRESSION() 전개 포함) 뒤에 감싸고 정책명은 물리 컬럼 이름으로 맞는다 — 원문 그대로 감싸면
    // semantic 이름으로 쓴 조건이 "변경 없음" 으로 보이고, 요청 JSON 의 sql 도 게이트웨이가 받을 문장이 아니다.
    // 키는 런타임처럼 이 semantic table 이 가리키는 소스의 것만 쓴다.
    private static EncWrapper.Result wrapAsRun(String sql, String dialect, Map<String, Object> manifest,
                                               Long sourceId) {
        SqlAnalyzer.Analysis analysis = SqlAnalyzer.analyze(sql, dialect, manifest, true);
        if (analysis.expressionRejection() != null) {
            return new EncWrapper.Result(sql, false, List.of(), List.of(), analysis.expressionRejection().message());
        }
        String resolved = analysis.rewrittenSql() != null ? analysis.rewrittenSql() : sql;
        return EncWrapper.wrap(resolved, dialect, EncWrapper.Keys.of(manifest, sourceId));
    }

    /** 이 semantic table 에서 정책명이 하나라도 적힌 컬럼 — 정책명이 없으면 표본이 전부 "변경 없음" 인 이유를 먼저 보인다. */
    private List<Map<String, Object>> encColumns(Long versionId, Long tableId, KeyNames keyNames) {
        List<Map<String, Object>> out = new ArrayList<>();
        for (SemanticColumn e : columnRepository.findByVersionIdAndTableIdOrderByNameAsc(versionId, tableId)) {
            String encKey = e.getEncKey();
            String decKey = e.getDecKey();
            if (keyNames != null && e.getColumnId() != null && e.getColumnId().equals(keyNames.columnId())) {
                encKey = keyName(keyNames.encKey(), encKey);
                decKey = keyName(keyNames.decKey(), decKey);
            }
            if (encKey == null && decKey == null) continue;
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("column", e.getColumn());
            m.put("name", e.getName());
            m.put("encKey", encKey);
            m.put("decKey", decKey);
            out.add(m);
        }
        return out;
    }

    // 감싸기는 manifest 의 열 이름으로 키를 찾는다 — 내려간 열도 실행될 수 있어 키를 싣는 자리라 함께 본다.
    private void withKeyNames(Map<String, Object> manifest, SemanticTable table, KeyNames keyNames) {
        SemanticColumn column = columnRepository.findById(new SemanticColumn.PK(keyNames.columnId(), table.getVersionId()))
                .orElseThrow(() -> new BusinessException(ExceptionMessage.NOT_FOUND,
                        "Semantic Column not found: " + keyNames.columnId()));
        String tableName = SemanticIdentityHelper.forTable(table);
        String columnName = SemanticIdentityHelper.forColumn(column);
        if (!(manifest.get("semantic_tables") instanceof List<?> tables)) {
            return;
        }
        for (Object t : tables) {
            if (!(t instanceof Map<?, ?> semanticTable) || !tableName.equals(semanticTable.get("name"))) continue;
            for (Map<String, Object> c : ManifestColumns.withInactive(semanticTable)) {
                if (columnName.equals(c.get("name"))) {
                    c.put("enc_key", keyName(keyNames.encKey(), Strings.blankToNull((String) c.get("enc_key"))));
                    c.put("dec_key", keyName(keyNames.decKey(), Strings.blankToNull((String) c.get("dec_key"))));
                }
            }
        }
    }

    private static String keyName(String requested, String saved) {
        if (requested == null) {
            return saved;
        }
        return requested.isBlank() ? null : requested.strip();
    }

    private static List<Map<String, Object>> sites(EncWrapper.Result r) {
        List<Map<String, Object>> out = new ArrayList<>();
        for (EncWrapper.Applied site : r.appliedSites()) {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("table", site.table());
            m.put("column", site.column());
            m.put("encKey", site.encKey());
            m.put("values", site.values());
            out.add(m);
        }
        return out;
    }

    private static List<Map<String, Object>> decryptColumns(EncWrapper.Result r) {
        List<Map<String, Object>> out = new ArrayList<>();
        for (EncWrapper.DecryptColumn column : r.decryptColumns()) {
            Map<String, Object> m = new LinkedHashMap<>();
            if (column.index() != null) {
                m.put("index", column.index());
            }
            m.put("resultColumn", column.resultColumn());
            m.put("sourceColumn", column.sourceColumn());
            m.put("decryptKeyName", column.decryptKeyName());
            out.add(m);
        }
        return out;
    }
}
