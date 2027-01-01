package com.daquv.quvi.service.sl.codemapping;

import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

import com.daquv.quvi.dto.query.ColumnMetadata;

import lombok.extern.slf4j.Slf4j;

/**
 * Rule-based code_mapping_key 추출 유틸리티.
 * LLM 호출 없이 동기적으로 결과 컬럼과 Code Mapping 키를 매칭합니다.
 *
 * <p>select_alias_trace 로 되짚을 수 있는 결과 컬럼은 그 원천 컬럼만 본다 — 원천에 Code Mapping 이 없으면 라벨을
 * 달지 않는다. 조립 결과의 되짚기는 호출자가 소속 적재표의 계보로 이미 물리 컬럼으로 옮겨 넘기므로 계보 홉을 다시 타지
 * 않는다. 되짚지 못한 컬럼은 계보가 출처를 주면 그것이 정하고, 그래도 모를 때만 이름(결과 컬럼명, columnMetadata 의
 * label)으로 찾는다. 이름이 이기면 다른 컬럼을 그 이름으로 바꿔 부른 결과에 엉뚱한 사전의 라벨이 붙는다.
 *
 * <p>SQL AST 추적은 {@code select_alias_trace} (SQL 분석 결과 필드)
 * 가 책임진다. 호출자가 그 결과를 그대로 넘긴다 (caller-supplied trace).
 *
 * <p><b>계보 홉이 필요한 이유</b>: 문장이 추출과 조립으로 갈리면 결과 컬럼의 trace 가 <b>적재 컬럼</b>
 * 에서 끊긴다 — 조립 SQL 이 아는 것은 거기까지다. 계보가 그 뒤를 잇는다.
 */
@Slf4j
public class CodeMappingKeyResolver {

    private CodeMappingKeyResolver() {
    }

    /**
     * 적재 컬럼 → 그 컬럼이 온 물리 컬럼. 계보가 없으면(집계·window·CASE 에서 나온 컬럼, 또는 적재
     * 자체가 없는 단일 문장) {@code null}.
     *
     * @param loadName 적재 테이블명. {@code null} 이면 소속 미상 — 같은 컬럼명이 적재 여럿에 다른
     *                 출처로 있으면 구현이 빈 값을 줘야 한다(아무거나 고르면 조용한 오답이다)
     */
    @FunctionalInterface
    public interface LineageHop {
        String physicalColumnOf(String loadName, String loadedColumn);
    }

    /**
     * <p>매칭은 case-insensitive로 수행한다 — DB(특히 PostgreSQL)는 unquoted alias를 lowercase로
     * 정규화하므로 row key 케이스가 metadata/codeMappingKeys와 어긋날 수 있기 때문.
     *
     * @param resultColumnNames 최종 SQL 결과의 컬럼명 리스트 (row.keySet() 그대로)
     * @param codeMappingKeys   Code Mapping 이 정의된 키(현재 경로에서는 canonical DB column) Set
     * @param aliasTrace        SQL 분석의 {@code select_alias_trace} 결과
     *                          (alias_lower → source_column). null/empty 면 이름으로만 찾는다.
     * @param columnMetadata    ExecuteSql 응답의 columnMetadata (참고용)
     * @return row 실제 key → 매칭된 codeMappingKey (canonical 형태)
     */
    public static Map<String, String> resolve(
            List<String> resultColumnNames,
            Set<String> codeMappingKeys,
            Map<String, String> aliasTrace,
            List<ColumnMetadata> columnMetadata) {
        return resolve(resultColumnNames, codeMappingKeys, aliasTrace, columnMetadata, null);
    }

