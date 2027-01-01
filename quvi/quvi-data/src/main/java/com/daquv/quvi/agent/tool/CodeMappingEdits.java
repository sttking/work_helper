package com.daquv.quvi.agent.tool;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

import com.daquv.quvi.service.tool.ToolResponse;
import com.daquv.quvi.agent.tool.dto.CodeMappingCardArgs;
import com.daquv.quvi.dto.codemapping.CodeMappingDto;
import com.daquv.quvi.dto.codemapping.CodeValueDto;
import com.daquv.quvi.service.sl.codemapping.CodeAutoValueStore;
import com.daquv.quvi.service.sl.codemapping.CodeMappingCrudService;
import com.daquv.quvi.service.sl.codemapping.CodeMappingService;
import com.daquv.quvi.service.sl.codemapping.CollectionSchedule;
import com.daquv.quvi.service.sl.codemapping.CombinedColumns;

/**
 * EditCodeMappings 의 정의·직접 입력 값 op — 이 대화의 Branch 에 바로 쓴다. Code Mappings 화면과 같은 service 를 부르므로
 * 거절(CM-C7)도 같다. mapping 은 RetrieveCodeMapping 이 보인 columnHint 로 가리키고 행 id 는 주지 않는다.
 */
public class CodeMappingEdits {

    static final List<String> OPS = List.of("addMapping", "editMapping", "deleteMapping", "addValues", "deleteValues",
            "editValue");
    // save 결과에 싣는 다음 자동 수집 시각의 수 — 저장 전 cron 미리보기를 대신한다.
    private static final int NEXT_RUNS = 3;

    private final CodeMappingCrudService mappings;
    private final CodeMappingService lookup;

    /** @param lookup null 이면 columnHint 가 어느 column 에도 닿지 않는다는 경고를 싣지 않는다 */
    public CodeMappingEdits(CodeMappingCrudService mappings, CodeMappingService lookup) {
        this.mappings = mappings;
        this.lookup = lookup;
    }

    /** 계약: {@code op} 는 {@link #OPS} 의 하나이고, 쓸 Branch 는 부르는 쪽이 이미 마련했다(state 의 versionId 가 그 Branch 다). */
    String apply(ToolState state, String op, CodeMappingCardArgs args) {
        Long versionId = state.getVersionId();
        if (versionId == null) {
            return ToolResponse.error(ToolResponse.PRECONDITION_NOT_MET, "versionId is not set");
        }
        String userId = state.getActingUserId() != null ? state.getActingUserId() : state.getUserId();
        return switch (op) {
            case "editValue" -> editValue(versionId, userId, args);
            case "addValues", "deleteValues" -> values(op, versionId, userId, args);
            default -> mapping(op, versionId, userId, args);
        };
    }

