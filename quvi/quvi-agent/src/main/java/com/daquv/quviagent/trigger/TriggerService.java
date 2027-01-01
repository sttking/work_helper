package com.daquv.quviagent.trigger;

import java.time.Clock;
import java.time.DateTimeException;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.function.UnaryOperator;

import com.daquv.quviagent.llmsetting.LlmModels;
import com.daquv.quviagent.support.Ids;

/**
 * 한 사람의 Conversation Trigger 를 만들고 고치고 지우고 켜고 끈다 — 모든 입구는 부른 사람({@code owner})을 받아 그 사람의 트리거만
 * 본다. 남의 트리거 id 는 없는 트리거와 같다.
 *
 * <p>불변식: 만들거나 켜는 것은 발화하지 않는다 — 켜기 전·끈 동안의 사건(끝난 턴·지난 시각)은 그 뒤에도 발화하지 않는다.
 */
final class TriggerService {

    static final int MAX_PER_PERSON = 20;
    static final int MAX_NAME = 200;
    static final int MAX_SKILL = 200;
    static final int MAX_MESSAGE = 20_000;
    static final int FAILURE_LIMIT = 5;
    static final int MAX_PATH = 200;
    static final int MAX_ARGUMENTS = 2_000;
    static final int MAX_CURSOR = 1_000;
    static final int MAX_POLL_MINUTES = 7 * 24 * 60;
    static final int MAX_AFTER_MINUTES = 366 * 24 * 60;

    /**
     * 만들거나 고칠 값 — 고칠 때 null 인 칸은 지금 값을 둔다.
     *
     * @param eventKeyPath  사건 열쇠의 JSON Pointer. 고칠 때 빈 글은 비움이다
     * @param targetKeyPath 대상 열쇠의 JSON Pointer. 고칠 때 빈 글은 비움이다
     * @param titlePath     대화 제목의 JSON Pointer. 고칠 때 빈 글은 비움이다
     * @param endPath       대상이 끝났는지의 JSON Pointer. 대상 열쇠가 있어야 한다. 고칠 때 빈 글은 비움이다
     * @param mcp           {@link TriggerSourceKind#MCP} 의 설정 — 고칠 때는 바꿀 칸만({@link McpSettings#with})
     * @param fireAt        {@link TriggerSourceKind#ONCE} 의 시각 — UTC 벽시계
     */
    record Draft(String name, TriggerSourceKind source, TurnScope scope, String cron, String skill, String message,
                 String orchestrator, String eventKeyPath, String targetKeyPath, McpSettings mcp,
                 LocalDateTime fireAt, String model, String effort, String titlePath, String endPath,
                 Boolean mergeBlocked) {

        Draft(String name, TriggerSourceKind source, TurnScope scope, String cron, String skill, String message,
              String orchestrator, String eventKeyPath, String targetKeyPath, McpSettings mcp, LocalDateTime fireAt,
              String model, String effort, String titlePath, String endPath) {
            this(name, source, scope, cron, skill, message, orchestrator, eventKeyPath, targetKeyPath, mcp, fireAt, model,
                    effort, titlePath, endPath, null);
        }

        Draft(String name, TriggerSourceKind source, TurnScope scope, String cron, String skill, String message,
              String orchestrator, String eventKeyPath, String targetKeyPath, McpSettings mcp, LocalDateTime fireAt,
              String model, String effort) {
            this(name, source, scope, cron, skill, message, orchestrator, eventKeyPath, targetKeyPath, mcp, fireAt, model,
                    effort, null, null);
        }

        Draft withMergeBlocked(Boolean on) {
            return new Draft(name, source, scope, cron, skill, message, orchestrator, eventKeyPath, targetKeyPath, mcp,
                    fireAt, model, effort, titlePath, endPath, on);
        }

        Draft withFireAt(LocalDateTime at) {
            return new Draft(name, source, scope, cron, skill, message, orchestrator, eventKeyPath, targetKeyPath, mcp,
                    at, model, effort, titlePath, endPath, mergeBlocked);
        }

        Draft(String name, TriggerSourceKind source, TurnScope scope, String cron, String skill, String message,
              String orchestrator, String eventKeyPath, String targetKeyPath, McpSettings mcp, LocalDateTime fireAt) {
            this(name, source, scope, cron, skill, message, orchestrator, eventKeyPath, targetKeyPath, mcp, fireAt, null,
                    null);
        }

        Draft(String name, TriggerSourceKind source, TurnScope scope, String cron, String skill, String message,
              String orchestrator, String eventKeyPath, String targetKeyPath, McpSettings mcp) {
            this(name, source, scope, cron, skill, message, orchestrator, eventKeyPath, targetKeyPath, mcp, null);
        }

        Draft(String name, TriggerSourceKind source, TurnScope scope, String cron, String skill, String message,
              String orchestrator) {
            this(name, source, scope, cron, skill, message, orchestrator, null, null, null);
        }

        Draft(String name, TriggerSourceKind source, TurnScope scope, String cron, String skill, String message) {
            this(name, source, scope, cron, skill, message, null);
        }
    }

