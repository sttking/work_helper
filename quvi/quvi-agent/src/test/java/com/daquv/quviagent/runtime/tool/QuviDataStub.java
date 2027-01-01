package com.daquv.quviagent.runtime.tool;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import com.daquv.quviagent.mcp.McpAnswer;
import com.daquv.quviagent.mcp.McpCallResult;
import com.daquv.quviagent.mcp.McpClient;
import com.daquv.quviagent.mcp.McpClientException;
import com.daquv.quviagent.mcp.McpToolSpec;

/** quvi-data 의 도구 몇 개를 글로 답하는 가짜 — 부른 도구와 인자를 순서대로 적는다. */
final class QuviDataStub implements McpClient {

    /** 도구 하나의 답. 던진 {@link McpClientException} 이 서버의 거절·끊김이 된다. */
    @FunctionalInterface
    interface Answer {
        String to(Map<String, Object> arguments);
    }

    record Call(String tool, Map<String, Object> arguments) {
    }

    final List<Call> calls = new ArrayList<>();
    private final Map<String, Answer> answers = new LinkedHashMap<>();

    QuviDataStub on(String tool, Answer answer) {
        answers.put(tool, answer);
        return this;
    }

    List<Call> callsOf(String tool) {
        return calls.stream().filter(c -> c.tool().equals(tool)).toList();
    }

    /** 서버가 도구 오류로 답한다 — {@code errorCode} 는 없으면 null. */
    static McpClientException toolError(String text, String errorCode) {
        McpClientException e = new McpClientException("tool error: " + text, null, true, text);
        return errorCode == null ? e : e.withErrorCode(errorCode);
    }

    @Override
    public List<McpToolSpec> listTools() {
        return List.of();
    }

    @Override
    public McpCallResult call(String toolName, Map<String, Object> arguments, McpAnswer answer) {
        calls.add(new Call(toolName, arguments));
        Answer on = answers.get(toolName);
        if (on == null) {
            throw toolError("unknown tool " + toolName, null);
        }
        return new McpCallResult.Done(on.to(arguments));
    }
}