    // 화면의 값 한 행 고치기와 같은 한 번의 수정이다 — 빼고 다시 더하는 두 호출은 사이에서 실패하면 값이 사라진다.
    private String editValue(Long versionId, String userId, CodeMappingCardArgs args) {
        String hint = strip(args.columnHint());
        String name = strip(args.name());
        if (hint == null || name == null) {
            return ToolResponse.error(ToolResponse.MISSING_ARGUMENT, "columnHint and name are required — a"
                    + " `mappings[].columnHint` from RetrieveCodeMapping and the name entered by hand to change");
        }
        String newName = strip(args.newName());
        String newCode = strip(args.newCodeValue());
        if (newName == null && newCode == null) {
            return ToolResponse.error(ToolResponse.MISSING_ARGUMENT, "newName or newCodeValue is required");
        }
        CodeMappingDto mapping = find(versionId, userId, hint);
        if (mapping == null) {
            return notFound(versionId, userId, hint);
        }
        String code = strip(args.codeValue());
        List<CodeValueDto> manual = mappings.getValues(mapping.getId(), null, CodeAutoValueStore.MANUAL);
        List<CodeValueDto> hits = manual.stream()
                .filter(m -> Objects.equals(m.getName(), name) && (code == null || Objects.equals(m.getCodeValue(), code)))
                .toList();
        if (hits.isEmpty()) {
            boolean collected = mappings.getValues(mapping.getId(), null, CodeAutoValueStore.AUTO).stream()
                    .anyMatch(a -> Objects.equals(a.getName(), name) && (code == null || Objects.equals(a.getCodeValue(), code)));
            return ToolResponse.error(ToolResponse.INVALID_ARGUMENT, collected
                    ? name + " on " + mapping.getColumnHint() + " is a collected value, which is not changed in place —"
                            + " the next collection brings it back. To answer differently for this name, add a value"
                            + " entered by hand under the same name with op addValues; it hides the collected one."
                    : "No value entered by hand on " + mapping.getColumnHint() + " is " + (code == null ? name
                            : name + " = " + code) + ". Its values entered by hand are " + manual.stream()
                            .map(CodeMappingEdits::valueView).limit(100).toList());
        }
        if (hits.size() > 1) {
            return ToolResponse.error(ToolResponse.INVALID_ARGUMENT, name + " has " + hits.size() + " codes entered"
                    + " by hand on " + mapping.getColumnHint() + " — pass codeValue to say which: "
                    + hits.stream().map(CodeValueDto::getCodeValue).toList());
        }
        CodeValueDto current = hits.get(0);
        if ((newName == null || newName.equals(current.getName()))
                && (newCode == null || newCode.equals(current.getCodeValue()))) {
            return ToolResponse.error(ToolResponse.NO_OP_EDIT, "No change — " + current.getName() + " = "
                    + current.getCodeValue() + " already; nothing was written.");
        }
        CodeValueDto saved = mappings.updateValue(current.getId(), CodeValueDto.builder()
                .name(newName).codeValue(newCode).build(), Boolean.TRUE.equals(args.allowDuplicateName()));
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("message", "Changed on this Branch.");
        data.put("columnHint", mapping.getColumnHint());
        data.put("before", valueView(current));
        data.put("after", valueView(saved));
        return ToolResponse.success(data);
    }

    private String mapping(String op, Long versionId, String userId, CodeMappingCardArgs args) {
        String hint = strip(args.columnHint());
        if (hint == null) {
            return ToolResponse.error(ToolResponse.MISSING_ARGUMENT,
                    "columnHint is required — a `mappings[].columnHint` from RetrieveCodeMapping, or for a new one the"
                            + " column name");
        }
        return switch (op) {
            case "addMapping" -> add(versionId, userId, hint, args);
            case "editMapping" -> edit(versionId, userId, hint, args);
            default -> delete(versionId, userId, hint);
        };
    }

    private String add(Long versionId, String userId, String hint, CodeMappingCardArgs args) {
        if (find(versionId, userId, hint) != null) {
            return ToolResponse.error(ToolResponse.INVALID_ARGUMENT, "A Code Mapping with columnHint " + hint
                    + " is already on this Version — change it with op editMapping");
        }
        CodeMappingDto saved = mappings.createMapping(userId, CodeMappingDto.builder()
                .columnHint(hint)
                .description(args.description())
                .combinedColumns(joined(args.combinedColumns()))
                .collectionQuery(args.collectionQuery())
                .schedule(args.schedule())
                .build(), versionId);
        return ToolResponse.success(view(versionId, saved, "Added on this Branch."));
    }

