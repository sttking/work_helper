package com.daquv.quvi.agent.nl2sql.tool;

import com.daquv.quvi.agent.common.AgentDomainState;
import com.daquv.quvi.service.tool.AbstractToolHandler;
import com.daquv.quvi.service.tool.ToolName;
import com.daquv.quvi.service.tool.ToolResponse;
import com.daquv.quvi.agent.nl2sql.tool.dto.RetrieveCodeMappingArgs;
import com.daquv.quvi.dto.listfolder.ListFolders;
import com.daquv.quvi.entity.CodeMapping;
import com.daquv.quvi.service.sl.codemapping.CodeMappingService;
import com.daquv.quvi.service.sl.codemapping.CodeRetriever;
import com.daquv.quvi.service.sl.codemapping.CombinedColumns;
import com.daquv.quvi.util.Strings;

import lombok.extern.slf4j.Slf4j;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Supplier;
import java.util.function.UnaryOperator;

/**
 * RetrieveCodeMapping tool — 등록된 Code Mapping 에서 코드명에 맞는 코드값 후보, 또는 코드값에 등록된 이름을 agent 에게
 * 돌려준다.
 *
 * <p>시스템은 SQL 의 값을 코드로 바꾸지 않는다 — agent 가 코드값을 쓰는 길은 이 도구 하나다. 후보와 코드가 여럿인
 * 이름의 코드 전부, mapping 설명을 그대로 내주고 고르는 일은 agent 에게 맡긴다 — 유사도 1위가 질문의 뜻이라는 보장이
 * 없다.
 *
 * <p>질의 agent 와 운영자 agent 가 공유한다. 읽을 version 은 {@link SemanticReadContext} 가 정한다. 질의 agent 는 원본을
 * 보고, 밖으로 나가는 자리(MCP 데이터 표면·operator tools)는 {@link Outbound} 를 받아 수집 값을 보는 사람의 판정으로 가린다.
 */
@Slf4j
public class RetrieveCodeMappingHandler extends AbstractToolHandler<AgentDomainState, RetrieveCodeMappingArgs> {

    public static final String TOOL_NAME = ToolName.RETRIEVE_CODE_MAPPING.wire();

    static final int DEFAULT_TOP_K = 10;
    static final int MAX_TOP_K = 50;
    // query 없이 값 전부를 달라는 호출의 상한 — 수집 mapping 은 수만 행일 수 있다.
    static final int MAX_ENTRIES = 300;
    // CodeMappingService 의 역매핑 label 선택(긴 이름, 같으면 사전순)과 같은 순서.
    private static final Comparator<String> LABEL_FIRST =
            Comparator.comparingInt(String::length).reversed().thenComparing(Comparator.naturalOrder());

    // 호출 시점에 읽는다 — 질의 agent 는 조립이 서비스를 받기 전에 이 핸들러를 만든다. 값으로 받으면 그 null 이
    // 굳어 서비스가 있는 배포에서도 NOT_CONFIGURED 로 답한다. 호출 때도 null 이면 Code Mapping 이 없는 조립이다.
    private final Supplier<CodeMappingService> codeMappingService;
    private final SemanticReadContext readContext;
    // null 이면 질의 agent 의 자리다 — 값을 원본으로 낸다.
    private final Outbound outbound;
    // null 이면 목록에 폴더를 싣지 않는다 — Code Mappings 화면의 폴더는 운영 화면의 것이라 질의 agent·MCP 데이터 표면에는 없다.
    private final Folders folders;

    /**
     * 나가는 값을 보는 사람의 판정으로 가린다. 계약: {@code pairs} 는 (이름, 코드값) 쌍이고, 같은 순서·같은 길이로 돌려준다.
     * 직접 입력 값은 그대로 둔다. 판정을 내지 못하면 수집 값을 통째로 가리거나 던진다 — 원본으로 접지 않는다.
     */
    @FunctionalInterface
    public interface Outbound {
        List<String[]> shown(CodeMapping mapping, List<String[]> pairs, String userId);
    }

    /** Code Mappings 화면의 폴더 — columnHint → 그 폴더. 계약: 화면이 폴더를 보이지 않는 사람이면 던지지 않고 빈 map 이다. */
    @FunctionalInterface
    public interface Folders {
        Map<String, ListFolders.Folder> byColumnHint();
    }

    public RetrieveCodeMappingHandler(Supplier<CodeMappingService> codeMappingService, SemanticReadContext readContext) {
        this(codeMappingService, readContext, null, null);
    }

    public RetrieveCodeMappingHandler(Supplier<CodeMappingService> codeMappingService, SemanticReadContext readContext,
                                      Outbound outbound) {
        this(codeMappingService, readContext, outbound, null);
    }

    public RetrieveCodeMappingHandler(Supplier<CodeMappingService> codeMappingService, SemanticReadContext readContext,
                                      Outbound outbound, Folders folders) {
        super(RetrieveCodeMappingArgs.class);
        this.codeMappingService = codeMappingService;
        this.readContext = readContext;
        this.outbound = outbound;
        this.folders = folders;
    }

