package com.daquv.quviagent.mcp;

import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;

/**
 * 사람이 자기 것으로 등록한 서버({@link PersonalServers}) 하나 — 관리자가 보지 않은 서버라, 이 제품이 도구를 다르게 다루게 하는 표시(화면·자리·
 * 미리보기·스스로 묻는다는 말·Decoding Rule)는 버리고 도구·Skill·글만 받는다. 도구와 Skill 은 늘 서버의 이름 아래 선다.
 */
final class PersonalServerClient implements McpClient {

    // 공급자들이 받는 도구 이름. 하나라도 벗어나면 그 턴의 모든 도구가 거절된다.
    private static final Pattern TOOL_NAME = Pattern.compile("[a-zA-Z0-9_-]{1,64}");
    private static final int INSTRUCTIONS_MAX = 8_000;
    private static final String SCREEN_SCHEME = "ui://";

    private final String server;
    private final McpClient inner;

    PersonalServerClient(String server, McpClient inner) {
        this.server = server;
        this.inner = inner;
    }

    @Override
    public List<McpToolSpec> listTools() {
        return inner.listTools().stream().filter(McpToolSpec::visibleToModel)
                .filter(s -> TOOL_NAME.matcher(server + McpServerSet.SEPARATOR + s.name()).matches())
                .map(s -> new McpToolSpec(s.name(), s.description(), s.inputSchema(), null, s.readOnly(), s.outputSchema(),
                        null, null, s.openWorld(), true, false, null))
                .toList();
    }

    @Override
    public McpCallResult call(String toolName, Map<String, Object> arguments, McpAnswer answer) {
        McpCallResult result = inner.call(toolName, arguments, answer);
        if (result instanceof McpCallResult.Done done) {
            return new McpCallResult.Done(done.text(), done.structured(), done.links().stream()
                    .filter(l -> !l.uri().startsWith(SCREEN_SCHEME)).toList(), done.images(), done.content());
        }
        McpCallResult.InputRequired ask = (McpCallResult.InputRequired) result;
        Elicitation asked = ask.elicitation();
        return new McpCallResult.InputRequired(ask.inputKey(),
                new Elicitation(asked.mode(), asked.message(), asked.requestedSchema(), null, null, null, asked.card()), ask.requestState());
    }

    // ttl 을 싣지 않는다 — 짧은 값 하나가 묶음 전체의 다시 읽기를 정한다.
    @Override
    public McpContext readContext() {
        McpContext context = inner.readContext();
        String text = context.instructions();
        return new McpContext(text.length() > INSTRUCTIONS_MAX ? text.substring(0, INSTRUCTIONS_MAX) : text,
                context.skills().stream().map(s -> new McpSkill(server + McpServerSet.SEPARATOR + s.name(), s.description(), s.uri()))
                        .toList(), 0, null, context.serverName());
    }

    @Override
    public String readSkill(String uri) {
        return inner.readSkill(uri);
    }

    @Override
    public Resource readResource(String uri) {
        return inner.readResource(uri);
    }

    @Override
    public String serverName() {
        return inner.serverName();
    }

    @Override
    public void close() {
        inner.close();
    }
}
