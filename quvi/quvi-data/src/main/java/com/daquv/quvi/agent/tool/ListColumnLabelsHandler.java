package com.daquv.quvi.agent.tool;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

import com.daquv.quvi.service.tool.AbstractToolHandler;
import com.daquv.quvi.service.tool.ToolName;
import com.daquv.quvi.service.tool.ToolResponse;
import com.daquv.quvi.agent.tool.dto.ColumnLabelHistoryLine;
import com.daquv.quvi.agent.tool.dto.ColumnLabelRow;
import com.daquv.quvi.agent.tool.dto.ColumnLabelView;
import com.daquv.quvi.agent.tool.dto.ListColumnLabelsArgs;
import com.daquv.quvi.agent.tool.dto.ListColumnLabelsData;
import com.daquv.quvi.dto.columnlabel.ColumnLabelDto;
import com.daquv.quvi.dto.columnlabel.ColumnLabelGroupDto;
import com.daquv.quvi.dto.columnlabel.ColumnLabelHistoryDto;
import com.daquv.quvi.dto.common.PageResponseDto;
import com.daquv.quvi.entity.PromptStatus;
import com.daquv.quvi.repository.SemanticColumnRepository;
import com.daquv.quvi.repository.SemanticTableRepository;
import com.daquv.quvi.service.sl.columnlabel.ColumnLabelManagementService;
import com.daquv.quvi.service.sl.manifest.SemanticService;
import com.daquv.quvi.util.Strings;

/**
 * 결과 열 이름이 어디서 오는지 읽는다 — Semantic Layer label 과 Column Label 저장소를 한 자리에서. 둘을 따로
 * 읽게 하면 agent 가 매번 "이 이름은 어느 쪽 것인가" 를 스스로 맞춰야 하고, 그 판정이 해소 순서
 * ({@code ColumnLabelResolver}: Semantic Layer → 저장소)와 갈리면 엉뚱한 쪽을 고친다.
 */
public class ListColumnLabelsHandler extends AbstractToolHandler<ToolState, ListColumnLabelsArgs> {

    static final int DEFAULT_LIMIT = 50;
    static final int MAX_LIMIT = 200;
    static final String VIEW_LABELS = "labels";
    static final String VIEW_HISTORY = "history";
    static final String VIEW_GROUPS = "groups";
    // 목록은 바뀐 것부터 — 사람이 막 손댄 것과 게이트가 막 얼린 것이 먼저 보인다.
    private static final String RECENT_FIRST = "updated,desc";

    private final ColumnLabelManagementService columnLabelManagementService;
    private final SemanticTableRepository tableRepository;
    private final SemanticColumnRepository columnRepository;

    public ListColumnLabelsHandler(ColumnLabelManagementService columnLabelManagementService,
                                   SemanticTableRepository tableRepository,
                                   SemanticColumnRepository columnRepository) {
        super(ListColumnLabelsArgs.class);
        this.columnLabelManagementService = columnLabelManagementService;
        this.tableRepository = tableRepository;
        this.columnRepository = columnRepository;
    }

    @Override
    public boolean canHandle(String toolName) {
        return ToolName.LIST_COLUMN_LABELS.matches(toolName);
    }

    @Override
    public boolean concurrentSafe(String toolName) {
        return true;
    }

    @Override
    protected String handle(ToolState state, String toolName, ListColumnLabelsArgs args) {
        String userId = state.getUserId();
        if (userId == null) {
            return ToolResponse.error(ToolResponse.NOT_CONFIGURED, "userId is not set in AgentState");
        }
        List<String> columns = args.columns() == null ? List.of()
                : args.columns().stream().filter(c -> c != null && !c.isBlank()).map(String::trim).toList();
        int limit = args.limit() == null ? DEFAULT_LIMIT : Math.max(1, Math.min(MAX_LIMIT, args.limit()));
        String view = args.view() == null || args.view().isBlank() ? VIEW_LABELS
                : args.view().trim().toLowerCase(Locale.ROOT);
        if (VIEW_HISTORY.equals(view)) {
            return history(state, userId, columns, limit);
        }
        if (!VIEW_LABELS.equals(view) && !VIEW_GROUPS.equals(view)) {
            return ToolResponse.error(ToolResponse.INVALID_ARGUMENT, "Unknown view '" + args.view() + "': one of "
                    + VIEW_LABELS + ", " + VIEW_GROUPS + ", " + VIEW_HISTORY);
        }
        if (!columns.isEmpty()) {
            if (VIEW_GROUPS.equals(view)) {
                return ToolResponse.error(ToolResponse.INVALID_ARGUMENT, "view groups takes no columns; read a "
                        + "column's names with view labels and columns");
            }
            return byColumn(state, userId, columns);
        }
        int page = args.page() == null ? 0 : args.page();
        if (page < 0) {
            return ToolResponse.error(ToolResponse.INVALID_ARGUMENT, "page starts at 0; got " + page);
        }
        String query = args.query() == null || args.query().isBlank() ? null : args.query().strip();
        String status = args.status() == null || args.status().isBlank() ? null
                : args.status().trim().toUpperCase(Locale.ROOT);
        if (status != null) {
            try {
                PromptStatus.valueOf(status);
            } catch (IllegalArgumentException e) {
                return ToolResponse.error(ToolResponse.INVALID_ARGUMENT, "Unknown status: " + args.status()
                        + "; one of ACTIVE, PENDING, REJECTED, DEACTIVE");
            }
        }
        return VIEW_GROUPS.equals(view) ? groups(userId, status, query, page, limit)
                : labels(userId, status == null ? PromptStatus.ACTIVE.name() : status, query, page, limit);
    }