    @Override
    public boolean canHandle(String toolName) {
        return ToolName.RETRIEVE_CODE_MAPPING.matches(toolName);
    }

    @Override
    public boolean concurrentSafe(String toolName) {
        return true;
    }

    @Override
    protected String handle(AgentDomainState agentState, String toolName, RetrieveCodeMappingArgs args) {
        CodeMappingService codeMappingService = this.codeMappingService.get();
        if (codeMappingService == null) {
            return ToolResponse.error(ToolResponse.NOT_CONFIGURED, "이 배포에는 Code Mapping 을 읽을 자리가 없습니다.");
        }
        Long versionId = readContext.versionId(agentState);
        if (versionId == null) {
            return ToolResponse.error(ToolResponse.PRECONDITION_NOT_MET, "versionId is not set");
        }
        String columnHint = Strings.stripToNull(args == null ? null : args.columnHint());
        List<String> wanted = args == null ? List.of() : codeValuesArg(args.codeValues());
        if (columnHint == null) {
            if (!wanted.isEmpty()) {
                return ToolResponse.error(ToolResponse.INVALID_ARGUMENT, "codeValues 는 columnHint 와 함께 쓴다 — "
                        + "인자 없이 불러 mapping 목록에서 columnHint 를 고른다.");
            }
            return ToolResponse.success(mappingList(codeMappingService, versionId));
        }
        Optional<CodeMapping> found = codeMappingService.findMapping(versionId, columnHint);
        if (found.isEmpty()) {
            List<String> registered = codeMappingService.listMappings(versionId).stream()
                    .map(CodeMapping::getColumnHint).toList();
            return ToolResponse.error(ToolResponse.INVALID_ARGUMENT, "columnHint '" + columnHint
                    + "' 로 등록된 Code Mapping 이 없습니다 — 등록된 columnHint: " + registered);
        }
        CodeMapping mapping = found.get();
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("columnHint", mapping.getColumnHint());
        data.put("description", mapping.getDescription());
        putCombinedColumns(data, mapping);
        String query = Strings.stripToNull(args.query());
        if (query != null && !wanted.isEmpty()) {
            return ToolResponse.error(ToolResponse.INVALID_ARGUMENT, "query 와 codeValues 는 함께 쓰지 않는다.");
        }
        String userId = agentState.getUserId();
        UnaryOperator<List<String[]>> shown = outbound == null ? null
                : pairs -> pairs.isEmpty() ? pairs : outbound.shown(mapping, pairs, userId);
        if (!wanted.isEmpty()) {
            putNamesOfCodes(data, codeMappingService.entriesOf(versionId, mapping), wanted, shown);
        } else if (query == null) {
            putEntries(data, codeMappingService.entriesOf(versionId, mapping), shown);
        } else {
            int topK = args.topK() == null ? DEFAULT_TOP_K : Math.max(1, Math.min(MAX_TOP_K, args.topK()));
            data.put("query", query);
            data.put("candidates", candidates(codeMappingService.search(versionId, mapping, query, topK), shown));
        }
        return ToolResponse.success(data);
    }

    private Map<String, Object> mappingList(CodeMappingService codeMappingService, Long versionId) {
        List<Map<String, Object>> mappings = new ArrayList<>();
        List<CodeMapping> registered = codeMappingService.listMappings(versionId);
        Map<String, Map<String, List<String>>> entries = codeMappingService.entriesByColumnHint(versionId, registered);
        Map<String, ListFolders.Folder> placed = folders == null ? Map.of() : folders.byColumnHint();
        for (CodeMapping m : registered) {
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("columnHint", m.getColumnHint());
            row.put("description", m.getDescription());
            putCombinedColumns(row, m);
            row.put("valueCount", entries.getOrDefault(m.getColumnHint(), Map.of()).size());
            ListFolders.Folder folder = placed.get(m.getColumnHint());
            if (folder != null) {
                row.put("folder", Map.of("id", folder.id(), "name", folder.name()));
            }
            mappings.add(row);
        }
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("mappings", mappings);
        data.put("count", mappings.size());
        return data;
    }

    // 조합이 아닌 mapping 에는 키를 싣지 않는다 — 빈 목록이 "조합인데 컬럼이 없다" 로 읽히지 않게.
    private static void putCombinedColumns(Map<String, Object> data, CodeMapping mapping) {
        List<CombinedColumns.Part> parts = CombinedColumns.parse(mapping.getCombinedColumns());
        if (!parts.isEmpty()) {
            data.put("combinedColumns", parts.stream().map(p -> p.table() + "." + p.column()).toList());
        }
    }

    private static void putEntries(Map<String, Object> data, Map<String, List<String>> nameToCode,
                                   UnaryOperator<List<String[]>> shown) {
        List<Named> kept = nameToCode.entrySet().stream().limit(MAX_ENTRIES)
                .map(e -> new Named(e.getKey(), e.getValue())).toList();
        List<Map<String, Object>> entries = new ArrayList<>();
        for (Named e : shownRows(kept, shown)) {
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("name", e.name());
            row.put("codeValues", e.codeValues());
            entries.add(row);
        }
        data.put("entries", entries);
        data.put("total", nameToCode.size());
        if (nameToCode.size() > entries.size()) {
            data.put("truncated", true);
        }
    }

