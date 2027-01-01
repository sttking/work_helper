package com.daquv.quvi.agent.tool;

import java.lang.reflect.RecordComponent;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeSet;

import com.daquv.quvi.service.tool.AbstractToolHandler;
import com.daquv.quvi.service.tool.ToolName;
import com.daquv.quvi.service.tool.ToolResponse;
import com.daquv.quvi.agent.tool.dto.CardSpeech;
import com.daquv.quvi.agent.tool.dto.CardValue;
import com.daquv.quvi.agent.tool.dto.ConfirmRequiredData;
import com.daquv.quvi.agent.tool.dto.EditUniversesArgs;
import com.daquv.quvi.config.security.AuthContext;
import com.daquv.quvi.config.security.QuviRole;
import com.daquv.quvi.controller.CheckpointVersionController;
import com.daquv.quvi.controller.DbSourceController;
import com.daquv.quvi.controller.UniverseController;
import com.daquv.quvi.dto.common.BaseResponse;
import com.daquv.quvi.dto.dbsource.DbSourceResponseDto;
import com.daquv.quvi.dto.universe.UniverseAssignRequest;
import com.daquv.quvi.dto.universe.UniverseCreateRequest;
import com.daquv.quvi.dto.universe.UniverseDeletionSummary;
import com.daquv.quvi.dto.universe.UniverseNameDto;
import com.daquv.quvi.i18n.CardWords;
import com.daquv.quvi.i18n.Said;
import com.daquv.quvi.repository.UserRepository;
import com.daquv.quvi.service.SettingService;
import com.daquv.quvi.service.checkpoint.CheckpointVersionService.EntryView;
import com.daquv.quvi.service.checkpoint.VersionItemKind;
import com.daquv.quvi.service.sql.access.AccessDenial;
import com.daquv.quvi.service.universe.UniverseScopeGuard;
import com.daquv.quvi.util.JsonMappers;
import com.daquv.quvi.util.Strings;
import com.fasterxml.jackson.core.type.TypeReference;
import org.springframework.http.ResponseEntity;

/**
 * EditUniverses — Universes 화면의 쓰기 하나. Universe 를 조립하고·이름을 고치고·사람을 세우고·Assignment Condition 을 쓰고·해체하는
 * op 는 모두 확인 카드다 — 첫 호출은 화면이 거절할 것을 op 의 역할로 미리 거절하고 카드만 세우며, 카드를 누른 사람의 호출이 Universe
 * 화면과 같은 컨트롤러로 쓴다. 역할·범위 판정은 그 아래 service 가 누른 사람의 신원으로 다시 잰다. 모두 Universe 의 행이라 Branch 밖이다.
 */
public class EditUniversesHandler extends AbstractToolHandler<ToolState, EditUniversesArgs> {

    public static final String ASSEMBLE = "assemble";
    public static final String RENAME = "rename";
    public static final String ASSIGN = "assign";
    public static final String ASSIGNMENT_CONDITION = "assignmentCondition";
    public static final String DISSOLVE = "dissolve";
    private static final List<String> OPS = List.of(ASSEMBLE, RENAME, ASSIGN, ASSIGNMENT_CONDITION, DISSOLVE);
    // dissolve 의 name 은 누른 사람이 카드에 다시 친 이름이다 — 첫 호출에 agent 가 준 것은 카드에 싣지 않는다.
    private static final Map<String, Set<String>> TAKES = Map.of(
            ASSEMBLE, Set.of("name", "dbSourceIds"),
            RENAME, Set.of("universeId", "name"),
            ASSIGN, Set.of("universeId", "userId"),
            ASSIGNMENT_CONDITION, Set.of("universeId", "condition", "entryId"),
            DISSOLVE, Set.of("universeId", "name"));

    private static final TypeReference<Map<String, Object>> MAP = new TypeReference<>() {};

    private final UniverseController universes;
    private final DbSourceController dbSources;
    private final UniverseScopeGuard scopeGuard;
    private final SettingService settingService;
    private final UserRepository users;
    private final CheckpointVersionController checkpoints;

    public EditUniversesHandler(UniverseController universes, DbSourceController dbSources,
                                UniverseScopeGuard scopeGuard, SettingService settingService, UserRepository users) {
        this(universes, dbSources, scopeGuard, settingService, users, null);
    }

