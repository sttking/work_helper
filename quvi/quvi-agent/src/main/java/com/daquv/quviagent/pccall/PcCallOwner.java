package com.daquv.quviagent.pccall;

import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.springframework.stereotype.Component;

import com.daquv.quviagent.coordination.AgentInstance;
import com.daquv.quviagent.coordination.RequestOwner;
import com.daquv.quviagent.support.RoutedPath;

import jakarta.servlet.http.HttpServletRequest;

/** 이미 만든 PC call 에 대한 요청은 그 호출을 받은 프로세스가 답한다 — 싣는 파일과 앱의 연결이 거기 있다. */
@Component
class PcCallOwner implements RequestOwner {

    private static final Pattern PATH = Pattern.compile("/(?:relay|remote/calls|api/pc-calls)/([0-9a-f]{32})(?:/.*)?");

    private final PcCalls calls;

    PcCallOwner(PcCalls calls) {
        this.calls = calls;
    }

    @Override
    public Optional<AgentInstance> of(HttpServletRequest request) {
        Matcher m = PATH.matcher(RoutedPath.of(request));
        return m.matches() ? calls.ownerOf(m.group(1)) : Optional.empty();
    }

    // 배포가 막 멈춘 프로세스는 한동안 살아 있는 것으로 보인다. 거절하면 샌드박스의 명령은 이미 실행된 것을 실패로 알고, 에이전트가 다시 실행한다.
    @Override
    public boolean readableAnywhere(HttpServletRequest request) {
        return "GET".equals(request.getMethod()) && RoutedPath.of(request).startsWith("/remote/calls/");
    }
}
