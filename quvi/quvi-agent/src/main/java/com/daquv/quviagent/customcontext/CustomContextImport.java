package com.daquv.quviagent.customcontext;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Optional;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.daquv.quviagent.contract.CustomContextApi;
import com.daquv.quviagent.group.Groups;
import com.daquv.quviagent.group.QuringGroup;
import com.daquv.quviagent.relay.AuditEntry;
import com.daquv.quviagent.relay.AuditLog;
import com.fasterxml.jackson.databind.JsonNode;

/**
 * quvi-data 배포가 준 version export(Global 의 {@code customContexts} 와 SL 의 {@code semanticContexts})에서 Orchestrator 에 실리던 Universe 소유
 * memory·skill 을 한 번 가져온다 — 첫 기동이 그 Universe 를 위해 만든 Group 의 항목을 등록하는 Approval Request 로 들어온다(ACC-C17). 다시 돌려도 이미 가져온 것은 말없이 건너뛰어 둘을
 * 만들지 않는다. 사람 소유는 가져오지 않는다: quring 이 같은 DB 의 quvi-data 줄을 그대로 쓴다.
 *
 * <p>함정: 항목 하나의 거절이 가져오기 전체를 물리지 않도록 검사는 쓰기 전에 여기서 끝낸다 — 트랜잭션 안에서 던진 거절은 그 트랜잭션을
 * 롤백 전용으로 만든다.
 */
@Service
public class CustomContextImport {

    private static final String UNIVERSE_OWNER_KEY = "*";

    private final CustomContexts contexts;
    private final CustomContextChanges changes;
    private final AuditLog audit;
    private final Groups groups;

    CustomContextImport(CustomContexts contexts, CustomContextChanges changes, AuditLog audit, Groups groups) {
        this.groups = groups;
        this.contexts = contexts;
        this.changes = changes;
        this.audit = audit;
    }

    /** 부르는 사람이 System Admin 인지는 문이 본다. */
    @Transactional
    public CustomContextApi.ImportResult run(String actor, JsonNode file) {
        return run(actor, file, null);
    }

    /**
     * @param universeId export 가 나온 Universe — 파일의 {@code universeId} 가 있으면 그것이 이긴다. 둘 다 없으면 항목은 경고와 함께
     *                   건너뛴다
     */
    @Transactional
    public CustomContextApi.ImportResult run(String actor, JsonNode file, Long universeId) {
        List<JsonNode> rows = rowsOf(file);
        Long fromUniverse = file.hasNonNull("universeId") && file.get("universeId").canConvertToLong()
                ? Long.valueOf(file.get("universeId").asLong()) : universeId;
        int requested = 0;
        int skipped = 0;
        List<String> warnings = new ArrayList<>();
        for (JsonNode row : rows) {
            if (one(actor, row, fromUniverse, warnings) == Outcome.REQUESTED) {
                requested++;
            } else {
                skipped++;
            }
        }
        audit.record(new AuditEntry(Instant.now(), null, null, actor, AuditEntry.Action.CUSTOM_CONTEXT_CHANGED,
                "custom-context-import", null, "import", null, null));
        // 사람 소유를 등록하는 길은 없다 — 화면의 칸 모양을 지키려고 0 으로 낸다.
        return new CustomContextApi.ImportResult(requested, 0, skipped, warnings);
    }

    private enum Outcome { REQUESTED, SKIPPED }