    /** 고칠 때 "배포의 기본으로 돌린다"를 뜻하는 값 — 저장은 null 이다. */
    static final String DEFAULT_ORCHESTRATOR = "default";
    /** 고칠 때 고른 모델·effort 를 지운다는 값 — 저장은 null 이다. */
    static final String DEFAULT_CHOICE = "default";
    private static final Set<String> ORCHESTRATORS = Set.of("native", "claude", "codex");

    /** @param callKey 만든 {@link TriggerSourceKind#CALL} 트리거의 호출 key 원문 — 이때 한 번만 있다. 다른 종류는 null */
    record Created(QuringTrigger trigger, String callKey) {
    }

    private final TriggerRecords records;
    private final Map<TriggerSourceKind, TriggerSource> sources;
    private final Clock clock;

    /** 지명한 모델을 저장할 값으로 — {@code LlmModels#namedModel}. */
    interface Models {
        Models AS_GIVEN = (owner, universe, orchestrator, model) -> model == null || model.isBlank() ? null
                : model.strip();

        /** @throws IllegalArgumentException 받지 않는 값 */
        String named(String owner, Long universe, String orchestrator, String model);

        /** 저장한 값을 사람이 읽을 이름으로 — 등록 모델의 id 는 그 이름이다. */
        default String label(String model) {
            return model;
        }
    }

    private final Models models;

    /** @return null 은 null */
    String modelLabel(String model) {
        return model == null ? null : models.label(model);
    }

    TriggerService(TriggerRecords records, Map<TriggerSourceKind, TriggerSource> sources, Clock clock) {
        this(records, sources, clock, Models.AS_GIVEN);
    }

    /** @param clock UTC — 저장된 시각이 모두 UTC 벽시계다 */
    TriggerService(TriggerRecords records, Map<TriggerSourceKind, TriggerSource> sources, Clock clock, Models models) {
        this.models = models;
        this.records = records;
        this.sources = sources;
        this.clock = clock;
    }

    List<QuringTrigger> list(String owner) {
        return records.ownedBy(owner);
    }

    List<QuringTriggerMove> moves(String owner) {
        return records.movesOf(owner);
    }

    QuringTrigger owned(String owner, long triggerId) {
        QuringTrigger trigger = records.owned(triggerId, owner).orElseThrow(TriggerRefused::notFound);
        if (!trigger.known()) {
            throw TriggerRefused.invalid("this trigger was written by a newer version of this server; try again once its deploy is over");
        }
        return trigger;
    }

    String message(long triggerId) {
        return records.message(triggerId);
    }

    Map<Long, String> messages(List<Long> triggerIds) {
        return records.messages(triggerIds);
    }

    List<QuringTriggerTarget> targets(long triggerId, int limit) {
        return records.targets(triggerId, limit);
    }

    List<QuringTriggerFire> lastFires(long triggerId, int limit) {
        return records.latest(triggerId, limit);
    }