    private String edit(Long versionId, String userId, String hint, CodeMappingCardArgs args) {
        CodeMappingDto current = find(versionId, userId, hint);
        if (current == null) {
            return notFound(versionId, userId, hint);
        }
        String newHint = strip(args.newColumnHint());
        String combined = joined(args.combinedColumns());
        boolean takesOperator = Boolean.TRUE.equals(args.takeOperator());
        if (takesOperator && userId == null) {
            return ToolResponse.error(ToolResponse.PRECONDITION_NOT_MET, "takeOperator needs a signed-in person to"
                    + " become the Operator; this conversation has none");
        }
        if (takesOperator && CodeAutoValueStore.normalizedQuery(args.collectionQuery() != null
                ? args.collectionQuery() : current.getCollectionQuery()) == null) {
            return ToolResponse.error(ToolResponse.INVALID_ARGUMENT, "takeOperator needs a collection query, and "
                    + current.getColumnHint() + " would have none — an Operator only runs a collection query");
        }
        boolean same = (newHint == null || newHint.equals(current.getColumnHint()))
                && (args.description() == null || args.description().equals(nullToEmpty(current.getDescription())))
                && (combined == null || Objects.equals(CombinedColumns.normalize(combined),
                        current.getCombinedColumns()))
                && (args.collectionQuery() == null || Objects.equals(
                        CodeAutoValueStore.normalizedQuery(args.collectionQuery()),
                        CodeAutoValueStore.normalizedQuery(current.getCollectionQuery())))
                && (args.schedule() == null || CollectionSchedule.normalize(args.schedule())
                        .equals(CollectionSchedule.normalize(current.getSchedule())))
                && (!takesOperator || userId.equals(current.getCollectionOperatorUserId()));
        if (same) {
            return ToolResponse.error(ToolResponse.NO_OP_EDIT, "No change — " + current.getColumnHint()
                    + " already holds these values on this Branch; nothing was written.");
        }
        CodeMappingDto saved = mappings.updateMapping(userId, current.getId(), CodeMappingDto.builder()
                .columnHint(newHint)
                .description(args.description())
                .combinedColumns(combined)
                .collectionQuery(args.collectionQuery())
                .schedule(args.schedule())
                .collectionOperatorUserId(takesOperator ? userId : null)
                .build());
        return ToolResponse.success(view(versionId, saved, "Changed on this Branch."));
    }

    private String delete(Long versionId, String userId, String hint) {
        CodeMappingDto current = find(versionId, userId, hint);
        if (current == null) {
            return notFound(versionId, userId, hint);
        }
        mappings.deleteMapping(current.getId());
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("message", "Removed from this Branch, with the code values entered by hand.");
        data.put("columnHint", current.getColumnHint());
        return ToolResponse.success(data);
    }

    private String values(String op, Long versionId, String userId, CodeMappingCardArgs args) {
        String hint = strip(args.columnHint());
        if (hint == null) {
            return ToolResponse.error(ToolResponse.MISSING_ARGUMENT,
                    "columnHint is required — a `mappings[].columnHint` from RetrieveCodeMapping");
        }
        if (args.values() == null || args.values().isEmpty()) {
            return ToolResponse.error(ToolResponse.MISSING_ARGUMENT, "values is required — at least one name");
        }
        CodeMappingDto current = find(versionId, userId, hint);
        if (current == null) {
            return notFound(versionId, userId, hint);
        }
        return "addValues".equals(op)
                ? addValues(current, args)
                : deleteValues(current, args.values());
    }

    private String addValues(CodeMappingDto mapping, CodeMappingCardArgs args) {
        List<CodeValueDto> dtos = args.values().stream()
                .map(v -> CodeValueDto.builder().name(v.name()).codeValue(v.codeValue()).build())
                .toList();
        List<CodeValueDto> saved = mappings.bulkCreateValues(mapping.getId(), dtos,
                Boolean.TRUE.equals(args.allowDuplicateName()));
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("message", "Added on this Branch.");
        data.put("columnHint", mapping.getColumnHint());
        data.put("added", saved.stream().map(CodeMappingEdits::valueView).toList());
        return ToolResponse.success(data);
    }

    private String deleteValues(CodeMappingDto mapping, List<CodeMappingCardArgs.Value> wanted) {
        List<CodeValueDto> manual = mappings.getValues(mapping.getId(), null, CodeAutoValueStore.MANUAL);
        Set<Long> ids = new LinkedHashSet<>();
        List<Map<String, Object>> removed = new ArrayList<>();
        List<String> missing = new ArrayList<>();
        for (CodeMappingCardArgs.Value v : wanted) {
            String name = strip(v.name());
            String code = strip(v.codeValue());
            List<CodeValueDto> hits = manual.stream()
                    .filter(m -> Objects.equals(m.getName(), name)
                            && (code == null || Objects.equals(m.getCodeValue(), code)))
                    .toList();
            if (hits.isEmpty()) {
                missing.add(code == null ? String.valueOf(name) : name + " = " + code);
            }
            for (CodeValueDto hit : hits) {
                if (ids.add(hit.getId())) {
                    removed.add(valueView(hit));
                }
            }
        }
        if (!missing.isEmpty()) {
            // 수집 값은 지울 수 없다 — 다음 수집이 다시 채운다. 화면처럼 같은 이름의 직접 입력 값으로 가리는 길만 있다.
            // 하나라도 없으면 아무것도 지우지 않는다.
            return ToolResponse.error(ToolResponse.INVALID_ARGUMENT, "Not a code value entered by hand on "
                    + mapping.getColumnHint() + ": " + missing + " — nothing was removed. A collected value cannot be"
                    + " removed, since the next collection brings it back; to stop it answering for its name, add a"
                    + " value entered by hand under the same name with op addValues, which hides it. Its values"
                    + " entered by hand are " + manual.stream()
                    .map(CodeMappingEdits::valueView).limit(100).toList());
        }
        mappings.bulkDeleteValues(mapping.getId(), List.copyOf(ids));
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("message", "Removed from this Branch.");
        data.put("columnHint", mapping.getColumnHint());
        data.put("removed", removed);
        return ToolResponse.success(data);
    }

