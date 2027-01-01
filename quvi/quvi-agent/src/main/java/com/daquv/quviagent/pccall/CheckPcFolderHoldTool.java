package com.daquv.quviagent.pccall;

import java.util.List;
import java.util.Map;
import java.util.function.Supplier;

import com.daquv.quviagent.llm.dto.ToolDefinition;
import com.daquv.quviagent.nativeapp.NativeLinks;
import com.daquv.quviagent.runtime.loop.WorkflowControl;
import com.daquv.quviagent.runtime.tool.ToolHandler;
import com.daquv.quviagent.runtime.tool.ToolResponse;

/**
 * 그 턴을 연 사람의 PC 에 폴더 차단 점검을 청한다(PCF-C7). 무엇을 할지 정하는 인자가 없다 — 점검의 내용은 앱의 것이고, 사람이 앱의 승인 창에서
 * 정한다. 결과를 기다리지 않는다: 앱의 알림으로 대화에 온다.
 */
public final class CheckPcFolderHoldTool implements ToolHandler {

    public static final String NAME = "CheckPcFolderHold";
    /** 이 점검을 할 줄 아는 앱에만 호출이 보인다. */
    static final String CAPABILITY = "hold-check";

    private final Supplier<PcCalls> calls;
    private final NativeLinks links;
    private final String person;
    private final String sessionId;

    public CheckPcFolderHoldTool(Supplier<PcCalls> calls, NativeLinks links, String person, String sessionId) {
        this.calls = calls;
        this.links = links;
        this.person = person;
        this.sessionId = sessionId;
    }

    public static ToolDefinition definition() {
        return ToolDefinition.builder().name(NAME)
                .description("Checks, on the PC of the person who asked, whether Windows can keep a program out of a folder "
                        + "- what blocking a folder from file access on the PC rests on. The person approves it in their "
                        + "desktop app first, every time. The app then makes a temporary folder of made-up files, tries them "
                        + "from a held program, reports each attempt as blocked or opened, tries saving, restoring and moving "
                        + "some of them and putting them in the PC's recycle bin and back, and deletes what it made. An outcome "
                        + "without `saving`, `moving` or `deleting` comes from an app too old to try that and says nothing of it. No file of "
                        + "the person's is opened or listed, and nothing is turned on. Returns at once; the outcome comes to "
                        + "this conversation later as the desktop app's notice, so end the turn and do not call it again "
                        + "meanwhile. Windows and desktop app 0.5.1 or later only: an older app never shows it and the call "
                        + "expires after ten minutes - see the versions in linkedDevices. Use it only when the person asks for this check")
                .parameters(Map.of("type", "object", "properties", Map.of())).build();
    }

    @Override
    public boolean canHandle(String toolName) {
        return NAME.equals(toolName);
    }

    @Override
    public String execute(WorkflowControl control, String toolCallId, String toolName, Map<String, Object> arguments) {
        if (person == null) {
            return ToolResponse.error(ToolResponse.NOT_AUTHORIZED, NAME + " runs on the PC of the person who asked");
        }
        List<NativeLinks.Device> devices = links.devicesAnywhere(person);
        if (devices.isEmpty()) {
            return ToolResponse.error(ToolResponse.PRECONDITION_NOT_MET,
                    "No desktop app of this person is linked now - ask them to open it and sign in. Nothing was requested");
        }
        String id;
        try {
            id = calls.get().create(new PcCalls.NewCall(sessionId, person, "pc", PcCalls.PC_HOLD_CHECK, "pc", null, false, null,
                    List.of(CAPABILITY)));
        } catch (PcCalls.Refused e) {
            return ToolResponse.error(ToolResponse.PRECONDITION_NOT_MET, e.getMessage());
        }
        return ToolResponse.success(Map.of("callId", id, "status", "waiting for the person's approval in the desktop app",
                "expiresInMinutes", PcCalls.WAIT.toMinutes(),
                "linkedDevices", devices.stream().map(d -> Map.of("device", d.device(), "version", d.version())).toList()));
    }
}