    /**
     * 만들 값을 잰다 — 쓰기 전에(확인을 묻기 전에) 부른다.
     *
     * @param universeId 그 트리거가 설 Universe. null 이면 어느 Universe 에도 서지 않는다
     * @return 다듬은 값
     */
    Draft checkCreate(String owner, Long universeId, Draft draft) {
        Draft checked = shapeOfNew(owner, universeId, draft);
        if (checked.mcp() != null) {
            sources.get(TriggerSourceKind.MCP).check(candidate(owner, universeId, checked.mcp()));
        }
        return checked;
    }

    private static QuringTrigger candidate(String owner, Long universeId, McpSettings settings) {
        QuringTrigger candidate = QuringTrigger.builder().triggerId(Ids.newLong()).ownerId(owner)
                .universeId(universeId).sourceKind(TriggerSourceKind.MCP).build();
        candidate.mcp(settings);
        return candidate;
    }

    private Draft shapeOfNew(String owner, Long universeId, Draft draft) {
        if (draft.source() == null) {
            throw TriggerRefused.invalid("source is required: TURN_ENDED, SCHEDULE, ONCE, CALL or MCP");
        }
        if (records.countOwnedBy(owner) >= MAX_PER_PERSON) {
            throw new TriggerRefused(TriggerRefused.LIMIT, "you already have " + MAX_PER_PERSON
                    + " triggers, the most one person may have; delete one first — a ONCE trigger that has run fires no more");
        }
        TurnScope scope = null;
        if (draft.source() == TriggerSourceKind.TURN_ENDED) {
            scope = draft.scope() == null ? TurnScope.MINE : draft.scope();
            if (scope == TurnScope.UNIVERSE && universeId == null) {
                throw TriggerRefused.invalid("scope universe needs a Universe, and this conversation stands in none");
            }
        } else if (draft.scope() != null) {
            throw TriggerRefused.invalid("scope is only for source TURN_ENDED");
        }
        String cron = null;
        if (draft.source() == TriggerSourceKind.SCHEDULE) {
            cron = checkCron(draft.cron());
        } else if (draft.cron() != null) {
            throw TriggerRefused.invalid("cron is only for source SCHEDULE");
        }
        LocalDateTime fireAt = null;
        if (draft.source() == TriggerSourceKind.ONCE) {
            fireAt = checkFireAt(draft.fireAt());
        } else if (draft.fireAt() != null) {
            throw TriggerRefused.invalid(ONLY_ONCE);
        }
        String skill = checkSkill(draft.skill());
        String message = checkMessage(draft.message());
        if (skill == null && message.isEmpty()) {
            throw TriggerRefused.invalid("either skill or message is required");
        }
        McpSettings mcp = null;
        if (draft.source() == TriggerSourceKind.MCP) {
            mcp = checkMcp(EMPTY.with(draft.mcp() == null ? EMPTY : draft.mcp()));
        } else if (draft.mcp() != null) {
            throw TriggerRefused.invalid(ONLY_MCP);
        }
        String orchestrator = checkOrchestrator(draft.orchestrator(), false);
        String endPath = emptyToNull(checkPath("endPath", draft.endPath()));
        checkEnds(endPath, emptyToNull(draft.targetKeyPath()));
        return new Draft(checkName(draft.name()), draft.source(), scope, cron, skill, message,
                orchestrator, emptyToNull(checkPath("eventKeyPath",
                        draft.eventKeyPath())), emptyToNull(checkPath("targetKeyPath", draft.targetKeyPath())), mcp,
                fireAt, checkModel(owner, universeId, orchestrator, draft.model()),
                checkEffort(orchestrator, draft.effort()), emptyToNull(checkPath("titlePath", draft.titlePath())), endPath,
                draft.mergeBlocked());
    }