    private Outcome one(String actor, JsonNode row, Long fromUniverse, List<String> warnings) {
        String ownerKey = text(row, "ownerKey");
        String title = text(row, "title");
        if (ownerKey == null || title == null) {
            warnings.add("an item without an owner or a name was skipped");
            return Outcome.SKIPPED;
        }
        // 1 — data 쪽 Orchestrator 에 실리지 않던 항목은 말없이 건너뛴다. 사람 소유는 같은 DB 의 줄을 그대로 쓰므로 가져오지 않는다.
        if (!UNIVERSE_OWNER_KEY.equals(ownerKey)
                || !CustomContextPlacement.reachesOrchestrator(text(row, "pipelineTypes"), text(row, "nodes"))) {
            return Outcome.SKIPPED;
        }
        String description = text(row, "when");
        CustomContextKind kind = kindOf(text(row, "kind"), description);
        String name = CustomContextRules.normalizeName(title);
        String body = text(row, "body");
        boolean on = "ACTIVE".equalsIgnoreCase(Objects.requireNonNullElse(text(row, "status"), ""));
        // 4a — 그 Universe 를 위해 만든 Group 의 것이 된다. 그 Group 이 없거나 지워졌으면 들일 곳이 없다.
        if (fromUniverse == null) {
            warnings.add("Universe-owned '" + name + "': the file does not name its Universe, so it was not imported");
            return Outcome.SKIPPED;
        }
        Optional<QuringGroup> made = groups.madeFor(fromUniverse);
        if (made.isEmpty()) {
            warnings.add("Universe " + fromUniverse + " '" + name + "': no Group was made for this Universe or it was"
                    + " deleted, so it was not imported");
            return Outcome.SKIPPED;
        }
        CustomContextChanges.Owner owner = CustomContextChanges.Owner.group(made.get().getGroupId());
        String label = "Universe " + fromUniverse + " '" + name + "'";

        // 2·3 — 같은 이름이 이미 있다. 같은 내용이면 전에 가져온 것이다.
        Same same = sameName(owner, kind, name, description, body);
        if (same == Same.IDENTICAL) {
            return Outcome.SKIPPED;
        }
        if (same == Same.DIFFERENT) {
            warnings.add(label + ": an item of this name already exists, so it was not imported");
            return Outcome.SKIPPED;
        }
        // 4 — 등록 검사가 거절한다.
        try {
            CustomContextRules.requireRegistrable(Ownership.GROUP, kind, name, description, body);
        } catch (CustomContextRejected e) {
            warnings.add(label + ": " + e.getMessage());
            return Outcome.SKIPPED;
        }
        // 5 — Group 항목은 다른 변경과 같이 Approval Request 로 들어온다. 가져오기가 검토를 건너뛰는 길이 되지 않게.
        changes.requestImported(actor, owner, kind, name, description, body, on);
        return Outcome.REQUESTED;
    }

    private enum Same { NONE, IDENTICAL, DIFFERENT }

    private Same sameName(CustomContextChanges.Owner owner, CustomContextKind kind, String name, String description,
                          String body) {
        String key = CustomContextRules.nameKey(name);
        List<CustomContextChanges.ItemValues> held = new ArrayList<>();
        for (CustomContexts.Stored s : contexts.stored(owner.ownership(), owner.key())) {
            held.add(new CustomContextChanges.ItemValues(s.kind(), s.name(), s.description(), s.body(), s.on()));
        }
        held.addAll(changes.pendingCreates(owner));
        Same found = Same.NONE;
        for (CustomContextChanges.ItemValues v : held) {
            if (!CustomContextRules.nameKey(v.name()).equals(key)) {
                continue;
            }
            if (v.kind() == kind && Objects.equals(v.body(), body)
                    && (kind == CustomContextKind.MEMORY || Objects.equals(v.description(), description))) {
                return Same.IDENTICAL;
            }
            found = Same.DIFFERENT;
        }
        return found;
    }

    // kind 가 없던 시절의 export 는 적용 조건으로 가른다 — skill 만 적용 조건을 갖는다.
    private static CustomContextKind kindOf(String kind, String when) {
        if (kind != null) {
            try {
                CustomContextKind named = CustomContextKind.valueOf(kind.strip().toUpperCase(Locale.ROOT));
                if (named != CustomContextKind.UNREAD) {
                    return named;
                }
            } catch (IllegalArgumentException ignored) {
                // 모르는 값은 아래 추론으로 떨어진다.
            }
        }
        return when != null && !when.isBlank() ? CustomContextKind.SKILL : CustomContextKind.MEMORY;
    }

    private static List<JsonNode> rowsOf(JsonNode file) {
        if (file == null || !file.isObject()) {
            throw invalidFile();
        }
        List<JsonNode> rows = new ArrayList<>();
        JsonNode global = file.get("customContexts");
        JsonNode semantic = file.get("semanticContexts");
        if (global == null && semantic == null) {
            throw invalidFile();
        }
        collect(global, rows);
        collect(semantic, rows);
        return rows;
    }

    private static void collect(JsonNode array, List<JsonNode> into) {
        if (array == null || array.isNull()) {
            return;
        }
        if (!array.isArray()) {
            throw invalidFile();
        }
        array.forEach(into::add);
    }

    private static CustomContextRejected invalidFile() {
        return CustomContextRejected.invalid("customContext.invalidFile",
                "not a data agent's version export");
    }

    private static String text(JsonNode row, String field) {
        JsonNode v = row.get(field);
        return v == null || v.isNull() ? null : v.asText();
    }
}
