package com.daquv.quviagent.adapter.codex;

import java.nio.file.Path;
import java.util.Iterator;
import java.util.List;
import java.util.Set;

import com.daquv.quviagent.adapter.WorkflowToken;
import com.daquv.quviagent.relay.RelaySettings;
import com.daquv.quviagent.runtime.subagent.DelegateTool;
import com.daquv.quviagent.runtime.tool.BashTool;
import com.daquv.quviagent.runtime.tool.FetchWebTool;
import com.daquv.quviagent.runtime.tool.SearchWebTool;
import com.daquv.quviagent.support.JsonMappers;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;

/**
 * thread 를 열 때 app-server 에 싣는 설정 덮어쓰기 — Codex 가 만나는 도구를 릴레이 하나로 좁힌다. 설정은 표준입력의 JSON-RPC 로만
 * 가므로 릴레이의 토큰이 인자·환경에 실리지 않는다.
 */
final class CodexConfig {

    /**
     * 끄는 기능 — Codex 자신의 셸·파일 수정·앱·플러그인·서브에이전트·이미지·기억·훅. 이것들은 Codex 가 승인 없이 호스트에서 돌리는 도구라
     * ({@code approvalPolicy: never}) 릴레이 밖으로 나가는 길이고, 끄면 모델이 보는 도구가 릴레이와 MCP 자원 읽기뿐이 된다.
     */
    private static final String[] OFF = {"shell_tool", "unified_exec", "apps", "plugins", "multi_agent", "hooks", "goals",
            "image_generation", "view_image", "computer_use", "browser_use", "browser_use_external", "sleep_tool", "memories"};

    /**
     * 벽 안에서 일하는 Codex 가 끄는 기능 — Codex 의 도구 가운데 셸·파일·서브에이전트·이미지 읽기는 켜 두고(AGH-I30), 앱·플러그인·훅·기억·브라우저·컴퓨터
     * 조작처럼 벽 밖의 계정이나 상태를 부르는 것만 끈다.
     */
    private static final String[] OFF_IN_WALL = {"apps", "plugins", "hooks", "goals", "image_generation", "computer_use",
            "browser_use", "browser_use_external", "sleep_tool", "memories"};

    private CodexConfig() {
    }

    /**
     * 벽 안의 설정 덮어쓰기 — 릴레이 하나와 Codex 자신의 도구. 승인과 샌드박스는 thread 요청이 끈다(바깥 컨테이너가 벽이다).
     *
     * @param token    릴레이의 그 턴 토큰. 아직 모르면 null
     * @param toolsOff 배포나 Group 이 끈 quring 의 도구 이름 — 같은 일을 하는 Codex 의 도구도 끈다
     */
    static ObjectNode inWall(String relayUrl, String token, Set<String> toolsOff) {
        ObjectNode config = JsonMappers.DEFAULT.createObjectNode();
        ObjectNode features = config.putObject("features");
        for (String name : OFF_IN_WALL) {
            features.put(name, false);
        }
        // 기본 모드의 Codex 는 사람에게 묻는 도구를 막아 둔다. 0.179.0 에서 "under development" 인 기능이라 버전을 올릴 때 이름이 남아 있는지 본다.
        features.put("default_mode_request_user_input", true);
        // 셸은 컨테이너가 받은 환경을 그대로 본다 — 이름에 TOKEN·KEY 가 들었다고 빼면 원격 서버의 ssh 가 대화의 값을 잃는다(SBX-I18). 이 환경에
        // 계정의 자격은 없다(AGH-I22).
        ObjectNode shell = config.putObject("shell_environment_policy");
        shell.put("inherit", "all");
        shell.put("ignore_default_excludes", true);
        // Codex 는 작업 계획 도구를 꺼 둔 채로 온다. 릴레이는 계획을 Codex 자신의 일로 보고 내지 않으므로(AGH-I31) 켜야 계획이 선다.
        config.putObject("tools").putObject("update_plan").put("enabled", true);
        turnOff(config, features, toolsOff);
        if (token != null) {
            relay(config, relayUrl, token);
        }
        return config;
    }