    Created create(String owner, Long universeId, Draft checked) {
        // 확인하는 사이 바뀔 수 있는 것은 다시 잰다 — MCP 의 읽기는 아래 arm 이 다시 한다.
        Draft d = shapeOfNew(owner, universeId, checked);
        LocalDateTime now = now();
        CallKeys.Issued key = d.source() == TriggerSourceKind.CALL ? CallKeys.issue() : null;
        QuringTrigger trigger = QuringTrigger.builder().triggerId(Ids.newLong()).ownerId(owner)
                .universeId(universeId).name(d.name()).sourceKind(d.source()).turnScope(d.scope()).cron(d.cron())
                .callKeyHash(key == null ? null : key.hash()).callKeyLast4(key == null ? null : key.last4())
                .eventKeyPath(d.eventKeyPath()).targetKeyPath(d.targetKeyPath()).titlePath(d.titlePath())
                .endPath(d.endPath()).mergeBlocked(d.mergeBlocked())
                .skill(d.skill()).orchestrator(d.orchestrator()).model(d.model()).effort(d.effort()).nextFireAt(d.fireAt()).enabled(true).enabledAt(now).failureCount(0).createdAt(now).updatedAt(now).build();
        if (d.mcp() != null) {
            trigger.mcp(d.mcp());
        }
        sources.get(d.source()).arm(trigger, now);
        QuringTrigger saved = records.save(trigger, d.message());
        return new Created(saved, key == null ? null : key.key());
    }

    /**
     * 고칠 값을 잰다 — 넘긴 칸만. 종류(source)는 바꾸지 않는다.
     *
     * @return 다듬은 값. 바꿀 것이 없으면 모든 칸이 null
     */
    Draft checkUpdate(QuringTrigger trigger, Draft draft) {
        if (draft.source() != null && draft.source() != trigger.getSourceKind()) {
            throw TriggerRefused.invalid("source cannot change; delete this trigger and create another");
        }
        if (draft.scope() != null && trigger.getSourceKind() != TriggerSourceKind.TURN_ENDED) {
            throw TriggerRefused.invalid("scope is only for source TURN_ENDED");
        }
        if (draft.scope() == TurnScope.UNIVERSE && trigger.getUniverseId() == null) {
            throw TriggerRefused.invalid("scope universe needs a Universe, and this trigger stands in none");
        }
        if (draft.cron() != null && trigger.getSourceKind() != TriggerSourceKind.SCHEDULE) {
            throw TriggerRefused.invalid("cron is only for source SCHEDULE");
        }
        if (draft.fireAt() != null && trigger.getSourceKind() != TriggerSourceKind.ONCE) {
            throw TriggerRefused.invalid(ONLY_ONCE);
        }
        LocalDateTime fireAt = draft.fireAt() == null || draft.fireAt().equals(trigger.getNextFireAt()) ? null
                : checkFireAt(draft.fireAt());
        McpSettings mcp = null;
        if (draft.mcp() != null) {
            if (trigger.getSourceKind() != TriggerSourceKind.MCP) {
                throw TriggerRefused.invalid(ONLY_MCP);
            }
            McpSettings next = checkMcp(trigger.mcp().with(draft.mcp()));
            if (!next.equals(trigger.mcp())) {
                sources.get(TriggerSourceKind.MCP).check(candidate(trigger.getOwnerId(), trigger.getUniverseId(), next));
                mcp = next;
            }
        }
        String name = draft.name() == null ? null : checkName(draft.name());
        String cron = draft.cron() == null ? null : checkCron(draft.cron());
        String skill = draft.skill() == null ? null : draft.skill().isBlank() ? "" : checkSkill(draft.skill());
        String message = draft.message() == null ? null : checkMessage(draft.message());
        String currentMessage = records.message(trigger.getTriggerId());
        String nextSkill = skill == null ? trigger.getSkill() : skill.isEmpty() ? null : skill;
        String nextMessage = message == null ? currentMessage : message;
        if (nextSkill == null && nextMessage.isEmpty()) {
            throw TriggerRefused.invalid("either skill or message is required");
        }
        String skillChange = skill == null ? null
                : skill.isEmpty() ? (trigger.getSkill() == null ? null : "") : same(skill, trigger.getSkill());
        String orchestrator = checkOrchestrator(draft.orchestrator(), true);
        String current = trigger.getOrchestrator() == null ? DEFAULT_ORCHESTRATOR : trigger.getOrchestrator();
        // 모델·effort 는 오케스트레이터의 것이라 그것을 바꾸면 지명하지 않은 쪽은 비운다.
        boolean moved = orchestrator != null && !orchestrator.equals(current);
        String runsOn = orchestrator == null ? trigger.getOrchestrator()
                : DEFAULT_ORCHESTRATOR.equals(orchestrator) ? null : orchestrator;
        String model = changedChoice(draft.model(), moved ? null : trigger.getModel(),
                given -> checkModel(trigger.getOwnerId(), trigger.getUniverseId(), runsOn, given));
        String effort = changedChoice(draft.effort(), moved ? null : trigger.getEffort(),
                given -> checkEffort(runsOn, given));
        String targetKeyPath = changedPath("targetKeyPath", draft.targetKeyPath(), trigger.getTargetKeyPath());
        String endPath = changedPath("endPath", draft.endPath(), trigger.getEndPath());
        checkEnds(emptyToNull(endPath == null ? trigger.getEndPath() : endPath),
                emptyToNull(targetKeyPath == null ? trigger.getTargetKeyPath() : targetKeyPath));
        return new Draft(same(name, trigger.getName()), null, draft.scope() == trigger.getTurnScope() ? null
                : draft.scope(), same(cron, trigger.getCron()), skillChange,
                message == null || message.equals(currentMessage) ? null : message,
                same(orchestrator, current), changedPath("eventKeyPath", draft.eventKeyPath(), trigger.getEventKeyPath()),
                targetKeyPath, mcp,
                fireAt, model, effort, changedPath("titlePath", draft.titlePath(), trigger.getTitlePath()),
                endPath, draft.mergeBlocked() == null || draft.mergeBlocked() == trigger.blocksMerge()
                        ? null : draft.mergeBlocked());
    }