    private CodeMappingDto find(Long versionId, String userId, String hint) {
        List<CodeMappingDto> all = mappings.getMappings(userId, versionId);
        return all.stream().filter(m -> hint.equals(m.getColumnHint())).findFirst()
                .orElseGet(() -> all.stream().filter(m -> hint.equalsIgnoreCase(m.getColumnHint()))
                        .findFirst().orElse(null));
    }

    private String notFound(Long versionId, String userId, String hint) {
        return ToolResponse.error(ToolResponse.INVALID_ARGUMENT, "No Code Mapping with columnHint " + hint
                + " on this Version — its Code Mappings are " + mappings.getMappings(userId, versionId).stream()
                .map(CodeMappingDto::getColumnHint).toList());
    }

    private Map<String, Object> view(Long versionId, CodeMappingDto m, String message) {
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("message", message);
        data.put("columnHint", m.getColumnHint());
        data.put("description", m.getDescription());
        List<CombinedColumns.Part> parts = CombinedColumns.parse(m.getCombinedColumns());
        if (!parts.isEmpty()) {
            data.put("combinedColumns", parts.stream().map(p -> p.table() + "." + p.column()).toList());
        }
        data.put("collectionQuery", CodeAutoValueStore.normalizedQuery(m.getCollectionQuery()));
        data.put("schedule", m.getSchedule());
        List<LocalDateTime> next = CollectionSchedule.upcoming(m.getSchedule(), LocalDateTime.now(), NEXT_RUNS);
        if (!next.isEmpty()) {
            data.put("scheduleNextRuns", next.stream().map(LocalDateTime::toString).toList());
        } else if (!CollectionSchedule.isManual(m.getSchedule())) {
            data.put("scheduleNextRuns", List.of());
        }
        data.put("collectionOperator", m.getCollectionOperatorUserId());
        data.put("manualValueCount", m.getManualValueCount());
        data.put("autoValueCount", m.getAutoValueCount());
        data.values().removeIf(Objects::isNull);
        // 어느 column 에도 닿지 않는 columnHint 는 거절하지 않는다(화면과 같다, CM-I8) — 아무 자리에도 걸리지 않을 뿐이라 알려만 준다.
        if (lookup != null && parts.isEmpty() && lookup.listCandidateColumns(versionId).stream()
                .noneMatch(c -> c.equals(m.getColumnHint()))) {
            data.put("warning", "No active semantic column on this Version maps a column named exactly "
                    + m.getColumnHint() + ", so this Code Mapping labels nothing until one does");
        }
        return data;
    }

    private static Map<String, Object> valueView(CodeValueDto v) {
        Map<String, Object> row = new LinkedHashMap<>();
        row.put("name", v.getName());
        row.put("codeValue", v.getCodeValue());
        return row;
    }

    // 빈 배열은 "조합을 지운다" — 비운 문자열로 service 에 간다(null 은 바꾸지 않음).
    private static String joined(List<String> columns) {
        return columns == null ? null : String.join(",", columns);
    }

    private static String strip(String s) {
        return s == null || s.isBlank() ? null : s.strip();
    }

    private static String nullToEmpty(String s) {
        return s == null ? "" : s;
    }
}