    /** @param checkpoints Resources Version 화면의 컨트롤러 — 없는 자리면 null 이고 Assignment Condition 을 entryId 로 되돌리지 않는다 */
    public EditUniversesHandler(UniverseController universes, DbSourceController dbSources,
                                UniverseScopeGuard scopeGuard, SettingService settingService, UserRepository users,
                                CheckpointVersionController checkpoints) {
        super(EditUniversesArgs.class);
        this.universes = universes;
        this.dbSources = dbSources;
        this.scopeGuard = scopeGuard;
        this.settingService = settingService;
        this.users = users;
        this.checkpoints = checkpoints;
    }

    @Override
    public boolean canHandle(String toolName) {
        return ToolName.EDIT_UNIVERSES.matches(toolName);
    }

    @Override
    protected String handle(ToolState state, String toolName, EditUniversesArgs args) {
        if (!state.hasScreenForCards()) {
            return ToolResponse.error(ToolResponse.TOOL_NOT_AVAILABLE, "Universe operations are applied by a person "
                    + "pressing a card in the console conversation screen, so it cannot be done here. A person does it on "
                    + "the Universes screen.");
        }
        String given = Strings.stripToNull(args.op());
        if (given == null) {
            return ToolResponse.error(ToolResponse.MISSING_ARGUMENT, "op is required: one of " + OPS);
        }
        String op = OPS.stream().filter(o -> o.equalsIgnoreCase(given)).findFirst().orElse(null);
        if (op == null) {
            return ToolResponse.error(ToolResponse.INVALID_ARGUMENT, "op `" + given + "` is not one of " + OPS);
        }
        String untaken = untaken(op, args);
        if (untaken != null) {
            return ToolResponse.error(ToolResponse.INVALID_ARGUMENT, untaken);
        }
        // 카드가 싣는 호출은 op 를 화면의 철자로 싣는다 — 누름이 같은 op 로 돌아오고, 카드의 머리가 op 의 것이 된다.
        EditUniversesArgs call = new EditUniversesArgs(op, args.universeId(), args.name(), args.dbSourceIds(),
                args.userId(), args.condition(), args.entryId(), args.confirm());
        boolean apply = state.confirms(args.confirm());
        return switch (op) {
            case ASSEMBLE -> assemble(state, toolName, call, apply);
            case RENAME -> rename(state, toolName, call, apply);
            case ASSIGN -> assign(state, toolName, call, apply);
            case ASSIGNMENT_CONDITION -> saveCondition(state, toolName, call, apply);
            default -> dissolve(state, toolName, call, apply);
        };
    }

    /** @return op 가 받지 않는 인자를 준 호출의 거절 사유, 없으면 null. 카드만 싣는 confirm 은 대조하지 않는다 */
    private static String untaken(String op, EditUniversesArgs args) {
        Set<String> taken = TAKES.get(op);
        Set<String> extra = new TreeSet<>();
        JsonMappers.DEFAULT.convertValue(args, MAP).forEach((field, value) -> {
            if (value != null && !"op".equals(field) && !"confirm".equals(field) && !taken.contains(field)) {
                extra.add(field);
            }
        });
        return extra.isEmpty() ? null : "op " + op + " does not take " + extra + "; it takes " + new TreeSet<>(taken);
    }

    private String assemble(ToolState state, String toolName, EditUniversesArgs args, boolean apply) {
        String name = text(args.name());
        if (name == null) {
            return ToolResponse.error(ToolResponse.MISSING_ARGUMENT, "name is required — the new Universe's name");
        }
        List<Long> ids = args.dbSourceIds() == null ? List.of() : args.dbSourceIds().stream().distinct().toList();
        if (ids.isEmpty()) {
            return ToolResponse.error(ToolResponse.MISSING_ARGUMENT,
                    "dbSourceIds is required — at least one, from ReadUniverses view dbSources");
        }
        if (apply) {
            UniverseCreateRequest request = new UniverseCreateRequest();
            request.setName(name);
            request.setDbConnectionIds(ids);
            UniverseNameDto created = dataOf(universes.create(request));
            Map<String, Object> data = new LinkedHashMap<>();
            data.put("message", "Universe '" + created.name() + "' assembled. Nobody stands in it until someone is "
                    + "assigned (op assign).");
            data.put("universeId", created.universeId());
            return ToolResponse.success(data);
        }
        scopeGuard.requireSystemAdmin();
        Map<Long, String> labels = new LinkedHashMap<>();
        List<DbSourceResponseDto> active = dataOf(dbSources.getConnections(false));
        (active == null ? List.<DbSourceResponseDto>of() : active).forEach(s -> labels.put(s.getId(), s.getLabel()));
        List<Long> unknown = ids.stream().filter(id -> !labels.containsKey(id)).toList();
        if (!unknown.isEmpty()) {
            return ToolResponse.error(ToolResponse.INVALID_ARGUMENT, "dbSourceIds " + unknown + " are not active DB "
                    + "Sources — ids from ReadUniverses view dbSources");
        }
        List<ConfirmRequiredData.Change> changes = new ArrayList<>();
        changes.add(ConfirmRequiredData.Change.of("universe", null, name));
        ids.forEach(id -> changes.add(ConfirmRequiredData.Change.of("dbSource", null, labels.get(id))));
        return ToolResponse.success(ConfirmRequiredData.forUniverse(List.of(name), changes,
                CardSpeech.of(Said.of("lead.universe.assemble", "target", name), Said.of("effect.universe.assemble"))
                        .warning(Said.of("warn.universe.assemble")), state, toolName, args));
    }