    private static void checkEnds(String endPath, String targetKeyPath) {
        if (endPath != null && targetKeyPath == null) {
            throw TriggerRefused.invalid("endPath needs targetKeyPath: it deletes the one conversation kept for a target");
        }
    }

    /** @return 바뀌지 않으면 null, 고른 것을 지우면 {@link #DEFAULT_CHOICE} */
    private static String changedChoice(String given, String current, UnaryOperator<String> check) {
        if (given == null || given.isBlank()) {
            return null;
        }
        if (DEFAULT_CHOICE.equalsIgnoreCase(given.strip())) {
            return current == null ? null : DEFAULT_CHOICE;
        }
        return same(check.apply(given), current);
    }

    private String checkModel(String owner, Long universe, String orchestrator, String given) {
        if (given == null || given.isBlank() || DEFAULT_CHOICE.equalsIgnoreCase(given.strip())) {
            return null;
        }
        requireOrchestrator(orchestrator);
        try {
            return models.named(owner, universe, orchestrator, given);
        } catch (IllegalArgumentException e) {
            throw TriggerRefused.invalid(e.getMessage());
        }
    }

    private static String checkEffort(String orchestrator, String given) {
        if (given == null || given.isBlank() || DEFAULT_CHOICE.equalsIgnoreCase(given.strip())) {
            return null;
        }
        requireOrchestrator(orchestrator);
        try {
            return LlmModels.namedEffort(orchestrator, given);
        } catch (IllegalArgumentException e) {
            throw TriggerRefused.invalid(e.getMessage());
        }
    }

    private static void requireOrchestrator(String orchestrator) {
        if (orchestrator == null) {
            throw TriggerRefused.invalid("model and effort belong to an orchestrator; name orchestrator (native, claude "
                    + "or codex) with them");
        }
    }