    /**
     * @param lineage 적재 계보 홉 — 되짚지 못한 결과 컬럼에만 쓰인다. 조립 결과에만 넘긴다: 단일 문장·추출의 결과
     *                컬럼은 곧바로 물리 컬럼이라, 홉을 넘기면 적재된 같은 이름 컬럼의 사전을 빌린다
     */
    public static Map<String, String> resolve(
            List<String> resultColumnNames,
            Set<String> codeMappingKeys,
            Map<String, String> aliasTrace,
            List<ColumnMetadata> columnMetadata,
            LineageHop lineage) {

        Map<String, String> result = new HashMap<>();
        if (codeMappingKeys == null || codeMappingKeys.isEmpty()) {
            return result;
        }
        if (resultColumnNames == null || resultColumnNames.isEmpty()) {
            return result;
        }

        // codeMappingKeys를 lowercase 인덱스로 정규화 — case-insensitive 매칭의 lookup table.
        // 동일 lowercase로 충돌 시 마지막이 이김 (실제 환경에서 중복 등장 가능성 낮음).
        Map<String, String> codeMappingKeyByLower = new HashMap<>();
        for (String key : codeMappingKeys) {
            if (key != null) {
                codeMappingKeyByLower.put(key.toLowerCase(Locale.ROOT), key);
            }
        }

        Map<String, String> trace = aliasTrace != null ? aliasTrace : Map.of();

        for (String resultCol : resultColumnNames) {
            if (resultCol == null) continue;
            String resultColLower = resultCol.toLowerCase(Locale.ROOT);

            // 되짚을 수 있으면 원천 컬럼이 정한다 — 헤더 이름이 다른 코드 컬럼과 같아도 그 사전을 빌리지 않는다.
            String tracedSource = trace.get(resultColLower);
            if (tracedSource != null) {
                // 빈 값은 되짚었는데 출처가 없는 컬럼이다(값을 바꾼 표현) — 이름으로 다시 찾지 않는다.
                if (tracedSource.isBlank()) {
                    continue;
                }
                // 되짚기는 이미 물리 컬럼 어휘다 — 계보를 한 번 더 타면 그 물리 컬럼과 이름이 같은 다른 적재 컬럼의
                // 계보를 읽는다(조립 문장이 고른 적재표를 무시한다).
                String canonical = codeMappingKeyByLower.get(tracedSource.toLowerCase(Locale.ROOT));
                if (canonical != null) {
                    result.put(resultCol, canonical);
                    log.debug("CodeMapping SQL AST 매칭: {} → {} (alias trace)", resultCol, canonical);
                }
                continue;
            }

            // 계보가 출처를 주면 그것이 정한다 — 이름을 먼저 보면 다른 물리 컬럼에서 온 적재 컬럼이 그 이름의 사전을 빌린다.
            String lineagePhysical = lineage == null ? null : lineage.physicalColumnOf(null, resultCol);
            if (lineagePhysical != null) {
                String canonical = codeMappingKeyByLower.get(lineagePhysical.toLowerCase(Locale.ROOT));
                if (canonical != null) {
                    result.put(resultCol, canonical);
                    log.debug("CodeMapping 계보 매칭: {} → {} (적재 계보)", resultCol, canonical);
                }
                continue;
            }

            // 되짚지 못한 컬럼만 이름으로 찾는다.
            String directKey = codeMappingKeyByLower.get(resultColLower);
            if (directKey != null) {
                result.put(resultCol, directKey);
                log.debug("CodeMapping 직접 매칭: {} → {}", resultCol, directKey);
                continue;
            }

            if (columnMetadata != null) {
                for (ColumnMetadata meta : columnMetadata) {
                    if (meta.getColumn() == null || meta.getLabel() == null) continue;
                    String metaColumnLower = meta.getColumn().toLowerCase(Locale.ROOT);
                    String canonical = codeMappingKeyByLower.get(metaColumnLower);
                    if (canonical == null) continue;
                    if (resultColLower.equals(meta.getLabel().toLowerCase(Locale.ROOT))) {
                        result.put(resultCol, canonical);
                        log.debug("CodeMapping 메타데이터 매칭: {} → {} (label 일치)", resultCol, canonical);
                        break;
                    }
                }
            }
        }

        log.debug("CodeMappingKey 추출 완료: {} 매칭 (전체 {}컬럼)", result.size(), resultColumnNames.size());
        return result;
    }
}