    // 코드값 → 이름은 결과 표의 역매핑과 같은 값(trim 한 코드)으로 맞춘다. 한 코드에 이름이 여럿이면 전부 싣는다 —
    // 역매핑은 그중 하나를 label 로 고르지만, 도구는 고르지 않는다. 순서는 역매핑이 label 로 고르는 것이 앞에 오게 한다.
    private static void putNamesOfCodes(Map<String, Object> data, Map<String, List<String>> nameToCode, List<String> wanted,
                                        UnaryOperator<List<String[]>> shown) {
        Map<String, List<String>> namesByCode = new LinkedHashMap<>();
        for (String code : wanted) {
            namesByCode.putIfAbsent(code, new ArrayList<>());
        }
        for (Map.Entry<String, List<String>> e : nameToCode.entrySet()) {
            for (String code : e.getValue()) {
                List<String> names = namesByCode.get(CodeMappingService.codeKey(code));
                if (names != null && !names.contains(e.getKey())) {
                    names.add(e.getKey());
                }
            }
        }
        List<String> notFound = new ArrayList<>();
        List<String[]> pairs = new ArrayList<>();
        for (Map.Entry<String, List<String>> e : namesByCode.entrySet()) {
            if (e.getValue().isEmpty()) {
                notFound.add(e.getKey());
                continue;
            }
            e.getValue().sort(LABEL_FIRST);
            e.getValue().forEach(name -> pairs.add(new String[]{name, e.getKey()}));
        }
        // 가리는 것은 이름이다 — 코드값은 부른 쪽이 넘긴 것을 그대로 돌려준다. 순서는 가리기 전의 것이다.
        List<String[]> shownPairs = shown == null ? pairs : shown.apply(pairs);
        List<Map<String, Object>> codes = new ArrayList<>();
        int at = 0;
        for (Map.Entry<String, List<String>> e : namesByCode.entrySet()) {
            if (e.getValue().isEmpty()) {
                continue;
            }
            List<String> names = new ArrayList<>(e.getValue().size());
            for (int i = 0; i < e.getValue().size(); i++) {
                names.add(shownPairs.get(at++)[0]);
            }
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("codeValue", e.getKey());
            row.put("names", names);
            codes.add(row);
        }
        data.put("codes", codes);
        if (!notFound.isEmpty()) {
            data.put("notFound", notFound);
        }
    }

    private static List<String> codeValuesArg(List<String> raw) {
        if (raw == null) {
            return List.of();
        }
        List<String> out = new ArrayList<>();
        for (String v : raw) {
            String code = v == null ? "" : v.trim();
            if (!code.isEmpty() && !out.contains(code)) {
                out.add(code);
            }
        }
        return out;
    }

    private static List<Map<String, Object>> candidates(List<CodeRetriever.SearchResult> hits,
                                                        UnaryOperator<List<String[]>> shown) {
        List<Named> names = shownRows(hits.stream().map(h -> new Named(h.name(), h.codeValues())).toList(), shown);
        List<Map<String, Object>> out = new ArrayList<>();
        for (int i = 0; i < hits.size(); i++) {
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("rank", hits.get(i).rank());
            row.put("name", names.get(i).name());
            row.put("codeValues", names.get(i).codeValues());
            // 점수는 싣지 않는다 — 검색은 후보를 좁히는 참고일 뿐이라, 숫자를 주면 그것으로 고르게 된다.
            out.add(row);
        }
        return out;
    }

    private record Named(String name, List<String> codeValues) {
    }

    // 줄들을 (이름, 코드값) 쌍으로 펴 한 번에 가리고 다시 접는다 — 줄마다 가리면 수집 쿼리를 줄 수만큼 되짚는다. 코드값이 없는
    // 줄도 쌍 하나를 싣는다 — 그 이름도 나가는 값이다.
    private static List<Named> shownRows(List<Named> rows, UnaryOperator<List<String[]>> shown) {
        if (shown == null) {
            return rows;
        }
        List<String[]> pairs = new ArrayList<>();
        for (Named row : rows) {
            if (row.codeValues().isEmpty()) {
                pairs.add(new String[]{row.name(), null});
            }
            row.codeValues().forEach(code -> pairs.add(new String[]{row.name(), code}));
        }
        List<String[]> masked = shown.apply(pairs);
        List<Named> out = new ArrayList<>(rows.size());
        int at = 0;
        for (Named row : rows) {
            String name = masked.get(at)[0];
            List<String> codes = new ArrayList<>(row.codeValues().size());
            for (int i = 0; i < row.codeValues().size(); i++) {
                codes.add(masked.get(at + i)[1]);
            }
            out.add(new Named(name, codes));
            at += Math.max(1, row.codeValues().size());
        }
        return out;
    }
}
