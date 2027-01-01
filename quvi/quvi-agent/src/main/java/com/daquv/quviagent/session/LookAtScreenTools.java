package com.daquv.quviagent.session;

import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.function.BooleanSupplier;
import java.util.function.Function;
import java.util.function.Predicate;
import java.util.function.Supplier;

import com.daquv.quviagent.adapter.SessionTools;
import com.daquv.quviagent.adapter.ToolChoice;
import com.daquv.quviagent.llm.dto.ToolDefinition;
import com.daquv.quviagent.relay.ToolGate;
import com.daquv.quviagent.runtime.tool.ToolHandler;

/**
 * 사람이 연 턴에 {@code LookAtScreen}·{@code ControlScreen}·{@code StartVoice} 를 낸다 — 다른 {@link SessionService.SessionToolset} 의 것에 더한다. 여러 사람이 읽는 대화에는 내지
 * 않는다: 한 사람의 화면이 모두가 읽는 답에 옮겨진다.
 */
final class LookAtScreenTools implements SessionService.SessionToolset {

    private final SessionService.SessionToolset others;
    private final Predicate<String> shared;
    private final Predicate<String> desktopLinked;
    private final BooleanSupplier namesHidden;
    private final Function<String, SubSessionMessages> messages;

    /**
     * @param shared        사람이 둘 이상인 대화인가 — 대화의 id 로 묻는다
     * @param desktopLinked 그 사람의 데스크톱 앱이 지금 이어져 있는가
     * @param namesHidden   이 배포가 데스크톱 앱의 창에 뜬 PC 의 이름을 에이전트에게 주지 않는가
     * @param messages      그 사람의 언어로 카드에 적을 말
     */
    LookAtScreenTools(SessionService.SessionToolset others, Predicate<String> shared, Predicate<String> desktopLinked,
                      BooleanSupplier namesHidden, Function<String, SubSessionMessages> messages) {
        this.others = others;
        this.shared = shared;
        this.desktopLinked = desktopLinked;
        this.namesHidden = namesHidden;
        this.messages = messages;
    }

    @Override
    public SessionTools.Offer offer(String sessionId, String person, ZoneId zone) {
        SessionTools.Offer rest = others.offer(sessionId, person, zone);
        if (person == null || shared.test(sessionId)) {
            return rest;
        }
        return new SessionTools.Offer() {
            @Override
            public List<ToolDefinition> definitions() {
                List<ToolDefinition> all = new ArrayList<>(rest == null ? List.of() : rest.definitions());
                all.add(LookAtScreenTool.definition());
                all.add(ControlScreenTool.definition());
                all.add(StartVoiceTool.definition());
                return all;
            }

            @Override
            public List<ToolHandler> handlers(Supplier<Set<String>> offered, ToolGate gate) {
                List<ToolHandler> all = new ArrayList<>(rest == null ? List.of() : rest.handlers(offered, gate));
                all.add(new LookAtScreenTool(sessionId, () -> desktopLinked.test(person), namesHidden, LookAtScreenTool.WAIT_MS));
                all.add(new ControlScreenTool(sessionId, () -> desktopLinked.test(person), ControlScreenTool.WAIT_MS));
                all.add(new StartVoiceTool(gate, messages.apply(person), StartVoiceTool.STATE_MS, StartVoiceTool.START_MS));
                return all;
            }

            @Override
            public String instructions() {
                return rest == null ? "" : rest.instructions();
            }

            @Override
            public String preamble() {
                return rest == null ? "" : rest.preamble();
            }
        };
    }

    @Override
    public ToolChoice toolsOnly(String sessionId) {
        return others.toolsOnly(sessionId);
    }
}