    private String labels(String userId, String status, String query, int page, int limit) {
        PageResponseDto<ColumnLabelDto> found = columnLabelManagementService.labelPage(userId, status, query,
                RECENT_FIRST, page, limit);
        List<ColumnLabelRow> rows = found.getContent().stream().map(ColumnLabelRow::of).toList();
        String message = rows.size() + " of " + found.getTotalElements() + " " + status + " label(s) in the Column "
                + "Label store" + (query == null ? "" : " matching '" + query + "'") + ", most recent first"
                + more(found);
        return ToolResponse.success(new ListColumnLabelsData(message, null, rows, null, null,
                found.getTotalElements(), found.getPage(), columnLabelManagementService.labelCounts(userId, query)));
    }

    private String groups(String userId, String status, String query, int page, int limit) {
        PageResponseDto<ColumnLabelGroupDto> found = columnLabelManagementService.labelGroupPage(userId, status,
                query, null, page, limit);
        List<ListColumnLabelsData.Group> groups = found.getContent().stream()
                .map(g -> new ListColumnLabelsData.Group(g.key(), g.rows().stream().map(ColumnLabelRow::of).toList()))
                .toList();
        String message = groups.size() + " of " + found.getTotalElements() + " wording(s) in the Column Label store"
                + (status == null ? "" : " with a " + status + " row") + (query == null ? "" : " matching '" + query
                + "'") + ", by wording, each with every row of that wording" + more(found);
        return ToolResponse.success(new ListColumnLabelsData(message, null, null, null, groups,
                found.getTotalElements(), found.getPage(), null));
    }

    private static String more(PageResponseDto<?> found) {
        return found.isLast() ? "" : " — more on page " + (found.getPage() + 1) + " (pages 0 to "
                + (found.getTotalPages() - 1) + ")";
    }

    // 이력은 저장소 행의 것이라 열을 저장소 키로 푼다 — 목록과 같은 풀이여야 목록에 선 행의 이력이 빠지지 않는다.
    private String history(ToolState state, String userId, List<String> columns, int limit) {
        List<ColumnLabelHistoryDto> lines = new ArrayList<>();
        Set<String> keys = new LinkedHashSet<>();
        if (columns.isEmpty()) {
            lines.addAll(columnLabelManagementService.history(userId, null, limit));
        } else {
            Map<String, List<ColumnRefResolver.Resolved>> resolved = new LinkedHashMap<>();
            Map<String, List<String>> storeKeys = new LinkedHashMap<>();
            String error = resolve(state, columns, resolved, storeKeys);
            if (error != null) {
                return error;
            }
            storeKeys.values().forEach(k -> k.forEach(key -> keys.add(SemanticService.normalizeColumnKey(key))));
            for (String key : keys) {
                lines.addAll(columnLabelManagementService.history(userId, key, limit));
            }
            lines.sort(Comparator.comparing(ColumnLabelHistoryDto::getChangedAt,
                            Comparator.nullsLast(Comparator.<LocalDateTime>reverseOrder()))
                    .thenComparing(ColumnLabelHistoryDto::getId, Comparator.nullsLast(Comparator.<Long>reverseOrder())));
        }
        List<ColumnLabelHistoryLine> shown = lines.stream().limit(limit).map(ColumnLabelHistoryLine::of).toList();
        String message = shown.size() + " history line(s) " + (keys.isEmpty() ? "in this Universe"
                : "of Column Label store column(s) " + keys) + ", most recent first"
                + (lines.size() >= limit ? " — older lines may exist; raise limit (at most " + MAX_LIMIT + ") to see them"
                        : "");
        return ToolResponse.success(new ListColumnLabelsData(message, null, null, shown));
    }

