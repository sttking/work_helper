package com.daquv.quvi.agent.tool;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

import com.daquv.quvi.service.tool.ToolName;
import com.daquv.quvi.service.tool.ToolResponse;
import com.daquv.quvi.entity.SemanticColumn;
import com.daquv.quvi.entity.SemanticExpression;
import com.daquv.quvi.entity.SemanticJoin;
import com.daquv.quvi.entity.SemanticTable;
import com.daquv.quvi.entity.TextStoreEntityType;
import com.daquv.quvi.repository.SemanticColumnRepository;
import com.daquv.quvi.repository.SemanticExpressionRepository;
import com.daquv.quvi.repository.SemanticJoinRepository;
import com.daquv.quvi.repository.SemanticTableRepository;
import com.daquv.quvi.service.TextStoreService;
import com.daquv.quvi.service.sl.SemanticIdentityHelper;
import com.daquv.quvi.service.sl.SlTextStoreKey;
import com.daquv.quvi.util.JsonMappers;
import com.fasterxml.jackson.databind.JsonNode;

import lombok.extern.slf4j.Slf4j;

/**
 * Semantic Layer·context Suggestion 이 겨눈 자리의 지금 값 — 판정 카드의 "Now".
 */
@Slf4j
public final class SuggestionTargetReader {

    /**
     * @param changes 카드 줄 — 편집 도구 인자 하나가 바꾸는 칸마다 {@code {field, label, current, suggested}}
     * @param note    자리를 찾지 못했거나, 이미 있거나, 지금 값을 읽지 못했을 때 사람이 읽을 한 줄. 없으면 null
     */
    record Snapshot(List<Map<String, Object>> changes, String note) {}

    // 도구 인자 → 지금 값의 칸. 인자 이름과 칸 이름이 다른 것(newName → name)만 다르게 적는다.
    private record Field(String arg, String current, String label) {}

    private static final List<Field> EXPR_FIELDS = List.of(
            new Field("newName", "name", "Name"), new Field("newExpr", "expr", "Expression"));
    private static final List<Field> COLUMN_FIELDS = List.of(
            new Field("newName", "name", "Name"), new Field("description", "description", "Description"),
            new Field("additivity", "additivity", "Additivity"), new Field("notation", "notation", "Notation"),
            new Field("displayType", "displayType", "Display Type"));
    private static final List<Field> TABLE_FIELDS = List.of(
            new Field("newName", "name", "Name"), new Field("description", "description", "Description"));
    private static final List<Field> CONTEXT_FIELDS = List.of(
            new Field("newName", "name", "Name"), new Field("description", "description", "When"),
            new Field("content", "content", "Content"), new Field("agentTypes", "agentTypes", "Agents"),
            new Field("nodes", "nodes", "Nodes"));

    private final SemanticExpressionRepository expressionRepository;
    private final SemanticJoinRepository joinRepository;
    private final SemanticTableRepository tableRepository;
    private final SemanticColumnRepository columnRepository;
    private final TextStoreService textStoreService;
    private final GetContextHandler getContext;

    /**
     * @param getContext context 의 지금 값을 읽는 데만 쓴다 — 이 node 에 GetContext 가 붙었는지와 무관하다
     */
    public SuggestionTargetReader(SemanticExpressionRepository expressionRepository, SemanticJoinRepository joinRepository,
                                  SemanticTableRepository tableRepository, SemanticColumnRepository columnRepository,
                                  TextStoreService textStoreService, GetContextHandler getContext) {
        this.expressionRepository = expressionRepository;
        this.joinRepository = joinRepository;
        this.tableRepository = tableRepository;
        this.columnRepository = columnRepository;
        this.textStoreService = textStoreService;
        this.getContext = getContext;
    }

