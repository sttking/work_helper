package com.daquv.quvi.service.mcp;

import com.daquv.quvi.dto.connectivity.ConnectivityTestResult;
import com.daquv.quvi.entity.RemoteMcpServer;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.util.List;
import java.util.stream.Collectors;

/**
 * MCP Server 연결 테스트 — 설정 화면 "Test connection"({@code /mcp}) 용. 서버에 붙어
 * {@code tools/list} 를 한 번 돌려 도달·인증 여부를 확인하고 {@link ConnectivityTestResult} 로 돌려준다.
 *
 * <p>{@code ⟳ Refresh tools}(discovery)와 <b>목적이 다르다</b>: refresh 는 레지스트리를 실제로 갱신하는
 * 운영 동작이고, 이쪽은 아무것도 바꾸지 않는 진단이다(레지스트리·node 캐시 미변경). 결과 형식도
 * DB/LLM 테스트와 같은 {@link ConnectivityTestResult} 다.
 *
 * <p>저장 전 값도 시험할 수 있다({@link #test(RemoteMcpServer)}). 한때 저장된 서버만 가능했는데,
 * session 캐시가 {@code server.getId()} 키라 편집분을 그 키로 태우면 저장된 session 을 재사용하거나
 * 편집분 session 이 실제 호출에 남았기 때문이다. 그 위험은 캐시를 우회하는 대신 <b>이 호출만 쓰는
 * 합성 키로 격리</b>해 없앴다({@code McpToolClient#probeTools}).
 *
 * <p>이 시험에는 <b>OAuth 자격이 관여하지 않는다.</b> {@code initialize}/{@code tools/list} 는
 * 무신원 호출이라 credential provider 가 Authorization 헤더를 붙이지 않는다 — 그래서 저장 전
 * 시험에 client secret 을 끌어올 일도 없다(db·file 소스가 저장된 비밀을 병합하는 것과 갈리는 지점).
 * 이 시험이 답하는 것은 "이 좌표에 닿고 도구 목록을 주는가" 다.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class McpConnectivityTester {

    private final McpToolClient mcpToolClient;

    /**
     * @param server 저장된 서버이거나 아직 저장 안 된 편집값. {@code id} 가 null 이어도 된다
     */
    public ConnectivityTestResult test(RemoteMcpServer server) {
        long start = System.nanoTime();
        if (server == null) {
            return ConnectivityTestResult.fail("시험할 MCP Server 가 없습니다.", 0);
        }
        try {
            // 저장된 것이든 편집 중인 것이든 같은 경로로 간다 — 캐시를 안 타는 probe 라
            // 저장된 서버를 시험해도 그 서버의 session 을 건드리지 않는다.
            List<McpToolSpec> specs = mcpToolClient.probeTools(server);
            log.info("✅ MCP 연결 테스트 성공 - alias: {}, 도구 {}개", server.getAlias(), specs.size());
            String found = "도구 " + specs.size() + "개 확인";
            // 저장 전에 알려야 한다 — 저장한 뒤의 발견은 규칙을 어긴 도구를 말없이 싣지 않는다.
            List<McpToolRegistry.Skipped> skipped = server.getAlias() == null ? List.of() : specs.stream()
                    .flatMap(spec -> McpToolRegistry.checkName(server.getAlias(), spec.name()).stream())
                    .toList();
            if (skipped.isEmpty()) {
                return ConnectivityTestResult.ok(found, ConnectivityTestResult.elapsedMs(start));
            }
            return ConnectivityTestResult.okWithWarning(found, unusable(skipped), ConnectivityTestResult.elapsedMs(start));
        } catch (Exception e) {
            log.info("MCP 연결 테스트 실패 (alias={}): {}", server.getAlias(), e.toString());
            return ConnectivityTestResult.error(e, ConnectivityTestResult.elapsedMs(start));
        }
    }

    static String unusable(List<McpToolRegistry.Skipped> skipped) {
        String each = skipped.stream().map(McpConnectivityTester::why).collect(Collectors.joining(", "));
        return skipped.size() + "개는 node 에서 쓸 수 없습니다 — " + each;
    }

    private static String why(McpToolRegistry.Skipped s) {
        return s.tool() + "(" + switch (s.reason()) {
            case ALIAS_CHARACTERS -> "Alias 에 쓸 수 없는 글자 — Alias 를 영문·숫자·_·- 로 고치면 쓸 수 있음";
            case NAME_CHARACTERS -> "이름에 쓸 수 없는 글자 — 원격 서버가 정한 이름이라 여기서 못 고침";
            case TOO_LONG -> s.aliasFits() > 0
                    ? "Alias 와 합쳐 64자 초과 — Alias 를 " + s.aliasFits() + "자 이하로 줄이면 쓸 수 있음"
                    : "이름만으로 64자 초과 — 원격 서버가 정한 이름이라 여기서 못 고침";
        } + ")";
    }
}