    QuringTrigger update(String owner, long triggerId, Draft changes) {
        QuringTrigger trigger = owned(owner, triggerId);
        Draft d = checkUpdate(trigger, changes);
        LocalDateTime now = now();
        if (d.name() != null) {
            trigger.setName(d.name());
        }
        if (d.scope() != null) {
            trigger.setTurnScope(d.scope());
        }
        if (d.cron() != null) {
            trigger.setCron(d.cron());
            if (trigger.on()) {
                sources.get(trigger.getSourceKind()).arm(trigger, now);
            }
        }
        if (d.fireAt() != null) {
            trigger.setNextFireAt(d.fireAt());
        }
        if (d.eventKeyPath() != null) {
            trigger.setEventKeyPath(emptyToNull(d.eventKeyPath()));
        }
        if (d.targetKeyPath() != null) {
            trigger.setTargetKeyPath(emptyToNull(d.targetKeyPath()));
        }
        if (d.titlePath() != null) {
            trigger.setTitlePath(emptyToNull(d.titlePath()));
        }
        if (d.endPath() != null) {
            trigger.setEndPath(emptyToNull(d.endPath()));
        }
        if (d.mcp() != null) {
            trigger.mcp(d.mcp());
            // 다른 것을 읽게 됐다 — 전의 커서는 새 출처의 자리가 아니다.
            trigger.setCursorValue(null);
            if (trigger.on()) {
                sources.get(TriggerSourceKind.MCP).arm(trigger, now);
            }
        }
        if (d.skill() != null) {
            trigger.setSkill(d.skill().isEmpty() ? null : d.skill());
        }
        if (d.orchestrator() != null) {
            trigger.setOrchestrator(DEFAULT_ORCHESTRATOR.equals(d.orchestrator()) ? null : d.orchestrator());
            trigger.setModel(null);
            trigger.setEffort(null);
        }
        if (d.model() != null) {
            trigger.setModel(DEFAULT_CHOICE.equals(d.model()) ? null : d.model());
        }
        if (d.effort() != null) {
            trigger.setEffort(DEFAULT_CHOICE.equals(d.effort()) ? null : d.effort());
        }
        if (d.mergeBlocked() != null) {
            trigger.setMergeBlocked(d.mergeBlocked());
        }
        trigger.setUpdatedAt(now);
        return d.message() == null ? records.save(trigger) : records.save(trigger, d.message());
    }

    // 값의 집합은 앱이 쥔다. 지금 설 수 있는지는 여기서 재지 않는다 — 대화를 여는 때 정해진다.
    private static String checkOrchestrator(String given, boolean update) {
        if (given == null) {
            return null;
        }
        String value = given.strip().toLowerCase(Locale.ROOT);
        if (ORCHESTRATORS.contains(value) || update && DEFAULT_ORCHESTRATOR.equals(value)) {
            return value;
        }
        throw TriggerRefused.invalid("orchestrator is one of native, claude, codex"
                + (update ? ", or default to follow the deployment's default" : ""));
    }

    /** 머지 차단을 켠다 — 차단된 대화가 트리거를 켜거나 key 를 바꿀 때. 끄는 것은 {@link #update} 만 한다. */
    void blockMerge(String owner, long triggerId) {
        QuringTrigger trigger = owned(owner, triggerId);
        if (!trigger.blocksMerge()) {
            trigger.setMergeBlocked(true);
            trigger.setUpdatedAt(now());
            records.save(trigger);
        }
    }

    void delete(String owner, long triggerId) {
        records.delete(owned(owner, triggerId));
    }

    /** 켠 때부터의 사건만 발화한다 — 꺼진 사이 끝난 턴·지난 시각은 읽지 않는다. 이미 켜져 있으면 그대로다. */
    QuringTrigger enable(String owner, long triggerId) {
        QuringTrigger trigger = owned(owner, triggerId);
        if (trigger.on()) {
            return trigger;
        }
        checkEnable(trigger);
        LocalDateTime now = now();
        trigger.setEnabled(true);
        trigger.setEnabledAt(now);
        trigger.setDisabledReason(null);
        trigger.setFailureCount(0);
        trigger.setReadFailureCount(0);
        trigger.setUpdatedAt(now);
        sources.get(trigger.getSourceKind()).arm(trigger, now);
        return records.save(trigger);
    }

    /** 시각이 지난 {@link TriggerSourceKind#ONCE} 는 켜도 발화할 일이 없다 — 켜진 채 잠자코 있지 않게 거절한다. */
    void checkEnable(QuringTrigger trigger) {
        if (trigger.getSourceKind() == TriggerSourceKind.ONCE
                && (trigger.getNextFireAt() == null || !trigger.getNextFireAt().isAfter(now()))) {
            throw TriggerRefused.invalid("its one time has passed; update it with a new fireAt or afterMinutes, then "
                    + "enable it");
        }
    }

