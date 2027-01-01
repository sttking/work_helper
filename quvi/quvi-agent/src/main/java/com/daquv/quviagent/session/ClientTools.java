package com.daquv.quviagent.session;

import java.time.ZoneId;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.function.BiFunction;
import java.util.function.Function;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import com.daquv.quviagent.account.Account;
import com.daquv.quviagent.adapter.SessionTools;
import com.daquv.quviagent.adapter.Workspace;
import com.daquv.quviagent.areas.AreaTools;
import com.daquv.quviagent.areas.SettingBundle;
import com.daquv.quviagent.ops.GetDesktopAppLogTool;
import com.daquv.quviagent.ops.OperationTools;
import com.daquv.quviagent.relay.BuiltinTools;
import com.daquv.quviagent.relay.ClientConfirmation;
import com.daquv.quviagent.relay.Relay;
import com.daquv.quviagent.relay.ToolGate;
import com.daquv.quviagent.relay.ToolRules;
import com.daquv.quviagent.runtime.loop.WorkflowControl;
import com.daquv.quviagent.runtime.tool.audit.ReadAgentAuditLogTool;
import com.daquv.quviagent.runtime.tool.context.AddContextTool;
import com.daquv.quviagent.runtime.tool.context.DeleteContextTool;
import com.daquv.quviagent.runtime.tool.context.GetContextTool;
import com.daquv.quviagent.trigger.TriggerTools;

/**
 * 다른 MCP 클라이언트에 내는 quring 자신의 도구 — 대화에 서는 것과 같은 도구를 대화 없이 세운다. 같은 역할·같은 Group 으로 판정하고 같은
 * 서비스로 쓴다.
 *
 * <p>불변식: 내는 것은 {@link #NAMES} 뿐이다. 대화에 새 도구가 늘어도 여기 적기 전에는 나가지 않는다. 작업 공간·셸·Canvas 가 있어야 하는 것과,
 * 카드 없이 쓰는 것은 적지 않는다.
 */
public final class ClientTools {

    /** 아무것도 바꾸지 않는 것. */
    public static final Set<String> READS = Stream.concat(
            Stream.of(SettingBundle.values()).map(SettingBundle::readTool),
            Stream.concat(OperationTools.NAMES.stream(), Stream.of(GetContextTool.NAME, TriggerTools.LIST_TRIGGERS,
                    TriggerTools.READ_TURNS, ReadAgentAuditLogTool.NAME, GetDesktopAppLogTool.NAME, ClientSessionTools.READ)))
            .collect(Collectors.toUnmodifiableSet());

    /** 사람의 확인을 지나 쓰는 것. */
    static final Set<String> WRITES = Stream.concat(Stream.of(SettingBundle.values()).map(SettingBundle::editTool),
            Stream.of(AddContextTool.NAME, DeleteContextTool.NAME, TriggerTools.EDIT_TRIGGER, ClientSessionTools.EDIT))
            .collect(Collectors.toUnmodifiableSet());

    public static final Set<String> NAMES = Stream.concat(READS.stream(), WRITES.stream())
            .collect(Collectors.toUnmodifiableSet());

    private final RelayTools.Services services;
    private final Relay relay;
    private final OrchestratorInstructions instructions;
    private final BiFunction<String, Long, ToolRules> toolRules;
    private final Function<String, ZoneId> zoneOf;
    private final Sessions sessions;

    /** 부른 사람과 client 의 대화 도구를 짓는 곳. */
    @FunctionalInterface
    interface Sessions {

        SessionTools.Offer of(String person, String personName, String client, ZoneId zone);
    }

    ClientTools(RelayTools.Services services, Relay relay, OrchestratorInstructions instructions,
                BiFunction<String, Long, ToolRules> toolRules, Function<String, ZoneId> zoneOf, Sessions sessions) {
        this.sessions = sessions;
        this.services = services;
        this.relay = relay;
        this.instructions = instructions;
        this.toolRules = toolRules;
        this.zoneOf = zoneOf;
    }

    /**
     * 호출 하나에 설 도구.
     *
     * @param client 부른 MCP client 의 id
     * @param tool   부를 도구. 목록만 읽으면 null
     */
    public BuiltinTools of(Account account, String client, String tool, ClientConfirmation confirmation) {
        String person = account.userId();
        Long universe = account.universeId();
        ZoneId zone = zoneOf.apply(person);
        ToolRules rules = toolRules.apply(person, universe);
        // 여기서는 호출 하나에 카드 하나만 선다(AGH-I41) — 쓰는 도구는 늘 제 카드로 묻고, Group 이 먼저 묻게 한 읽기는 게이트가 묻는다.
        ToolGate gate = relay.forClient(person, confirmation, rules.notAsking(WRITES));
        WorkflowControl control = new WorkflowControl("mcp-" + UUID.randomUUID(), event -> { });
        return new RelayTools(services, person, universe, zone, gate, () -> control, Workspace.none(), null,
                name -> !NAMES.contains(name) || rules.turnsOff(name), rules::turnsOff,
                sessions.of(person, account.name(), client, zone),
                // 이 사람의 skill 은 트리거가 가리킬 이름을 따질 때만 읽는다.
                products -> TriggerTools.EDIT_TRIGGER.equals(tool) ? instructions.build(person, universe, zone, null, gate,
                        control, Workspace.none(), null, products) : OrchestratorInstructions.Built.EMPTY,
                List::of, () -> { });
    }
}
