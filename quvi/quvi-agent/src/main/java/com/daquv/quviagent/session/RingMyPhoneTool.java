package com.daquv.quviagent.session;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import com.daquv.quviagent.llm.dto.ToolDefinition;
import com.daquv.quviagent.push.Phones;
import com.daquv.quviagent.runtime.loop.WorkflowControl;
import com.daquv.quviagent.runtime.tool.ToolHandler;
import com.daquv.quviagent.runtime.tool.ToolResponse;

/** 턴의 사람의 휴대폰에 시험 알림을 보낸다. 자기 휴대폰에만 가고 남는 것이 없으므로 확인 카드를 세우지 않는다. */
final class RingMyPhoneTool implements ToolHandler {

    static final String NAME = "RingMyPhone";

    private final Phones phones;
    private final String sessionId;
    private final String person;

    RingMyPhoneTool(Phones phones, String sessionId, String person) {
        this.phones = phones;
        this.sessionId = sessionId;
        this.person = person;
    }

    static ToolDefinition definition() {
        return ToolDefinition.builder()
                .name(NAME)
                .description("Sends a test notification to the phone app of the person you work for, right now: use it only when "
                        + "they ask to try notifications on their phone, or say they do not come. It rings even in quiet hours "
                        + "and while the app is open, and leaves nothing in any conversation. The result says, phone by phone, "
                        + "whether the phone answered that it rang and, when not, why: tell the person that reason. To tell "
                        + "them something, use CallHuman instead")
                .parameters(Map.of("type", "object", "properties", Map.of()))
                .build();
    }

    @Override
    public boolean canHandle(String toolName) {
        return NAME.equals(toolName);
    }

    @Override
    public String execute(WorkflowControl control, String toolCallId, String toolName, Map<String, Object> arguments) {
        List<Phones.Rung> rung = phones.ring(person, Phones.Kind.TEST, "/session/" + sessionId);
        if (rung.isEmpty()) {
            return ToolResponse.error(ToolResponse.PRECONDITION_NOT_MET, "No test was sent: no phone of theirs is registered. "
                    + "A phone registers itself when the phone app, version 0.2.0 or later, is opened and signed in to this "
                    + "server, and drops out when they sign out there or do not open it for 30 days");
        }
        if (rung.stream().noneMatch(Phones.Rung::rang)) {
            return ToolResponse.error(ToolResponse.PRECONDITION_NOT_MET, "The test did not ring. " + described(rung));
        }
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("phones", described(rung));
        result.put("message", "The phone answered that it shows the test. If the person sees or hears nothing, the phone may be "
                + "silent or in do-not-disturb.");
        return ToolResponse.success(result);
    }

    static String described(List<Phones.Rung> rung) {
        return String.join("; ", rung.stream().map(r -> r.phone() + ": " + (r.rang() ? "rang" : r.problem())).toList());
    }
}
