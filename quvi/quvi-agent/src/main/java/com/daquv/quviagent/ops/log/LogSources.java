package com.daquv.quviagent.ops.log;

import java.util.List;

/** 로그 소스 — 이 서버 자신과, 브라우저가 붙는 문(quring-web)이 밀어 준 것. */
public final class LogSources {

    public static final String AGENT = "agent";
    public static final String WEB = "web";

    public static final List<String> ALL = List.of(AGENT, WEB);

    private LogSources() {
    }
}
