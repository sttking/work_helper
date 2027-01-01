package com.daquv.quvi.service.dbbrowse;

import com.daquv.quvi.dto.dbbrowse.CompletionCatalogDto;
import com.daquv.quvi.dto.dbbrowse.CompletionCodesDto;
import com.daquv.quvi.dto.dbbrowse.DbBrowseTablesDto;
import com.daquv.quvi.entity.CodeMapping;
import com.daquv.quvi.entity.DbSource;
import com.daquv.quvi.entity.LayerVersion;
import com.daquv.quvi.entity.SemanticColumn;
import com.daquv.quvi.entity.SemanticTable;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.exception.ExceptionMessage;
import com.daquv.quvi.repository.TableScopedQueries;
import com.daquv.quvi.repository.SemanticColumnRepository;
import com.daquv.quvi.service.DbSourceService;
import com.daquv.quvi.service.sl.ColumnDescriptionHelper;
import com.daquv.quvi.service.sl.SemanticLayerService;
import com.daquv.quvi.service.sl.SlVersionService;
import com.daquv.quvi.service.sl.codemapping.CodeMappingCollectionService;
import com.daquv.quvi.service.sl.codemapping.CodeMappingService;
import com.daquv.quvi.service.sql.ExecutionUniverseResolver;
import com.daquv.quvi.util.Strings;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * SQL 편집기 자동완성의 재료 — 테이블 목록에 Semantic Layer(semantic table 이름·semantic column 라벨·조인)과 Code Mapping 을 얹는다.
 * 컬럼 후보는 권한 셰이핑을 지나야 해서 {@link DbBrowseService#completionColumns} 에 있다.
 *
 * <p>Semantic Layer 는 편집기 실행이 이름을 풀 때 쓰는 것과 같은 판이어야 한다
 * ({@link ExecutionUniverseResolver} → 그 Universe 의 main) — 갈리면 추천한 이름이 실행에서 안 풀린다.
 */
@Service
@RequiredArgsConstructor
public class DbBrowseCompletionService {

    /** 설명은 후보 옆 한 줄과 hover 에만 뜬다 — 긴 문서를 소스 전체 분량으로 실어 보내지 않는다. */
    private static final int MAX_DESCRIPTION = 300;
    /** 한 번에 내려주는 코드 수. 넘으면 화면이 앞글자를 붙여 다시 묻는다. */
    private static final int MAX_CODES = 200;

    private final DbBrowseService dbBrowseService;
    private final DbSourceService dbConnectionService;
    private final ExecutionUniverseResolver universeResolver;
    private final SlVersionService slVersionService;
    private final SemanticLayerService semanticLayerService;
    private final SemanticColumnRepository columnRepository;
    private final ColumnDescriptionHelper columnDescriptionHelper;
    private final CodeMappingService codeMappingService;
    private final CodeMappingCollectionService codeMappingCollectionService;

    public CompletionCatalogDto catalog(String userId, Long universeSourceId) {
        DbBrowseTablesDto listed = dbBrowseService.listTables(userId, universeSourceId, null);
        Long bindingId = listed.universeSourceId();
        List<CompletionCatalogDto.Table> tables = listed.tables().stream()
                .map(t -> new CompletionCatalogDto.Table(t.getTableName(), t.getTableSchema(),
                        t.getTableType(), shorten(t.getComment())))
                .toList();

        Long versionId = versionOf(userId, bindingId);
        if (versionId == null) {
            return new CompletionCatalogDto(bindingId, listed.dbType(), listed.schema(), tables,
                    List.of(), List.of(), List.of(), List.of());
        }

        // 한 Universe 가 여러 소스를 묶으면 다른 소스의 semantic table 이름은 이 편집기에서 안 풀린다.
        List<SemanticTable> models = semanticLayerService.getSemanticTables(versionId).stream()
                .filter(m -> Objects.equals(m.getUniverseSourceId(), bindingId))
                .toList();
        Map<Long, SemanticTable> tableById = models.stream()
                .collect(Collectors.toMap(SemanticTable::getTableId, Function.identity()));

        List<SemanticColumn> elements = models.isEmpty() ? List.of()
                : TableScopedQueries.columns(columnRepository, versionId,
                        List.copyOf(tableById.keySet())).stream()
                        .filter(e -> e.getColumn() != null && !e.getColumn().isBlank())
                        .filter(e -> e.getVisibility() == null || !e.getVisibility().isInactive())
                        .toList();
        columnDescriptionHelper.populate(elements);

        List<CompletionCatalogDto.Label> labels = new ArrayList<>();
        for (SemanticColumn e : elements) {
            SemanticTable model = tableById.get(e.getTableId());
            if (model == null) continue;
            labels.add(new CompletionCatalogDto.Label(model.getTableName(), model.getSchemaName(), e.getColumn(),
                    e.getName(), Strings.stripToNull(e.getLabel()), shorten(e.getDescription())));
        }

        return new CompletionCatalogDto(bindingId, listed.dbType(), listed.schema(), tables,
                models.stream()
                        .map(m -> new CompletionCatalogDto.SemanticTable(m.getName(), m.getTableName(),
                                m.getSchemaName(), shorten(m.getDescription())))
                        .toList(),
                labels,
                semanticLayerService.getJoins(versionId).stream()
                        .filter(j -> j.getExpr() != null && !j.getExpr().isBlank())
                        .map(j -> new CompletionCatalogDto.Join(j.getExpr(), shorten(j.getName())))
                        .toList(),
                List.copyOf(codeMappingService.loadCodeMappingsByVersion(versionId).keySet()));
    }

    /**
     * @param query 코드명·코드값에 들어 있어야 할 글자(대소문자 무시). 비면 앞에서부터 상한까지.
     */
    public CompletionCodesDto codes(String userId, Long universeSourceId, String column, String query) {
        Long versionId = versionOf(userId, universeSourceId);
        if (versionId == null || column == null || column.isBlank()) {
            return new CompletionCodesDto(column, List.of(), false);
        }
        // 매핑 키는 DB 컬럼명이지만 문장에 쓰인 대소문자와 다를 수 있다.
        Optional<Map.Entry<String, Map<String, List<String>>>> matched = codeMappingService
                .loadCodeMappingsByVersion(versionId).entrySet().stream()
                .filter(e -> e.getKey() != null && e.getKey().equalsIgnoreCase(column))
                .findFirst();
        if (matched.isEmpty()) {
            return new CompletionCodesDto(column, List.of(), false);
        }
        Map<String, List<String>> byName = matched.get().getValue();

        String needle = query == null ? "" : query.trim().toLowerCase(Locale.ROOT);
        List<CompletionCodesDto.Code> codes = new ArrayList<>();
        boolean truncated = false;
        // 캐시의 맵은 순서가 없다 — 이름순으로 고정해야 상한에서 잘리는 쪽이 요청마다 흔들리지 않는다.
        List<Map.Entry<String, List<String>>> sorted = byName.entrySet().stream()
                .filter(e -> e.getKey() != null)
                .sorted(Map.Entry.comparingByKey())
                .toList();
        for (Map.Entry<String, List<String>> entry : sorted) {
            List<String> values = entry.getValue();
            if (!needle.isEmpty() && !contains(entry.getKey(), needle)
                    && values.stream().noneMatch(v -> contains(v, needle))) {
                continue;
            }
            if (codes.size() == MAX_CODES) {
                truncated = true;
                break;
            }
            codes.add(new CompletionCodesDto.Code(entry.getKey(), values));
        }
        return new CompletionCodesDto(column, shown(userId, versionId, matched.get().getKey(), codes), truncated);
    }

    // 수집 값은 고객 DB 에서 읽은 원본이다 — 이 편집기는 관리 화면 묶음 밖이라 역할의 기본 판정으로, 값 화면·RetrieveCodeMapping
    // 과 같이 수집 쿼리의 라인리지로 가린다. 거르기·자르기는 원본으로 한 뒤 내보낼 줄만 가린다(편집기는 가린 컬럼의 필터를 막지 않는다).
    private List<CompletionCodesDto.Code> shown(String userId, Long versionId, String key,
                                                List<CompletionCodesDto.Code> codes) {
        if (codes.isEmpty()) {
            return codes;
        }
        // 가릴 mapping 을 못 찾으면 무엇을 가려야 하는지 모른다 — 원본을 내지 않고 목록을 거둔다.
        Optional<CodeMapping> mapping = codeMappingService.findMapping(versionId, key);
        if (mapping.isEmpty()) {
            return List.of();
        }
        // 이름마다 가리면 수집 쿼리를 이름 수만큼 되짚는다 — (이름, 코드값) 쌍으로 펴 한 번에 가리고 다시 접는다. 코드값이 없는
        // 이름도 쌍 하나를 싣는다 — 그 이름도 나가는 값이다.
        List<String[]> pairs = new ArrayList<>();
        for (CompletionCodesDto.Code code : codes) {
            if (code.values().isEmpty()) {
                pairs.add(new String[]{code.name(), null});
            }
            code.values().forEach(v -> pairs.add(new String[]{code.name(), v}));
        }
        List<String[]> masked = codeMappingCollectionService.pairsForCurrentViewer(mapping.get(), pairs, userId);
        List<CompletionCodesDto.Code> out = new ArrayList<>(codes.size());
        int at = 0;
        for (CompletionCodesDto.Code code : codes) {
            List<String> values = new ArrayList<>(code.values().size());
            for (int i = 0; i < code.values().size(); i++) {
                values.add(masked.get(at + i)[1]);
            }
            out.add(new CompletionCodesDto.Code(masked.get(at)[0], values));
            at += Math.max(1, code.values().size());
        }
        return out;
    }

    /** 지목한 소스가 호출자 범위 밖이면 여기서 거부된다({@code dbSourceForTurn}). */
    private Long versionOf(String userId, Long universeSourceId) {
        DbSource conn = dbConnectionService.dbSourceForTurn(userId, universeSourceId)
                .orElseThrow(() -> new BusinessException(ExceptionMessage.NOT_FOUND,
                        "연결된 DB Source 가 없습니다. 관리자에게 DB Source 지정을 요청하세요."));
        Long universeId = universeResolver.resolve(conn.getId(), userId);
        if (universeId == null) return null;
        return slVersionService.findMainVersionForUniverse(universeId)
                .map(LayerVersion::getVersionId)
                .orElse(null);
    }

    private static boolean contains(String text, String needle) {
        return text != null && text.toLowerCase(Locale.ROOT).contains(needle);
    }

    private static String shorten(String text) {
        String value = Strings.stripToNull(text);
        if (value == null || value.length() <= MAX_DESCRIPTION) return value;
        return value.substring(0, MAX_DESCRIPTION) + "…";
    }
}