    Snapshot read(ToolState state, String tool, Map<String, Object> stored) {
        Map<String, Object> args = AddContextHandler.currentArgNames(stored);
        Long versionId = state.getVersionId();
        if (versionId == null) {
            return new Snapshot(List.of(), "This session is on no version.");
        }
        String name = text(args.get("name"));
        if (ToolName.ADD_EXPRESSION.matches(tool) || ToolName.ADD_JOIN.matches(tool)) {
            boolean exists = ToolName.ADD_EXPRESSION.matches(tool)
                    ? SemanticIdentityHelper.resolveExpression(expressionRepository, versionId, name).isPresent()
                    : SemanticIdentityHelper.resolveJoin(joinRepository, versionId, name).isPresent();
            List<Map<String, Object>> changes = new ArrayList<>();
            changes.add(change("name", "Name", null, name));
            changes.add(change("expr", "Expression", null, args.get("expr")));
            return new Snapshot(changes, exists ? "'" + name + "' already exists on this branch." : null);
        }
        if (ToolName.EDIT_EXPRESSION.matches(tool) || ToolName.DELETE_EXPRESSION.matches(tool)) {
            Optional<SemanticExpression> e = SemanticIdentityHelper.resolveExpression(expressionRepository, versionId, name);
            return exprLike(tool, args, e.map(SemanticExpression::getName).orElse(null),
                    e.map(SemanticExpression::getExpr).orElse(null), ToolName.DELETE_EXPRESSION.matches(tool));
        }
        if (ToolName.EDIT_JOIN.matches(tool) || ToolName.DELETE_JOIN.matches(tool)) {
            Optional<SemanticJoin> j = SemanticIdentityHelper.resolveJoin(joinRepository, versionId, name);
            return exprLike(tool, args, j.map(SemanticJoin::getName).orElse(null),
                    j.map(SemanticJoin::getExpr).orElse(null), ToolName.DELETE_JOIN.matches(tool));
        }
        if (ToolName.EDIT_COLUMN.matches(tool)) {
            String input = text(args.get("columnName"));
            ColumnRefResolver.Resolved r = input == null ? null
                    : ColumnRefResolver.resolve(tableRepository, columnRepository, versionId, input);
            if (r == null || !r.ok()) {
                return new Snapshot(fieldChanges(COLUMN_FIELDS, Map.of(), args),
                        "Column '" + input + "' is not on this branch.");
            }
            SemanticColumn el = r.column();
            Map<String, Object> now = new LinkedHashMap<>();
            now.put("name", SemanticIdentityHelper.forColumn(el));
            now.put("description", textStoreService.read(TextStoreEntityType.GRAPH_COLUMN,
                    SlTextStoreKey.of(el.getVersionId(), el.getColumnId()), "description"));
            now.put("additivity", el.getAdditivity() == null ? null : el.getAdditivity().name());
            now.put("notation", el.getNotation());
            now.put("displayType", el.getDisplayType());
            return new Snapshot(fieldChanges(COLUMN_FIELDS, now, args), null);
        }
        if (ToolName.EDIT_TABLE.matches(tool)) {
            String input = text(args.get("tableName"));
            Optional<SemanticTable> m = input == null ? Optional.empty()
                    : SemanticIdentityHelper.resolveTable(tableRepository, versionId, input);
            if (m.isEmpty()) {
                return new Snapshot(fieldChanges(TABLE_FIELDS, Map.of(), args),
                        "Table '" + input + "' is not on this branch.");
            }
            Map<String, Object> now = new LinkedHashMap<>();
            now.put("name", SemanticIdentityHelper.forTable(m.get()));
            now.put("description", m.get().getDescription());
            return new Snapshot(fieldChanges(TABLE_FIELDS, now, args), null);
        }
        if (ToolName.ADD_CONTEXT.matches(tool) || ToolName.EDIT_CONTEXT.matches(tool)
                || ToolName.DELETE_CONTEXT.matches(tool)) {
            return context(state, tool, args);
        }
        return new Snapshot(List.of(), "Not an edit a Suggestion can name: " + tool);
    }

    private Snapshot exprLike(String tool, Map<String, Object> args, String nowName, String nowExpr,
                              boolean delete) {
        if (nowName == null) {
            List<Map<String, Object>> changes = delete
                    ? List.of(change("name", "Name", args.get("name"), null))
                    : fieldChanges(EXPR_FIELDS, Map.of(), args);
            return new Snapshot(changes, "'" + args.get("name") + "' is not on this branch.");
        }
        Map<String, Object> now = Map.of("name", nowName, "expr", nowExpr == null ? "" : nowExpr);
        List<Map<String, Object>> changes = delete
                ? List.of(change("name", "Name", nowName, null), change("expr", "Expression", nowExpr, null))
                : fieldChanges(EXPR_FIELDS, now, args);
        return new Snapshot(changes, null);
    }

