package com.daquv.quviagent.trigger;

import java.time.Clock;
import java.time.ZoneId;
import java.util.List;
import java.util.Set;
import java.util.function.Predicate;

import com.daquv.quviagent.llm.dto.ToolDefinition;
import com.daquv.quviagent.relay.ToolGate;
import com.daquv.quviagent.runtime.tool.ToolHandler;
import com.daquv.quviagent.store.SessionStore;

/**
 * 사람이 연 모든 턴에 서는 내장 도구 — 자기 Conversation Trigger 를 보고 고치는 {@code ListTriggers}·{@code EditTrigger}, 읽을 수 있는
 * 끝난 턴을 읽고 판정을 남기는 {@code ReadTurns}·{@code RecordTurnJudgement}. 보는 것도 쓰는 것도 그 턴을 연 사람의 것이다.
 */
public final class TriggerTools {

    public static final String LIST_TRIGGERS = ListTriggersTool.NAME;
    public static final String EDIT_TRIGGER = EditTriggerTool.NAME;
    public static final String READ_TURNS = ReadTurnsTool.NAME;
    public static final String RECORD_TURN_JUDGEMENT = RecordTurnJudgementTool.NAME;

    public static final Set<String> NAMES = Set.of(ListTriggersTool.NAME, EditTriggerTool.NAME, ReadTurnsTool.NAME,
            RecordTurnJudgementTool.NAME);

    private final TriggerService service;
    private final TurnSight sight;
    private final SessionStore store;
    private final Clock clock;

    private final Predicate<String> mergeBlocked;

    TriggerTools(TriggerService service, TurnSight sight, SessionStore store, Predicate<String> mergeBlocked,
                 Clock clock) {
        this.mergeBlocked = mergeBlocked;
        this.service = service;
        this.sight = sight;
        this.store = store;
        this.clock = clock;
    }

    public List<ToolDefinition> definitions() {
        return List.of(ListTriggersTool.definition(), EditTriggerTool.definition(), ReadTurnsTool.definition(),
                RecordTurnJudgementTool.definition());
    }

    /**
     * @param person     그 턴을 연 계정 — null 이면 도구마다 거절한다
     * @param universeId 대화가 선 Universe. 어느 Universe 에도 서지 않았으면 null
     * @param sessionId  그 턴의 대화 — 머지 차단이 켜진 대화가 만들거나 켜는 트리거는 차단을 켠 채다
     * @param zone       그 사람의 시간대 — 내놓는 시각을 이것으로 쓴다
     * @param skills     이 턴이 불러올 수 있는 Skill 의 이름
     */
    public List<ToolHandler> handlers(String person, Long universeId, String sessionId, ToolGate gate, ZoneId zone,
                                      Set<String> skills) {
        return List.of(new ListTriggersTool(service, person, zone),
                new EditTriggerTool(service, person, universeId, gate, zone, skills,
                        () -> mergeBlocked.test(sessionId)),
                new ReadTurnsTool(sight, person, universeId, zone, clock),
                new RecordTurnJudgementTool(sight, store, person));
    }
}