    private String rename(ToolState state, String toolName, EditUniversesArgs args, boolean apply) {
        UniverseNameDto universe = visible(args.universeId());
        if (universe == null) {
            return notVisible(args.universeId());
        }
        String name = text(args.name());
        if (name == null) {
            return ToolResponse.error(ToolResponse.MISSING_ARGUMENT, "name is required — the Universe's new name");
        }
        if (apply) {
            UniverseNameDto renamed = dataOf(universes.rename(universe.universeId(), Map.of("name", name)));
            return ToolResponse.success(Map.of("message", "Universe " + renamed.universeId() + " renamed to '"
                    + renamed.name() + "'."));
        }
        // UniverseCrudService#rename 과 같은 줄 — System Admin 은 어느 Universe 든, Universe Admin 은 자기가 선 것만.
        if (!AuthContext.hasRole(QuviRole.SYSTEM_ADMIN)) {
            if (!AuthContext.hasRole(QuviRole.UNIVERSE_ADMIN)) {
                return ToolResponse.error(ToolResponse.NOT_AUTHORIZED,
                        "A Universe is renamed by its Universe Admin or a System Admin.");
            }
            scopeGuard.requireUniverse(universe.universeId());
        }
        if (name.equals(universe.name())) {
            return ToolResponse.error(ToolResponse.NO_OP_EDIT, "The Universe is already named '" + name + "'.");
        }
        return ToolResponse.success(ConfirmRequiredData.forUniverse(List.of(universe.name()),
                List.of(ConfirmRequiredData.Change.of("name", universe.name(), name)),
                CardSpeech.of(Said.of("lead.universe.rename", "target", universe.name(), "name", name),
                        Said.of("effect.universe.rename")), state, toolName, args));
    }

    private String assign(ToolState state, String toolName, EditUniversesArgs args, boolean apply) {
        UniverseNameDto universe = visible(args.universeId());
        if (universe == null) {
            return notVisible(args.universeId());
        }
        String userId = text(args.userId());
        if (userId == null) {
            return ToolResponse.error(ToolResponse.MISSING_ARGUMENT, "userId is required — the person to stand there");
        }
        if (apply) {
            UniverseAssignRequest request = new UniverseAssignRequest();
            request.setTargetUserId(userId);
            universes.assign(universe.universeId(), request);
            return ToolResponse.success(Map.of("message", userId + " now stands in Universe '" + universe.name() + "'."));
        }
        if (users.findLive(userId).isEmpty()) {
            return ToolResponse.error(ToolResponse.INVALID_ARGUMENT, "No user has userId " + userId + ".");
        }
        scopeGuard.requireAssigner(universe.universeId(), userId);
        Long current = settingService.assignedUniverseIdOf(userId);
        if (universe.universeId().equals(current)) {
            return ToolResponse.error(ToolResponse.NO_OP_EDIT, userId + " already stands in this Universe.");
        }
        CardValue from = current == null ? CardValue.word("value.unassigned") : CardValue.of(nameOf(current));
        CardSpeech speech = CardSpeech.of(Said.of("lead.universe.assign", "user", userId, "target", universe.name()),
                Said.all(Said.of("effect.universe.assign"),
                        userId.equals(actor(state)) ? Said.of("effect.universe.assignSelf") : null));
        return ToolResponse.success(ConfirmRequiredData.forUniverse(List.of(userId),
                List.of(ConfirmRequiredData.Change.named(Said.data(userId), from, universe.name())), speech, state,
                toolName, args));
    }

