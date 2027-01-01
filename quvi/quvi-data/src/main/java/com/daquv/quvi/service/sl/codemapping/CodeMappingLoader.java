package com.daquv.quvi.service.sl.codemapping;

import com.daquv.quvi.dto.query.ColumnHeader;
import com.daquv.quvi.dto.query.SqlResult;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.util.*;

/**
 * NL2SQL 결과의 reverse Code Mapping 적용 + label 변환 헬퍼.
 *
 * <p>versionId NotNull contract: 호출자는 항상 명시적으로 versionId를 전달해야 한다
 * (customer flow는 QuviRuntimeConfigurationProvider에서 main versionId resolve, branch flow는 직접 전달).
 * 데이터 캐시는 {@link CodeMappingService}가 versionId 키로 관리하므로 여기서는 별도 캐시를 두지 않는다.
 *
 * <p>강제 wipe API는 제공하지 않는다 — 모든 무효화는 {@link com.daquv.quvi.service.event.SemanticCacheEvents}
 * 기반 이벤트로만 일어난다.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class CodeMappingLoader {

    private final CodeMappingService codeMappingService;

    public Map<String, Map<String, String>> loadCodeMapping(Long versionId) {
        if (versionId == null) {
            throw new IllegalArgumentException("versionId must not be null");
        }
        return codeMappingService.loadReversedCodeMappingsByVersion(versionId);
    }

    /** 조합 컬럼이 등록된 mapping 들 — 그 키는 {@link #loadCodeMapping} 이 돌려주는 사전의 키다. */
    public List<CodeMappingService.CombinedMapping> loadCombined(Long versionId) {
        if (versionId == null) {
            throw new IllegalArgumentException("versionId must not be null");
        }
        return codeMappingService.loadCombinedByVersion(versionId);
    }

    /**
     * 결과 캐리어에 코드 역매핑 적용 — resolver가 결정한 (resultCol → columnHint) 매핑을 따른다.
     *
     * <p>Agent mode에서 한글 alias / DB case 정규화 차이 등으로 결과 컬럼명이 columnHint와 다를 때 사용.
     * resultCol은 헤더에 실제로 존재하는 컬럼명이어야 한다 ({@link CodeMappingKeyResolver#resolve}가 보장).
     *
     * <p>positional 이행 — resultCol 을 헤더 인덱스({@link SqlResult#indexOf}, case-insensitive)로 1회
     * 해석한 뒤 각 행의 셀을 인덱스로 in-place 변형한다. 셀 값은 코드값(숫자일 수 있음)에서 라벨 문자열로
     * 덮이므로, 호출자는 <b>실제 한 값 이상 매핑된 컬럼</b>(반환값)의 헤더를
     * {@code ColumnType.VARCHAR} 로 re-type 해야 한다 — 부분 매핑이면
     * {@code Long}+{@code String} 혼합이 되어 헤더가 값에 대해 거짓말하게 된다.
     *
     * @param result                결과 캐리어 (in-place 수정)
     * @param reverseMap            columnHint → (code → name) 사전 (CodeMappingService.loadReversedCodeMappings 결과)
     * @param resultColToColumnHint 결과 컬럼명 → 매핑 대상 columnHint (CodeMappingKeyResolver.resolve 결과)
     * @return 실제로 한 값 이상 매핑된 <b>컬럼 인덱스</b> 집합(헤더 기준).
     */
    public Set<Integer> applyCodeMapping(SqlResult result,
            Map<String, Map<String, String>> reverseMap,
            Map<String, String> resultColToColumnHint) {
        if (result == null || result.isEmpty()
                || reverseMap == null || reverseMap.isEmpty()
                || resultColToColumnHint == null || resultColToColumnHint.isEmpty()) {
            return Set.of();
        }

        // 컬럼 → (헤더 인덱스, code→name 사전) 을 1회 해석 — 행마다 재조회 방지.
        // ⚠️ <b>헤더를 순회</b>한다. 반대로 (resultCol 이름 → indexOf) 로 되찾으면, 대소문자만 다른
        // 동명 컬럼이 같은 자리로 접힌다 — indexOf 가 case-insensitive first-match 이기 때문이다.
        // federation 이 정확히 그 모양이다(BigQuery main SHAPE ⋈ 첨부 표 shape): 두 항목이 모두 앞선
        // 첨부 표 컬럼을 가리켜 main 의 코드값이 통째로 역매핑에서 빠졌다(2026-08-03 관측, 변환 0건).
        List<ColumnHeader> columns = result.columns();
        int[] colIdx = new int[columns.size()];
        List<Map<String, String>> codeToNames = new ArrayList<>(columns.size());
        int targets = 0;
        for (int i = 0; i < columns.size(); i++) {
            ColumnHeader h = columns.get(i);
            String name = h == null ? null : h.name();
            if (name == null) continue;
            String columnHint = resultColToColumnHint.get(name);
            if (columnHint == null) {
                columnHint = lookupIgnoreCase(resultColToColumnHint, name);
            }
            if (columnHint == null) continue;
            Map<String, String> codeToName = reverseMap.get(columnHint);
            if (codeToName == null) continue;
            colIdx[targets] = i;
            codeToNames.add(codeToName);
            targets++;
        }
        if (targets == 0) {
            return Set.of();
        }

        Set<Integer> mappedColumns = new LinkedHashSet<>();
        int convertedCount = 0;
        for (Object[] row : result.rows()) {
            if (row == null) continue;
            for (int j = 0; j < targets; j++) {
                int idx = colIdx[j];
                if (idx >= row.length) continue;
                Object code = row[idx];
                if (code == null) continue;
                String mapped = codeToNames.get(j).get(CodeMappingService.codeKey(code));
                if (mapped != null) {
                    row[idx] = mapped;
                    mappedColumns.add(idx);
                    convertedCount++;
                }
            }
        }
        // batch 마다 불린다(ReverseCodeMappingApplier.BatchMapper) — INFO 로 올리면 큰 결과에서 batch 수만큼 줄이 쌓인다.
        log.debug("[CodeMap-rev] 종료: {} 행 / 대상 컬럼 {} / 변환 {}건 / re-type 컬럼 {}",
                result.rowCount(), targets, convertedCount, mappedColumns);
        return mappedColumns;
    }

    /** resolver 가 낸 키와 헤더 표기가 대소문자만 다를 때의 폴백. */
    private static String lookupIgnoreCase(Map<String, String> map, String name) {
        for (Map.Entry<String, String> e : map.entrySet()) {
            if (e.getKey() != null && e.getKey().equalsIgnoreCase(name)) {
                return e.getValue();
            }
        }
        return null;
    }
}