    private Snapshot context(ToolState state, String tool, Map<String, Object> args) {
        Map<String, Object> read = new LinkedHashMap<>();
        for (String key : List.of("type", "name", "owner", "description")) {
            if (args.get(key) != null) read.put(key, args.get(key));
        }
        // AddContext 의 description 은 새 항목의 "언제" 라 찾는 열쇠가 아니다 — 프롬프트를 가르는 데만 쓴다.
        if (ToolName.ADD_CONTEXT.matches(tool)) read.remove("description");
        String raw;
        JsonNode found;
        try {
            raw = getContext.execute(state, ToolName.GET_CONTEXT.wire(), read);
            found = ToolResponse.isError(raw) ? null : JsonMappers.DEFAULT.readTree(raw).path("data");
        } catch (Exception e) {
            // 원문은 log 에만 — 카드는 화면에 실리고, DB 오류 원문은 표·열 이름과 SQL 을 담는다.
            log.warn("Suggestion target read failed: tool={}, name={}", tool, args.get("name"), e);
            return new Snapshot(fieldChanges(CONTEXT_FIELDS, Map.of(), args),
                    "Could not read the current value; see the server log.");
        }
        // 없음은 INVALID_ARGUMENT(… not found) 뿐이다 — 다른 거절까지 없음으로 읽으면 있는 항목을 "없다"고 보인다.
        String code = ToolResponse.errorCode(raw);
        boolean absent = ToolResponse.INVALID_ARGUMENT.equals(code);
        if (ToolName.ADD_CONTEXT.matches(tool)) {
            // AMBIGUOUS_MATCH 는 같은 이름이 여럿 있다는 뜻이다.
            String note = found != null || ToolResponse.AMBIGUOUS_MATCH.equals(code)
                    ? "'" + args.get("name") + "' already exists."
                    : absent ? null : couldNotRead(tool, args, raw);
            return new Snapshot(fieldChanges(CONTEXT_FIELDS, Map.of(), args), note);
        }
        if (found == null) {
            return new Snapshot(fieldChanges(CONTEXT_FIELDS, Map.of(), args),
                    absent ? "'" + args.get("name") + "' is not found." : couldNotRead(tool, args, raw));
        }
        Map<String, Object> now = new LinkedHashMap<>();
        now.put("name", textOf(found, "name"));
        now.put("description", found.has("when") ? textOf(found, "when") : textOf(found, "description"));
        now.put("content", textOf(found, "content"));
        if (ToolName.DELETE_CONTEXT.matches(tool)) {
            return new Snapshot(List.of(change("name", "Name", now.get("name"), null),
                    change("content", "Content", now.get("content"), null)), null);
        }
        return new Snapshot(fieldChanges(CONTEXT_FIELDS, now, args), null);
    }

    private static String couldNotRead(String tool, Map<String, Object> args, String raw) {
        String reason = ToolResponse.errorReason(raw);
        log.warn("Suggestion target read refused: tool={}, name={}, reason={}", tool, args.get("name"), reason);
        return "Could not read the current value: " + reason;
    }

    /** 인자가 준 칸만, 지금 값과 다를 때만. 지금 값을 못 읽었으면 준 칸 전부. */
    private static List<Map<String, Object>> fieldChanges(List<Field> fields, Map<String, Object> now,
                                                          Map<String, Object> args) {
        List<Map<String, Object>> changes = new ArrayList<>();
        for (Field f : fields) {
            if (!args.containsKey(f.arg()) || args.get(f.arg()) == null) continue;
            Object current = now.get(f.current());
            Object suggested = args.get(f.arg());
            if (!now.isEmpty() && Objects.equals(String.valueOf(current), String.valueOf(suggested))) continue;
            changes.add(change(f.current(), f.label(), current, suggested));
        }
        return changes;
    }

    private static Map<String, Object> change(String field, String label, Object current, Object suggested) {
        Map<String, Object> c = new LinkedHashMap<>();
        c.put("field", field);
        c.put("label", label);
        c.put("current", current);
        c.put("suggested", suggested);
        return c;
    }

    private static String text(Object o) {
        return o == null || String.valueOf(o).isBlank() ? null : String.valueOf(o).trim();
    }

    private static String textOf(JsonNode node, String field) {
        JsonNode v = node.get(field);
        return v == null || v.isNull() ? null : v.isTextual() ? v.asText() : v.toString();
    }
}