    private String saveCondition(ToolState state, String toolName, EditUniversesArgs args, boolean apply) {
        UniverseNameDto universe = visible(args.universeId());
        if (universe == null) {
            return notVisible(args.universeId());
        }
        String entryId = text(args.entryId());
        if (entryId != null) {
            if (args.condition() != null) {
                return ToolResponse.error(ToolResponse.INVALID_ARGUMENT, "Pass condition or entryId, not both: "
                        + "condition sets a new one, entryId restores the one a Resources Version left.");
            }
            return restoreCondition(state, toolName, args, universe, entryId, apply);
        }
        if (args.condition() == null) {
            return ToolResponse.error(ToolResponse.MISSING_ARGUMENT,
                    "condition is required — an empty string removes the Assignment Condition; or entryId from "
                            + "ReadUniverses view assignmentHistory to restore an earlier one");
        }
        String condition = args.condition().strip();
        if (apply) {
            universes.saveAssignmentCondition(universe.universeId(), Map.of("condition", condition));
            return ToolResponse.success(Map.of("message", condition.isEmpty()
                    ? "Assignment Condition of Universe '" + universe.name() + "' removed."
                    : "Assignment Condition of Universe '" + universe.name() + "' saved."));
        }
        scopeGuard.requireAssigner(universe.universeId());
        if (!condition.isEmpty()) {
            String rejection = AccessDenial.rejectionOf(condition);
            if (rejection != null) {
                return ToolResponse.error(ToolResponse.INVALID_ARGUMENT, rejection);
            }
        }
        Map<Long, String> conditions = dataOf(universes.assignmentConditions());
        String before = conditions == null ? null : conditions.get(universe.universeId());
        if (Objects.equals(before == null ? "" : before, condition)) {
            return ToolResponse.error(ToolResponse.NO_OP_EDIT, "The Assignment Condition is already that.");
        }
        CardSpeech speech = condition.isEmpty()
                ? CardSpeech.of(Said.of("lead.universe.removeCondition", "target", universe.name()),
                        Said.of("effect.universe.removeCondition"))
                : CardSpeech.of(Said.of("lead.universe.saveCondition", "target", universe.name()),
                        Said.all(Said.of("effect.universe.saveCondition"),
                                Said.of("effect.universe.conditionOverlap")));
        return ToolResponse.success(ConfirmRequiredData.forUniverse(List.of(universe.name()),
                List.of(ConfirmRequiredData.Change.of("assignmentCondition", before, condition.isEmpty() ? null
                        : condition)), speech, state, toolName, args));
    }

    // Resources Version 의 되돌리기 — 화면과 같은 컨트롤러로 써서 그 건을 출처로 새 건이 남는다. 역할은 저장과 같은 배정하는 사람이다.
    private String restoreCondition(ToolState state, String toolName, EditUniversesArgs args,
                                    UniverseNameDto universe, String entryId, boolean apply) {
        if (checkpoints == null) {
            return ToolResponse.error(ToolResponse.TOOL_NOT_AVAILABLE, "Resources Version cannot be restored in this "
                    + "deployment; pass condition instead.");
        }
        scopeGuard.requireAssigner(universe.universeId());
        EntryView target = dataOf(checkpoints.resource(entryId));
        if (target.entry().kind() != VersionItemKind.UNIVERSE_ASSIGNMENT
                || !universe.universeId().equals(target.entry().universeId())) {
            return ToolResponse.error(ToolResponse.INVALID_ARGUMENT, "Resources Version " + target.number() + " is not "
                    + "an Assignment Condition of Universe '" + universe.name() + "' — an entryId from ReadUniverses "
                    + "view assignmentHistory with universeId " + universe.universeId());
        }
        if (apply) {
            EntryView now = dataOf(checkpoints.restoreResource(entryId));
            Map<String, Object> data = new LinkedHashMap<>();
            data.put("message", "Assignment Condition of Universe '" + universe.name() + "' set back to "
                    + target.number() + "; recorded as Resources Version " + now.number() + ".");
            data.put("entryId", now.entry().id());
            return ToolResponse.success(data);
        }
        if (!target.restorable()) {
            return ToolResponse.error(ToolResponse.PRECONDITION_NOT_MET, "Resources Version " + target.number()
                    + " cannot be restored: " + ResourcesVersionViews.whyNot(target.notRestorable()) + ".");
        }
        Map<Long, String> conditions = dataOf(universes.assignmentConditions());
        String before = conditions == null ? null : conditions.get(universe.universeId());
        Object then = target.entry().after() == null ? null : target.entry().after().get("condition");
        return ToolResponse.success(ConfirmRequiredData.forUniverse(List.of(universe.name()),
                List.of(ConfirmRequiredData.Change.of("assignmentCondition", before,
                        then == null ? null : String.valueOf(then))),
                CardSpeech.of(Said.of("lead.universe.restoreCondition", "target", universe.name(), "number",
                        target.number()), Said.all(Said.of("effect.universe.restoreCondition"),
                        Said.of("effect.universe.conditionOverlap"))), state, toolName, args));
    }