    QuringTrigger disable(String owner, long triggerId) {
        QuringTrigger trigger = owned(owner, triggerId);
        if (!trigger.on()) {
            return trigger;
        }
        trigger.setEnabled(false);
        trigger.setDisabledReason("switched off by its owner");
        trigger.setUpdatedAt(now());
        QuringTrigger off = records.save(trigger);
        records.refuseQueued(triggerId, "the trigger was switched off", now());
        return off;
    }

    /** @return 새 호출 key 원문 — 이때 한 번만 있다. 옛 key 는 곧 쓸 수 없다 */
    String rotateKey(String owner, long triggerId) {
        QuringTrigger trigger = owned(owner, triggerId);
        if (trigger.getSourceKind() != TriggerSourceKind.CALL) {
            throw TriggerRefused.invalid("only a trigger with source CALL has a call key");
        }
        CallKeys.Issued key = CallKeys.issue();
        trigger.setCallKeyHash(key.hash());
        trigger.setCallKeyLast4(key.last4());
        trigger.setUpdatedAt(now());
        records.save(trigger);
        return key.key();
    }

    private static final McpSettings EMPTY = new McpSettings(null, null, null, null, null, null, null, null);
    private static final String ONLY_ONCE = "fireAt and afterMinutes are only for source ONCE";
    private static final String ONLY_MCP = "server, resource, tool, toolArguments, pollMinutes, itemsPath, cursorPath and "
            + "cursorArgument are only for source MCP";

    // 모양만 — 서버에 닿는 검사는 출처가 한다.
    private static McpSettings checkMcp(McpSettings s) {
        if (blank(s.server())) {
            throw TriggerRefused.invalid("server is required for source MCP: the name of a registered MCP Server");
        }
        if (s.server().length() > 64) {
            throw TriggerRefused.invalid("no MCP Server is registered as " + s.server());
        }
        if (s.resource() == null && s.tool() == null) {
            throw TriggerRefused.invalid("source MCP needs a resource to subscribe to, a tool to call, or both");
        }
        if (s.resource() != null && s.resource().length() > 1_000) {
            throw TriggerRefused.invalid("resource is at most 1000 characters");
        }
        if (s.tool() != null && s.tool().length() > 200) {
            throw TriggerRefused.invalid("tool is at most 200 characters");
        }
        if (s.tool() != null && (s.pollMinutes() == null || s.pollMinutes() < 1
                || s.pollMinutes() > MAX_POLL_MINUTES)) {
            throw TriggerRefused.invalid("pollMinutes is required with tool, 1 to " + MAX_POLL_MINUTES);
        }
        if (s.arguments() != null && s.arguments().length() > MAX_ARGUMENTS) {
            throw TriggerRefused.invalid("toolArguments is at most " + MAX_ARGUMENTS + " characters of JSON");
        }
        if (s.cursorArgument() != null && s.cursorArgument().length() > MAX_PATH) {
            throw TriggerRefused.invalid("cursorArgument is at most " + MAX_PATH + " characters");
        }
        if (s.itemsPath() == null) {
            throw TriggerRefused.invalid("itemsPath is required for source MCP (an empty string is the whole result)");
        }
        checkPath("itemsPath", s.itemsPath());
        if (blank(s.cursorPath())) {
            throw TriggerRefused.invalid("cursorPath is required for source MCP");
        }
        checkPath("cursorPath", s.cursorPath());
        return s;
    }

    private static String checkPath(String field, String path) {
        if (path == null) {
            return null;
        }
        if (path.length() > MAX_PATH || !ItemPaths.valid(path)) {
            throw TriggerRefused.invalid(field + " must be a JSON Pointer such as /id or /issue/number, at most "
                    + MAX_PATH + " characters");
        }
        return path;
    }

    private static String changedPath(String field, String path, String current) {
        return same(checkPath(field, path), current == null ? "" : current);
    }

    private static boolean blank(String text) {
        return text == null || text.isBlank();
    }

    private static String emptyToNull(String text) {
        return blank(text) ? null : text;
    }

