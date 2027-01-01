package com.daquv.quvi.agent.tool;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

import com.daquv.quvi.service.tool.AbstractToolHandler;
import com.daquv.quvi.service.tool.ToolName;
import com.daquv.quvi.service.tool.ToolResponse;
import com.daquv.quvi.agent.tool.dto.ListDocumentsArgs;
import com.daquv.quvi.service.SettingService;
import com.daquv.quvi.service.document.DocumentEntries;
import com.daquv.quvi.service.document.DocumentEntryService;

import lombok.extern.slf4j.Slf4j;

/**
 * Semantic Layer 화면의 Document 탭을 읽는다. view 가 없으면 이 대화의 version 이 보는 Document 항목과 drift·인용 문제 — drift 한
 * 항목(쓴 뒤 본문이 바뀐 것), 그다음 인용이 서 있는 문서에 닿지 않는 항목을 먼저 놓는다(고칠 차례가 그 순서다). 나머지 view 는
 * Document Query 의 것이다({@link DocumentQueryReadHandler}, 목록의 폴더는 {@link ListFolderPart}).
 */
@Slf4j
public class ListDocumentsHandler extends AbstractToolHandler<ToolState, ListDocumentsArgs> {

    static final int DEFAULT_LIMIT = 30;
    static final int MAX_LIMIT = 100;

    static final String DOCUMENTS = "documents";
    static final String DOCUMENT_QUERIES = "documentQueries";
    static final String DOCUMENT_QUERY = "documentQuery";
    static final String TRIAL_RUN = "trialRun";
    static final String FOLDERS = ListFolderPart.VIEW;
    private static final List<String> VIEWS = List.of(DOCUMENTS, DOCUMENT_QUERIES, DOCUMENT_QUERY, TRIAL_RUN, FOLDERS);

    private final DocumentEntries entries;
    private final DocumentEntryService entryService;
    private final SettingService settingService;
    private final DocumentQueryReadHandler queries;
    private final ListFolderPart folders;

    /**
     * @param queries Document Query 의 view 를 읽는 것 — 그 bean 이 없는 자리(시험 context)에서는 null 이고, 그 view 는 거절된다
     * @param folders Document Query 목록의 폴더 — null 이면 view folders 가 거절된다
     */
    public ListDocumentsHandler(DocumentEntries entries, DocumentEntryService entryService,
                                SettingService settingService, DocumentQueryReadHandler queries,
                                ListFolderPart folders) {
        super(ListDocumentsArgs.class);
        this.entries = entries;
        this.entryService = entryService;
        this.settingService = settingService;
        this.queries = queries;
        this.folders = folders;
    }

    @Override
    public boolean canHandle(String toolName) {
        return ToolName.LIST_DOCUMENTS.matches(toolName);
    }

    @Override
    public boolean concurrentSafe(String toolName) {
        return true;
    }

    @Override
    protected String handle(ToolState state, String toolName, ListDocumentsArgs args) {
        String view;
        try {
            view = args.view() == null || args.view().isBlank() ? DOCUMENTS
                    : ReadToolResponse.oneOf("view", args.view(), VIEWS);
        } catch (ReadToolResponse.Rejected e) {
            return e.response;
        }
        if (FOLDERS.equals(view)) {
            return folders == null
                    ? ToolResponse.error(ToolResponse.TOOL_NOT_AVAILABLE, "Document Query folders cannot be read here.")
                    : folders.read();
        }
        if (!DOCUMENTS.equals(view)) {
            if (queries == null) {
                return ToolResponse.error(ToolResponse.TOOL_NOT_AVAILABLE, "Document Queries cannot be read here.");
            }
            return switch (view) {
                case DOCUMENT_QUERIES -> queries.list(state);
                case DOCUMENT_QUERY -> queries.get(state, args);
                default -> queries.trialRun(state, args);
            };
        }
        Long universeId = UniverseScope.universeIdOf(state, settingService);
        if (universeId == null) {
            return UniverseScope.notConfigured(state);
        }
        String query = args.query() == null ? "" : args.query().trim().toLowerCase(Locale.ROOT);
        boolean driftedOnly = Boolean.TRUE.equals(args.driftedOnly());
        boolean citationIssuesOnly = Boolean.TRUE.equals(args.citationIssuesOnly());
        // 화면의 Branch 전체 인용 점검과 같은 판정이다 — 쓴 설명마다 따로 재면 화면과 다른 목록이 나올 수 있다.
        Map<String, List<String>> citationIssues = entryService.citationIssues(universeId, state.getVersionId());
        int limit = args.limit() == null ? DEFAULT_LIMIT : Math.max(1, Math.min(MAX_LIMIT, args.limit()));

        List<DocumentEntries.Effective> matched = new ArrayList<>();
        for (DocumentEntries.Effective e : entries.standing(universeId, state.getVersionId())) {
            if (driftedOnly && !e.drifted()) continue;
            if (citationIssuesOnly && !citationIssues.containsKey(e.name())) continue;
            if (!query.isEmpty() && !contains(e.name(), query) && !contains(e.description(), query)) continue;
            matched.add(e);
        }
        matched.sort(Comparator.comparing((DocumentEntries.Effective e) -> !e.drifted())
                .thenComparing(e -> !citationIssues.containsKey(e.name()))
                .thenComparing(DocumentEntries.Effective::name));

        List<Map<String, Object>> rows = new ArrayList<>();
        for (DocumentEntries.Effective e : matched.subList(0, Math.min(limit, matched.size()))) {
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("name", e.name());
            row.put("description", e.description());
            row.put("written", e.written() != null);
            row.put("drifted", e.drifted());
            if (citationIssues.containsKey(e.name())) {
                row.put("citationIssues", citationIssues.get(e.name()));
            }
            if (e.written() != null) {
                row.put("generatedName", e.document().getName());
                row.put("generatedDescription", e.document().getDescription());
            }
            rows.add(row);
        }
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("total", matched.size());
        data.put("shown", rows.size());
        if (rows.size() < matched.size()) {
            data.put("more", "Narrow with query, or raise limit (maximum " + MAX_LIMIT + ")");
        }
        data.put("documents", rows);
        return ToolResponse.success(data);
    }

    private static boolean contains(String text, String needle) {
        return text != null && text.toLowerCase(Locale.ROOT).contains(needle);
    }
}