    private String dissolve(ToolState state, String toolName, EditUniversesArgs args, boolean apply) {
        if (args.universeId() == null) {
            return ToolResponse.error(ToolResponse.MISSING_ARGUMENT, "universeId is required — from ReadUniverses");
        }
        if (apply) {
            // 다시 친 이름은 누른 사람이 카드에 친 것이다 — 다른 Universe 를 지우는 것을 막는 확인이라 agent 가 채울 수 없다.
            String typed = text(args.name());
            if (typed == null) {
                return ToolResponse.error(ToolResponse.MISSING_ARGUMENT,
                        "Type the Universe's name on the card to dissolve it.");
            }
            universes.delete(args.universeId(), Map.of("name", typed));
            return ToolResponse.success(Map.of("message", "Universe '" + typed + "' dissolved."));
        }
        UniverseDeletionSummary summary = dataOf(universes.deletePreview(args.universeId()));
        if (summary.blocked() != null && !summary.blocked().isBlank()) {
            return ToolResponse.error(ToolResponse.PRECONDITION_NOT_MET, summary.blocked());
        }
        List<ConfirmRequiredData.Change> changes = new ArrayList<>();
        changes.add(ConfirmRequiredData.Change.of("universe", summary.name(), CardValue.word("value.deleted")));
        changes.addAll(counts(summary));
        EditUniversesArgs card = new EditUniversesArgs(DISSOLVE, args.universeId(), null, null, null, null, null, null);
        return ToolResponse.success(ConfirmRequiredData.forUniverse(List.of(summary.name()), changes,
                CardSpeech.of(Said.of("lead.universe.dissolve", "target", summary.name()),
                                Said.of("effect.universe.dissolve"))
                        .warning(Said.of("warn.universe.dissolve")), state, toolName, card));
    }

    // 지워질 수는 n → 삭제됨, 남는 수(kept*)는 n → n. 수를 하나씩 적지 않는 것은 해체가 지울 것이 늘 때 카드가 따라가게 하려는 것이다.
    private static List<ConfirmRequiredData.Change> counts(UniverseDeletionSummary summary) {
        List<ConfirmRequiredData.Change> out = new ArrayList<>();
        for (RecordComponent c : UniverseDeletionSummary.class.getRecordComponents()) {
            if (c.getType() != long.class || "assignedUsers".equals(c.getName())) {
                continue;
            }
            long n;
            try {
                n = (long) c.getAccessor().invoke(summary);
            } catch (ReflectiveOperationException e) {
                throw new IllegalStateException(e);
            }
            if (n == 0) {
                continue;
            }
            boolean kept = c.getName().startsWith("kept");
            String key = "item.universe." + c.getName();
            ConfirmRequiredData.Change row = ConfirmRequiredData.Change.named(c.getName(),
                    CardWords.has(key) ? Said.of(key) : Said.data(c.getName()), String.valueOf(n),
                    kept ? String.valueOf(n) : CardValue.word("value.deleted"));
            out.add(kept ? row.unchanged() : row);
        }
        return out;
    }

    private UniverseNameDto visible(Long universeId) {
        if (universeId == null) {
            return null;
        }
        List<UniverseNameDto> all = dataOf(universes.listNames());
        return all == null ? null : all.stream().filter(u -> universeId.equals(u.universeId())).findFirst().orElse(null);
    }

    private String nameOf(Long universeId) {
        UniverseNameDto u = visible(universeId);
        return u != null ? u.name() : "Universe " + universeId;
    }

    private static String notVisible(Long universeId) {
        return universeId == null
                ? ToolResponse.error(ToolResponse.MISSING_ARGUMENT, "universeId is required — from ReadUniverses")
                : ToolResponse.error(ToolResponse.INVALID_ARGUMENT, "universeId " + universeId
                        + " is not a Universe this person can see — ids from ReadUniverses view universes");
    }

    private static String actor(ToolState state) {
        return state.getActingUserId() != null ? state.getActingUserId() : state.getUserId();
    }

    private static String text(String value) {
        return value == null || value.isBlank() ? null : value.strip();
    }

    private static <T> T dataOf(ResponseEntity<? extends BaseResponse<T>> response) {
        return response.getBody() == null ? null : response.getBody().getData();
    }
}