    /**
     * 한 번 도는 시각을 읽는다 — 시각({@code fireAt})이나 지금부터의 분({@code afterMinutes}) 가운데 하나.
     *
     * @return UTC 벽시계. 둘 다 없으면 null
     */
    LocalDateTime oneTime(String fireAt, Integer afterMinutes) {
        if (fireAt != null && afterMinutes != null) {
            throw TriggerRefused.invalid("give fireAt or afterMinutes, not both");
        }
        if (afterMinutes != null) {
            if (afterMinutes < 1 || afterMinutes > MAX_AFTER_MINUTES) {
                throw TriggerRefused.invalid("afterMinutes is 1 to " + MAX_AFTER_MINUTES);
            }
            return now().plusMinutes(afterMinutes).truncatedTo(ChronoUnit.SECONDS);
        }
        if (fireAt == null) {
            return null;
        }
        String given = fireAt.strip();
        try {
            return OffsetDateTime.parse(given).withOffsetSameInstant(ZoneOffset.UTC).toLocalDateTime()
                    .truncatedTo(ChronoUnit.SECONDS);
        } catch (DateTimeException noOffset) {
            try {
                return LocalDateTime.parse(given).atZone(TriggerSchedules.ZONE)
                        .withZoneSameInstant(ZoneOffset.UTC).toLocalDateTime().truncatedTo(ChronoUnit.SECONDS);
            } catch (DateTimeException e) {
                throw TriggerRefused.invalid("fireAt must be a date and time such as 2030-01-31T15:00, read in "
                        + "Asia/Seoul unless it carries an offset");
            }
        }
    }

    private LocalDateTime checkFireAt(LocalDateTime fireAt) {
        if (fireAt == null) {
            throw TriggerRefused.invalid("fireAt or afterMinutes is required for source ONCE");
        }
        LocalDateTime now = now();
        if (!fireAt.isAfter(now)) {
            throw TriggerRefused.invalid("the time " + TriggerSchedules.seoul(fireAt) + " (Asia/Seoul) has passed; it is "
                    + TriggerSchedules.seoul(now).truncatedTo(ChronoUnit.SECONDS) + " now");
        }
        if (fireAt.isAfter(now.plusMinutes(MAX_AFTER_MINUTES))) {
            throw TriggerRefused.invalid("the time is at most 366 days ahead");
        }
        return fireAt;
    }

    private String checkCron(String cron) {
        if (cron == null || cron.isBlank()) {
            throw TriggerRefused.invalid("cron is required for source SCHEDULE");
        }
        String c = cron.strip().replaceAll("\\s+", " ");
        if (c.length() > 100 || !TriggerSchedules.valid(c)) {
            throw TriggerRefused.invalid("cron must be a 6-field Spring cron (second minute hour day-of-month month "
                    + "day-of-week), read in Asia/Seoul — e.g. '0 0 9 * * MON-FRI'");
        }
        if (TriggerSchedules.next(c, now()) == null) {
            throw TriggerRefused.invalid("the cron never fires again");
        }
        String dense = TriggerSchedules.tooDense(c, now());
        if (dense != null) {
            throw TriggerRefused.invalid(dense);
        }
        return c;
    }

    private static String checkName(String name) {
        String n = name == null ? "" : name.strip();
        if (n.isEmpty() || n.length() > MAX_NAME) {
            throw TriggerRefused.invalid("name is required, 1 to " + MAX_NAME + " characters");
        }
        return n;
    }

    private static String checkSkill(String skill) {
        if (skill == null || skill.isBlank()) {
            return null;
        }
        String s = skill.strip();
        if (s.length() > MAX_SKILL) {
            throw TriggerRefused.invalid("skill is at most " + MAX_SKILL + " characters; it has " + s.length());
        }
        return s;
    }

    private static String checkMessage(String message) {
        String m = message == null ? "" : message.strip();
        if (m.length() > MAX_MESSAGE) {
            throw TriggerRefused.invalid("message is at most " + MAX_MESSAGE + " characters; it has " + m.length());
        }
        return m;
    }

    private static String same(String value, String current) {
        return value == null || value.equals(current) ? null : value;
    }

    private LocalDateTime now() {
        return LocalDateTime.now(clock);
    }
}
