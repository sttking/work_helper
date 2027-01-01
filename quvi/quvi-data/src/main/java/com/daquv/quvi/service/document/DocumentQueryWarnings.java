package com.daquv.quvi.service.document;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

import org.springframework.stereotype.Component;

import com.daquv.quvi.entity.DbSource;
import com.daquv.quvi.entity.ColumnVisibility;
import com.daquv.quvi.entity.SemanticColumn;
import com.daquv.quvi.entity.SemanticTable;
import com.daquv.quvi.repository.TableScopedQueries;
import com.daquv.quvi.repository.SemanticAccessRuleRepository;
import com.daquv.quvi.repository.SemanticColumnRepository;
import com.daquv.quvi.repository.SemanticTableRepository;
import com.daquv.quvi.service.sql.analyze.SqlAnalyzer;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

/**
 * 등록 화면이 알릴 것 두 가지 — 문장이 읽는 표에 행 Access Rule 이 걸려 있음, 문장이 싣는 컬럼이 질의 표면에
 * 올라 있음. 둘 다 <b>막지 않는다</b>.
 *
 * <p>문장을 해석하지 못하면 행 권한 쪽은 경고로 기운다 — 경고 없이 허용하면 같은 결과가 운영자가 모르는
 * 채로 일어난다. 질의 표면 쪽은 알아볼 수 있을 때만 알린다.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class DocumentQueryWarnings {

    private final SemanticTableRepository tableRepository;
    private final SemanticColumnRepository columnRepository;
    private final SemanticAccessRuleRepository accessRuleRepository;

    /**
     * @param versionId 문장이 저장될 version — Masking 거절과 같은 version 을 본다. null 이면 볼 Semantic Layer 가 없어
     *                  해석 실패 경고만 낸다
     */
    public List<String> of(Long versionId, Long universeSourceId, DbSource connection, String sql,
                           DocumentQueryContract contract) {
        List<String> warnings = new ArrayList<>();
        SqlAnalyzer.Analysis analysis;
        try {
            analysis = SqlAnalyzer.analyze(sql, connection.resolveDialect(), null, false);
        } catch (RuntimeException e) {
            log.debug("[document-query] SqlAnalyzer 실패 — 행 권한 경고로 기운다: {}", e.toString(), e);
            analysis = null;
        }
        if (analysis == null || !analysis.valid() || analysis.references() == null
                || analysis.references().tables().isEmpty()) {
            warnings.add("Could not determine which tables this Document Query reads, so Access Rules on"
                    + " them could not be checked. Knowledge from it is visible to everyone in this Universe.");
            return warnings;
        }

        if (versionId == null) {
            return warnings;
        }
        // 분석은 schema 한정자를 떼고 테이블 이름만 준다 — 한 소스에 같은 이름의 테이블이 여럿(schema 만 다름)이면
        // 그 모두를 문장이 읽는 표로 본다. 두 경고 모두 막지 않고 알리기만 하므로 빠뜨리는 쪽보다 더 알리는 쪽이 맞다.
        List<SemanticTable> models = new ArrayList<>();
        for (String table : analysis.references().tables()) {
            String bare = lastSegment(table);
            for (SemanticTable model : tableRepository.findAllByVersionIdAndTableNameIgnoreCase(
                    versionId, bare)) {
                if (universeSourceId.equals(model.getUniverseSourceId())) {
                    models.add(model);
                }
            }
        }
        if (models.isEmpty()) {
            return warnings;
        }

        List<Long> tableIds = models.stream().map(SemanticTable::getTableId).toList();
        Set<String> ruled = new LinkedHashSet<>();
        TableScopedQueries.accessRules(accessRuleRepository, versionId, tableIds)
                .forEach(rule -> models.stream()
                        .filter(m -> m.getTableId().equals(rule.getTableId()))
                        .forEach(m -> ruled.add(displayName(m, models))));
        if (!ruled.isEmpty()) {
            warnings.add("Access Rules apply to " + String.join(", ", ruled) + ". Knowledge extracted from"
                    + " this Document Query is visible to everyone in this Universe regardless of those rules.");
        }

        Set<String> exposed = exposedColumns(analysis, contract, models, versionId);
        if (!exposed.isEmpty()) {
            warnings.add("These columns are still on the query surface: " + String.join(", ", exposed)
                    + ". Set them to EXCLUDED in the Semantic Layer if the prose should only be read through Documents.");
        }
        return warnings;
    }

    /** body·맥락 컬럼이 되짚어 가는 원본 컬럼 중 INCLUDED 인 것. */
    private Set<String> exposedColumns(SqlAnalyzer.Analysis analysis, DocumentQueryContract contract,
                                       List<SemanticTable> models, Long versionId) {
        Set<String> sourceColumns = new LinkedHashSet<>();
        Map<String, String> trace = analysis.selectAliasTrace();
        List<String> carried = new ArrayList<>(contract.contextColumns());
        carried.add(DocumentQueryContract.BODY);
        for (String alias : carried) {
            String source = trace == null ? null : trace.get(alias.toLowerCase(Locale.ROOT));
            if (source != null) {
                sourceColumns.add(lastSegment(source).toLowerCase(Locale.ROOT));
            }
        }
        Set<String> exposed = new LinkedHashSet<>();
        if (sourceColumns.isEmpty()) {
            return exposed;
        }
        for (SemanticTable model : models) {
            for (SemanticColumn element : columnRepository.findByVersionIdAndTableIdOrderByNameAsc(
                    versionId, model.getTableId())) {
                if (element.getVisibility() == ColumnVisibility.INCLUDED && element.getColumn() != null
                        && sourceColumns.contains(element.getColumn().toLowerCase(Locale.ROOT))) {
                    exposed.add(displayName(model, models) + "." + element.getColumn());
                }
            }
        }
        return exposed;
    }

    // 같은 이름의 테이블이 함께 걸렸으면 schema 를 붙여 어느 쪽인지 보인다.
    private static String displayName(SemanticTable model, List<SemanticTable> models) {
        boolean shared = models.stream().anyMatch(other -> other != model
                && other.getTableName() != null && other.getTableName().equalsIgnoreCase(model.getTableName()));
        String schema = model.getSchemaName();
        return shared && schema != null && !schema.isBlank()
                ? schema + "." + model.getTableName() : model.getTableName();
    }

    private static String lastSegment(String name) {
        int dot = name.lastIndexOf('.');
        String segment = dot < 0 ? name : name.substring(dot + 1);
        return segment.replace("\"", "").replace("`", "");
    }
}