    private String byColumn(ToolState state, String userId, List<String> columns) {
        Map<String, List<ColumnRefResolver.Resolved>> resolved = new LinkedHashMap<>();
        Map<String, List<String>> storeKeys = new LinkedHashMap<>();
        String error = resolve(state, columns, resolved, storeKeys);
        if (error != null) {
            return error;
        }

        Map<String, List<ColumnLabelRow>> store = new LinkedHashMap<>();
        Set<String> allKeys = new LinkedHashSet<>();
        storeKeys.values().forEach(allKeys::addAll);
        for (var dto : columnLabelManagementService.labelsOf(userId, new ArrayList<>(allKeys))) {
            store.computeIfAbsent(SemanticService.normalizeColumnKey(dto.getColumnName()), k -> new ArrayList<>()).add(ColumnLabelRow.of(dto));
        }

        List<ColumnLabelView> views = new ArrayList<>();
        for (String column : columns) {
            List<ColumnLabelView.SemanticLabel> semantic = new ArrayList<>();
            Set<String> activeLabels = new LinkedHashSet<>();
            for (ColumnRefResolver.Resolved r : resolved.get(column)) {
                String label = Strings.blankToNull(r.column().getLabel());
                semantic.add(new ColumnLabelView.SemanticLabel(r.displayName(), label));
                // 질의 표면에서 내려간 semantic column 의 label 은 해소에 쓰이지 않는다.
                if (label != null && !r.column().getVisibility().isInactive()) {
                    activeLabels.add(label);
                }
            }
            List<ColumnLabelRow> rows = storeKeys.get(column).stream()
                    .flatMap(k -> store.getOrDefault(SemanticService.normalizeColumnKey(k), List.of()).stream())
                    .toList();
            String shown;
            String shownFrom;
            if (activeLabels.size() == 1) {
                shown = activeLabels.iterator().next();
                shownFrom = "SEMANTIC_LAYER";
            } else if (activeLabels.size() > 1) {
                shown = null;
                shownFrom = "SEMANTIC_LAYER_DIFFERS_BY_TABLE";
            } else {
                // labelsOf 는 컬럼 안에서 PRECEDENCE 가 높은 행부터 주고 rows 는 키를 lookup 순서로 잇는다 — 첫 ACTIVE 가
                // 지금 쓰이는 것이다.
                ColumnLabelRow active = rows.stream()
                        .filter(r -> PromptStatus.ACTIVE.name().equals(r.status())).findFirst().orElse(null);
                shown = active == null ? null : active.label();
                shownFrom = active == null ? "NONE_AUTHORED_ON_NEXT_ANSWER" : "COLUMN_LABEL_STORE";
            }
            views.add(new ColumnLabelView(column, shown, shownFrom,
                    semantic.isEmpty() ? null : semantic, rows.isEmpty() ? null : rows));
        }
        return ToolResponse.success(new ListColumnLabelsData(views.size() + " column(s)", views, null));
    }

    /**
     * 입력 → (Semantic Layer 후보, 캐시 lookup 순서의 저장소 키). semantic column 하나로 되짚어지지 않는 이름은 결과 헤더 그대로가
     * 키다.
     *
     * @return 풀지 못하면 그 거절 응답, 풀었으면 null
     */
    private String resolve(ToolState state, List<String> columns,
                           Map<String, List<ColumnRefResolver.Resolved>> resolved, Map<String, List<String>> storeKeys) {
        Long versionId = state.getVersionId();
        if (versionId == null) {
            return ToolResponse.error(ToolResponse.PRECONDITION_NOT_MET, "versionId is not set");
        }
        for (String column : columns) {
            if (isQualified(column)) {
                ColumnRefResolver.Resolved r = ColumnRefResolver.resolve(tableRepository, columnRepository, versionId, column);
                if (!r.ok()) {
                    return r.error();
                }
                resolved.put(column, List.of(r));
                storeKeys.put(column, ColumnRefResolver.storeKeys(r.column()));
            } else {
                List<ColumnRefResolver.Resolved> matches =
                        ColumnRefResolver.everyTable(tableRepository, columnRepository, versionId, column);
                resolved.put(column, matches);
                storeKeys.put(column, matches.size() == 1 ? ColumnRefResolver.storeKeys(matches.get(0).column())
                        : List.of(column));
            }
        }
        return null;
    }

    private static boolean isQualified(String column) {
        int dot = column.indexOf('.');
        return dot > 0 && dot < column.length() - 1;
    }
}