    // quring 의 도구 이름 → 같은 일을 하는 Codex 의 도구를 끄는 설정. 이 표에 없는 이름은 Codex 에 없는 도구다.
    private static void turnOff(ObjectNode config, ObjectNode features, Set<String> toolsOff) {
        // Codex 는 찾기와 주소 열기를 한 도구로 한다 — 주소 열기만 끌 수 없어 검색도 함께 꺼진다.
        if (toolsOff.contains(SearchWebTool.NAME) || toolsOff.contains(FetchWebTool.NAME)) {
            config.put("web_search", "disabled");
        }
        if (toolsOff.contains(BashTool.NAME)) {
            features.put("shell_tool", false);
            features.put("unified_exec", false);
        }
        if (toolsOff.contains(WorkflowToken.VIEW)) {
            features.put("view_image", false);
        }
        if (toolsOff.contains(DelegateTool.NAME)) {
            // 새 모델은 서브에이전트 방식을 모델이 정해 features.multi_agent 를 보지 않는다(0.179.0, 실행으로 확인). agents.enabled 가 어느
            // 방식이든 끄지만, multi_agent_v2 를 켠 설정에는 진다. 끈 채로 돈 thread 에는 다시 켜도 돌아오지 않는다.
            config.putObject("agents").put("enabled", false);
            features.put("multi_agent_v2", false);
        }
    }

    /**
     * @param token 릴레이의 그 턴 토큰. 아직 모르면 null — 릴레이를 싣지 않는다(자격 없이 붙으면 릴레이가 거절하는 연결만 생긴다)
     */
    static ObjectNode relayOnly(String relayUrl, String token) {
        ObjectNode config = JsonMappers.DEFAULT.createObjectNode();
        ObjectNode features = config.putObject("features");
        for (String name : OFF) {
            features.put(name, false);
        }
        config.put("web_search", "disabled");
        if (token != null) {
            relay(config, relayUrl, token);
        }
        return config;
    }

    /**
     * Codex 의 설정에 등록된 MCP 서버를 끈다 — thread 의 설정은 계정의 {@code config.toml} 을 갈음하지 않고 그 위에 얹히므로, 이름을 대어 끄지
     * 않은 서버는 릴레이 곁에 함께 붙는다(QLK-I6).
     *
     * @param registered {@code config/read} 가 말한 {@code mcp_servers}. 여기 없는 이름을 끄면 Codex 가 thread 를 열지 않는다
     */
    static void turnOffRegistered(ObjectNode config, JsonNode registered) {
        for (Iterator<String> names = registered.fieldNames(); names.hasNext(); ) {
            String name = names.next();
            ObjectNode servers = config.withObject("/mcp_servers");
            if (!servers.has(name)) {
                servers.putObject(name).put("enabled", false);
            }
        }
    }

    /**
     * 작업 디렉토리를 처음부터 믿는 프로젝트로 두는 app-server 의 인자. thread 를 여는 요청은 작업 디렉토리를 스스로 믿는 것으로 적고 그 안의
     * {@code .codex/config.toml} 을 읽는다(0.179.0, 실행으로 확인) — 미리 믿어 두지 않으면 {@code config/read} 가 말하지 않은 서버가 그때 붙는다.
     */
    static List<String> trusting(Path workDir) {
        return List.of("-c", "projects={" + JsonMappers.DEFAULT.getNodeFactory().textNode(workDir.toString())
                + "={trust_level=\"trusted\"}}");
    }

    // 호출은 사람이 확인 카드에 답할 때까지 열려 있고 끝내는 쪽은 릴레이다. Codex 의 기본 한도(5분)가 먼저 끊으면, 늦게 승인한 쓰기는 되는데
    // 모델은 실패로 알고 다시 쓴다. 그래서 토큰이 살 수 있는 만큼 기다리게 한다.
    private static void relay(ObjectNode config, String relayUrl, String token) {
        ObjectNode relay = config.putObject("mcp_servers").putObject(CodexItems.RELAY);
        relay.put("url", relayUrl);
        relay.put("tool_timeout_sec", RelaySettings.DEFAULT.tokenLifetime().toSeconds());
        relay.putObject("http_headers").put("Authorization", "Bearer " + token);
    }
}
