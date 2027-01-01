package com.daquv.quvi.service.sl.codemapping;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

import com.daquv.quvi.dto.query.ColumnHeader;
import com.daquv.quvi.dto.query.ColumnType;
import com.daquv.quvi.dto.query.SqlResult;
import com.daquv.quvi.service.sl.retrieval.JoinAdjacencyIndexLoader;
import com.daquv.quvi.service.sql.analyze.SelectAliasTrace;

import org.springframework.stereotype.Service;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

/**
 * SQL 실행 결과 rows 에 reverse Code Mapping(codeValue → 사용자 라벨)을 적용하는 공용 서비스.
 * 결과 컬럼에서 columnHint 를 판정해 적용한다.
 *
 * <p>pred 경로({@code ExecuteSqlHandler})와 eval 의 gold 경로({@code EvalComparisonService})가
 * 공유하는 단일 구현이다 — 두 경로가 같은 label 공간에서 비교되도록 보장하며, reverse 로직이
 * 두 벌로 갈라져 drift 하는 것을 막는다.
 *
 * <p>reverse map 은 codeValue → name 사전이므로, 이미 label 인 값에는 매칭 키가 없어 no-op —
 * 결과가 code 로 나오든 label 로 나오든 적용이 안전하다(idempotent-safe).
 *
 * <p>적용은 두 진입점을 둔다: 전량이 힙에 있는 gold/small pred 는 {@link #apply} 한 방에,
 * streaming spill 은 {@link #newBatchMapper} 로 받은 {@link BatchMapper} 를
 * batch 마다 호출한다 — 두 경로가 같은 resolve/변환 코어를 공유한다.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class ReverseCodeMappingApplier {

    private final CodeMappingLoader codeMappingLoader;
    private final JoinAdjacencyIndexLoader joinAdjacencyIndexLoader;

    /**
     * 결과 컬럼을 등록된 코드 컬럼에 잇는 근거. 셋 다 없어도 된다 — 없으면 결과 컬럼명 직접 매칭만 한다.
     *
     * @param selectAliasTrace SQL 분석의 {@code select_alias_trace}(alias_lower → source_column). null 허용
     * @param concatenations   이어 붙인 결과 헤더 — 조합 컬럼이 등록된 mapping 에 잇는 재료. null 이면
     *                         {@link SelectAliasTrace.Concatenations#NONE}
     * @param lineage          적재 계보 홉 — 결과가 조립 문장에서 나왔을 때 적재 컬럼 뒤를 잇는다. null 허용
     */
    public record Evidence(Map<String, String> selectAliasTrace,
                           SelectAliasTrace.Concatenations concatenations,
                           CodeMappingKeyResolver.LineageHop lineage) {
        public static final Evidence NONE = new Evidence(null, null, null);

        public Evidence {
            if (concatenations == null) {
                concatenations = SelectAliasTrace.Concatenations.NONE;
            }
        }
    }

    /**
     * 전량이 힙에 있는 경로용 one-shot 진입점.
     *
     * @param userId    Version 결정에도 적용 여부에도 쓰이지 않는다 — null 이어도 적용한다.
     * @param versionId 호출자가 이미 resolve 한 non-null — null 이면 {@link IllegalArgumentException}
     * @param evidence  null 이면 {@link Evidence#NONE}
     * @param result    결과 캐리어 (in-place 수정 — 셀 값이 코드에서 라벨 문자열로 덮인다)
     * @return {@link BatchMapper#mappedColumnIndices()} 와 같은 계약. no-op 이면 빈 집합.
     */
    public Set<Integer> apply(String userId, Long versionId, Evidence evidence, SqlResult result) {
        if (result == null || result.isEmpty()) {
            return Set.of();
        }
        BatchMapper mapper = newBatchMapper(userId, versionId, evidence);
        if (mapper == null) {
            return Set.of();
        }
        mapper.apply(result.columns(), result.rows());
        return mapper.mappedColumnIndices();
    }

    /**
     * 라벨이 덮인 컬럼의 헤더 타입을 {@link ColumnType#VARCHAR} 로 정정한 캐리어(행 배열 공유).
     * 한 값이라도 매핑됐으면 선언 타입(BIGINT 등)이 더는 그 컬럼을 대변하지 않으므로 컬럼 전체를 잡는다.
     * 바꿀 게 없으면 입력을 그대로 반환한다.
     *
     * <p>{@link #apply} 와 짝이다 — 값만 덮고 헤더를 두면 소비처(차트)가 라벨 컬럼을 metric 으로
     * 오분류한다. 적용 경로가 늘 때 이 한 줄을 다시 기억하지 않도록 여기 둔다.
     */
    public static SqlResult retypeMapped(SqlResult result, Set<Integer> mappedCols) {
        if (result == null) {
            return null;
        }
        List<ColumnHeader> retyped = retypeVarchar(result.columns(), mappedCols);
        return retyped == result.columns() ? result : result.withColumns(retyped);
    }

    /** {@code mappedCols} 인덱스의 헤더 타입만 VARCHAR 로 바꾼 리스트. 무변경이면 입력을 그대로
     *  반환(참조 동일성이 곧 무변경 신호). */
    public static List<ColumnHeader> retypeVarchar(List<ColumnHeader> columns, Set<Integer> mappedCols) {
        if (columns == null || mappedCols == null || mappedCols.isEmpty()) {
            return columns;
        }
        List<ColumnHeader> out = null;
        for (int idx : mappedCols) {
            if (idx >= 0 && idx < columns.size() && columns.get(idx).type() != ColumnType.VARCHAR) {
                if (out == null) {
                    out = new ArrayList<>(columns);
                }
                out.set(idx, out.get(idx).withType(ColumnType.VARCHAR));
            }
        }
        return out != null ? out : columns;
    }

    /**
     * 등록된 코드 컬럼마다 코드값 → 라벨 사전 한 벌씩. 조합 mapping 은 뺀다 — 그 사전의 코드는 이어 붙인 값이라
     * 컬럼 하나의 값과 견줄 수 없다. 채점이 코드값과 이름을 같은 값으로 볼 때 쓴다.
     *
     * @return 등록된 mapping 이 없으면 빈 목록. versionId 가 null 이면 {@link IllegalArgumentException}
     */
    public List<Map<String, String>> dictionaries(String userId, Long versionId) {
        if (versionId == null) {
            throw new IllegalArgumentException("versionId must not be null");
        }
        Map<String, Map<String, String>> reverseMap = codeMappingLoader.loadCodeMapping(versionId);
        if (reverseMap == null || reverseMap.isEmpty()) {
            return List.of();
        }
        Set<String> combinedKeys = new LinkedHashSet<>();
        codeMappingLoader.loadCombined(versionId).forEach(m -> combinedKeys.add(m.key()));
        List<Map<String, String>> out = new ArrayList<>();
        for (Map.Entry<String, Map<String, String>> e : reverseMap.entrySet()) {
            if (combinedKeys.contains(e.getKey()) || e.getValue() == null || e.getValue().isEmpty()) {
                continue;
            }
            out.add(new LinkedHashMap<>(e.getValue()));
        }
        return out;
    }

    /**
     * reverse map 로드 + matchSpace 결정을 마친 resolver 상태를 캡슐화한다.
     * <b>적용 대상이 없으면 null</b>(매핑 미등록, 또는 집합 연산이 든 문장). 로드 실패는 null 이 아니라 예외로 올라간다.
     *
     * @param versionId 호출자가 이미 resolve 한 non-null — null 이면 {@link IllegalArgumentException}
     * @param evidence  null 이면 {@link Evidence#NONE}
     */
    public BatchMapper newBatchMapper(String userId, Long versionId, Evidence evidence) {
        // 요청자 신원은 보지 않는다 — RetrieveCodeMapping 이 신원 없이 코드를 내주므로, 여기서 신원으로 거르면 같은 요청에서
        // agent 가 그 코드로 거른 값이 라벨 없이 코드로 나간다.
        // null 을 "Code Mapping 없음" 으로 접으면 Version 을 풀지 않은 호출자의 결과가 라벨 없이 코드로 나간다.
        if (versionId == null) {
            throw new IllegalArgumentException("versionId must not be null");
        }
        Evidence given = evidence == null ? Evidence.NONE : evidence;
        // 집합 연산이 든 문장의 결과 컬럼은 전부 되짚지 못한 것이다 — 헤더 이름은 첫 갈래가 정하는데 값은 모든 갈래에서 온다.
        // 첫 갈래의 코드표를 대면 뒤 갈래의 겹치는 코드가 엉뚱한 이름이 되고, 겹치지 않는 코드는 코드로 남는다.
        if (given.concatenations().setOperation()) {
            log.debug("[CodeMap-rev] 집합 연산 결과 — 라벨을 달지 않음: versionId={}", versionId);
            return null;
        }
        // 로드 실패는 삼키지 않고 전파한다 — null 로 돌리면 코드값이 라벨 없이 그대로 사용자에게 나간다.
        Map<String, Map<String, String>> reverseMap = codeMappingLoader.loadCodeMapping(versionId);
        if (reverseMap == null || reverseMap.isEmpty()) {
            log.debug("[CodeMap-rev] reverse map 비어있음 (등록된 Code Mapping 없음): versionId={}", versionId);
            return null;
        }

        // 매칭 공간은 등록된 코드 컬럼 전체 — 어떤 결과 컬럼이 코드 컬럼인지는 결과 컬럼
        // (헤더 + selectAliasTrace)이 결정한다. WHERE 절이 어느 컬럼을 거르는지는
        // SELECT 결과의 컬럼 구성과 무관하므로 매칭 공간을 좁히는 근거가 되지 못한다.
        // 단 조합 mapping 은 컬럼 하나짜리 매칭에서 뺀다 — 그 사전의 코드는 이어 붙인 값이라, 조각 컬럼 하나의
        // 값을 거기서 찾으면 우연히 겹친 키에 엉뚱한 이름이 붙는다.
        List<CodeMappingService.CombinedMapping> combined = codeMappingLoader.loadCombined(versionId);
        Set<String> matchSpace = new LinkedHashSet<>(reverseMap.keySet());
        combined.forEach(m -> matchSpace.remove(m.key()));
        log.debug("[CodeMap-rev] 준비: matchSpace={}, 조합 {}건", matchSpace, combined.size());
        return new BatchMapper(reverseMap, matchSpace, withEvidenceTrace(given), given.lineage(),
                versionId, combined, given.concatenations());
    }

    // 추론(searched CASE)은 별칭 되짚기가 못 짚은 자리만 담고, 그 자리의 되짚기는 별칭 이름 그대로라 덮어 쓴다.
    // 컬럼 둘 이상을 이어 붙인 헤더는 별칭 되짚기에 없어 이름으로 찾히는데, 그 값은 어느 컬럼 하나의 값도 아니다 —
    // 빈 값("되짚었고 출처 없음")으로 실어 이름이 같은 컬럼의 사전을 빌리지 않게 한다. 라벨은 조합 매칭만 단다.
    private static Map<String, String> withEvidenceTrace(Evidence evidence) {
        Map<String, String> selectAliasTrace = evidence.selectAliasTrace();
        SelectAliasTrace.Concatenations concatenations = evidence.concatenations();
        if (concatenations.codeValueTrace().isEmpty() && concatenations.byHeader().isEmpty()) {
            return selectAliasTrace;
        }
        Map<String, String> merged = selectAliasTrace == null ? new LinkedHashMap<>()
                : new LinkedHashMap<>(selectAliasTrace);
        merged.putAll(concatenations.codeValueTrace());
        concatenations.byHeader().keySet().forEach(header -> merged.put(header.toLowerCase(Locale.ROOT), ""));
        return merged;
    }

    /**
     * reverse code mapping 의 batch 적용기. 첫 batch 의 <b>헤더</b>로 resultCol→columnHint 를 1회 해석한 뒤
     * 이후 모든 batch 에 같은 매핑을 적용한다 — streaming spill 에서 전량을 힙에 들지 않기 위함. 컬럼은
     * execution 내내 안정적이라(header 고정) 첫 batch 로 해석한 매핑이 전체에 유효하다.
     *
     * <p>positional 이행 — 첫 batch 의 keySet(금지 패턴) 대신 header 컬럼명으로 해석한다.
     */
    public final class BatchMapper {
        private final Map<String, Map<String, String>> reverseMap;
        private final Set<String> matchSpace;
        private final Map<String, String> selectAliasTrace;
        private final CodeMappingKeyResolver.LineageHop lineage;
        private final Long versionId;
        private final List<CodeMappingService.CombinedMapping> combined;
        private final SelectAliasTrace.Concatenations concatenations;
        private Map<String, String> resultColToColumnHint;
        private boolean resolved;
        private final Set<Integer> mappedColumnIndices = new LinkedHashSet<>();

        BatchMapper(Map<String, Map<String, String>> reverseMap, Set<String> matchSpace,
                    Map<String, String> selectAliasTrace,
                    CodeMappingKeyResolver.LineageHop lineage, Long versionId,
                    List<CodeMappingService.CombinedMapping> combined,
                    SelectAliasTrace.Concatenations concatenations) {
            this.reverseMap = reverseMap;
            this.matchSpace = matchSpace;
            this.selectAliasTrace = selectAliasTrace;
            this.lineage = lineage;
            this.versionId = versionId;
            this.combined = combined;
            this.concatenations = concatenations;
        }

        /** in-place — 넘긴 {@code batch} 의 셀이 라벨 문자열로 덮인다. */
        public void apply(List<ColumnHeader> columns, List<Object[]> batch) {
            if (columns == null || batch == null || batch.isEmpty()) {
                return;
            }
            if (!resolved) {
                List<String> resultColumnNames = new ArrayList<>(columns.size());
                for (ColumnHeader h : columns) {
                    resultColumnNames.add(h != null ? h.name() : null);
                }
                resultColToColumnHint = CodeMappingKeyResolver.resolve(
                        resultColumnNames, matchSpace, selectAliasTrace, null, lineage);
                resolveCombined(resultColumnNames);
                resolved = true;
                log.debug("[CodeMap-rev] resultCol → columnHint 매칭: {}", resultColToColumnHint);
            }
            if (resultColToColumnHint.isEmpty()) {
                return;
            }
            // batch 는 header 를 공유하는 캐리어로 감싼다(행 배열 공유 — 셀 in-place 변형이 원본에 반영).
            mappedColumnIndices.addAll(codeMappingLoader.applyCodeMapping(
                    new SqlResult(columns, batch), reverseMap, resultColToColumnHint));
        }

        // SL join 등식은 문장의 등식으로 못 이은 헤더가 있을 때만 읽는다 — join 조각 분석이라 첫 회가 비싸다.
        private void resolveCombined(List<String> resultColumnNames) {
            if (combined.isEmpty() || concatenations.byHeader().isEmpty()) {
                return;
            }
            Map<String, List<SelectAliasTrace.SourceColumn>> pending = new LinkedHashMap<>();
            for (String name : resultColumnNames) {
                List<SelectAliasTrace.SourceColumn> parts = name == null || resultColToColumnHint.containsKey(name)
                        ? null : concatenations.byHeader().get(name.toLowerCase(Locale.ROOT));
                if (parts != null) {
                    pending.put(name, parts);
                }
            }
            if (pending.isEmpty()) {
                return;
            }
            matchCombined(pending, new CombinedColumnMatcher(concatenations.equalities()));
            if (!pending.isEmpty()) {
                List<SelectAliasTrace.ColumnEquality> all = new ArrayList<>(concatenations.equalities());
                all.addAll(joinAdjacencyIndexLoader.columnEqualities(versionId));
                matchCombined(pending, new CombinedColumnMatcher(all));
            }
        }

        private void matchCombined(Map<String, List<SelectAliasTrace.SourceColumn>> pending,
                                   CombinedColumnMatcher matcher) {
            pending.entrySet().removeIf(e -> {
                String key = matcher.match(e.getValue(), combined);
                if (key == null) {
                    return false;
                }
                // resolve 가 돌려준 map 은 가변이다 — 컬럼 하나짜리 매칭 결과에 조합 매칭을 얹는다.
                resultColToColumnHint.put(e.getKey(), key);
                log.info("[CodeMap-rev] 조합 매칭: {} → {}", e.getKey(), key);
                return true;
            });
        }

        /**
         * 처리한 batch 들에서 <b>실제로 한 값 이상 매핑된</b> 컬럼 인덱스(헤더 기준) — 호출자는 이
         * 컬럼들의 헤더를 {@code ColumnType.VARCHAR} 로 re-type 해야 헤더가 값에 대해 거짓말하지 않는다.
         */
        public Set<Integer> mappedColumnIndices() {
            return mappedColumnIndices;
        }
    }
}
