package com.daquv.quvi.service.mcp;

import com.daquv.quvi.dto.tool.ToolDefinition;
import com.daquv.quvi.entity.McpTransport;
import com.daquv.quvi.entity.RemoteMcpServer;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.exception.ExceptionMessage;
import com.daquv.quvi.repository.RemoteMcpServerRepository;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.function.BooleanSupplier;

/**
 * 등록된(enabled) MCP Server에 {@code tools/list} 를 쳐서 {@link McpToolRegistry} 를 채운다.
 *
 * <p>발견 <b>시점</b>은 여기 없다 — {@link McpConnectionManager} 가 연결이 설 때마다 부르고,
 * {@code /mcp} 의 수동 refresh 가 부른다. 이 클래스는 "한 번 발견해서 레지스트리에 반영"만 안다.
 *
 * <p><b>실패는 슬라이스를 지우지 않는다.</b> 서버가 잠깐 죽었다고 도구를 레지스트리에서 빼면 LLM 의
 * 도구 목록에서 조용히 사라져 "봇이 답은 하는데 도구를 안 쓴다"가 된다 — 옛 정의를 남겨두면 호출이
 * 그 자리에서 실패하며 원인을 말한다.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class McpToolDiscoveryService {

    private final RemoteMcpServerRepository remoteMcpServerRepository;
    private final McpToolClient mcpToolClient;
    private final McpToolRegistry registry;

    /** 모든 enabled 서버를 다시 발견. 서버별 실패는 격리된다. */
    public void refresh() {
        List<RemoteMcpServer> servers = connectable(remoteMcpServerRepository.findByEnabledTrue());
        List<Long> ids = new ArrayList<>();
        for (RemoteMcpServer server : servers) {
            ids.add(server.getId());
            try {
                refresh(server);
            } catch (Exception e) {
                log.warn("MCP Server 발견 실패 (격리): alias={}, error={}", server.getAlias(), e.toString());
            }
        }
        // 비활성화·삭제된 서버의 도구를 떨군다. 발견에 실패한 서버는 여기 남아 슬라이스를 유지한다.
        registry.retainServers(ids);
    }

    /** 발견·연결이 붙을 서버 — Webhook 은 tool 이 없고, 그 URL 은 POST 하나를 발송으로 받는다. */
    public static List<RemoteMcpServer> connectable(List<RemoteMcpServer> enabled) {
        return enabled.stream().filter(s -> s.getTransport() != McpTransport.WEBHOOK).toList();
    }

    /**
     * 서버 하나를 발견해 레지스트리 슬라이스를 교체.
     *
     * @return 등록된 도구 수
     * @throws McpToolClient.McpClientException 연결/프로토콜 실패 — 호출자가 backoff 를 판단한다
     * @throws BusinessException 꺼진 서버, 또는 {@code tools/list} 사이에 꺼지거나 지워진 서버 — 남아 있던 그 서버의
     *         도구도 함께 뺀다
     */
    public int refresh(RemoteMcpServer server) {
        // server 는 tools/list 전에 읽은 사본이다 — 그 사이 커밋된 끄기·삭제의 retainServers 가 반영보다 먼저 돌면
        // 반영이 도구를 되살린다. 반영 순간의 저장소 행을 레지스트리 lock 안에서 다시 본다.
        OptionalInt tools = refresh(server, () -> remoteMcpServerRepository.existsByIdAndEnabledTrue(server.getId()));
        if (tools.isEmpty()) {
            registry.removeServer(server.getId());
            throw new BusinessException(ExceptionMessage.INVALID_INPUT,
                    "발견 중에 꺼지거나 삭제된 MCP Server 는 도구를 싣지 않습니다: " + server.getAlias());
        }
        return tools.getAsInt();
    }

    /**
     * {@link #refresh(RemoteMcpServer)} 와 같되, {@code current} 가 레지스트리 반영 순간에 거짓이면 결과를 버리고
     * empty 를 돌려준다. {@code server} 가 옛 사본일 수 있는 호출자(연결 워커)가 쓴다 — 사본의 enabled·alias 는
     * 그 사이의 끄기·삭제·편집을 모른다.
     */
    public OptionalInt refresh(RemoteMcpServer server, BooleanSupplier current) {
        // 승인 전 등록은 꺼진 채다 — 수동 refresh 가 여기로 바로 들어와도 그 서버의 도구가 열리면 안 된다.
        if (!server.isEnabled()) {
            registry.removeServer(server.getId());
            throw new BusinessException(ExceptionMessage.INVALID_INPUT,
                    "꺼진 MCP Server 는 도구를 발견하지 않습니다: " + server.getAlias());
        }
        // Webhook 의 URL 은 tools/list 를 받는 곳이 아니다 — 부르면 그 URL 로 POST 가 한 번 나간다.
        if (server.getTransport() == McpTransport.WEBHOOK) {
            throw new BusinessException(ExceptionMessage.INVALID_INPUT,
                    "Webhook 은 tool 을 찾지 않습니다: " + server.getAlias());
        }
        // 클라이언트도 STDIO 를 거절하지만 그 예외는 업무 오류가 아니라, 수동 refresh 에서는 "알 수 없는 에러"(500)로
        // 바뀐다 — 사람이 읽을 거절은 여기서 세운다.
        if (server.getTransport() == McpTransport.STDIO) {
            throw new BusinessException(ExceptionMessage.INVALID_INPUT,
                    "STDIO transport 는 아직 동작하지 않습니다 — 현재 HTTP 만 지원합니다: " + server.getAlias());
        }
        List<McpToolSpec> specs = mcpToolClient.listTools(server);
        Map<String, McpToolEntry> slice = new LinkedHashMap<>();
        List<McpToolRegistry.Skipped> skipped = new ArrayList<>();
        List<String> overlaps = new ArrayList<>();
        for (McpToolSpec spec : specs) {
            // 실으면 이 도구를 단 node 의 모든 모델 호출이 provider 에서 400 이다.
            Optional<McpToolRegistry.Skipped> broken = McpToolRegistry.checkName(server.getAlias(), spec.name());
            if (broken.isPresent()) {
                skipped.add(broken.get());
                continue;
            }
            String namespaced = McpToolRegistry.namespacedName(server.getAlias(), spec.name());
            // 서버 간 충돌과 같은 규칙 — 한 tools/list 에 같은 이름이 두 번 와도 먼저 온 정의가 남는다.
            if (slice.containsKey(namespaced)) {
                overlaps.add(namespaced);
                continue;
            }
            ToolDefinition def = ToolDefinition.builder()
                    .name(namespaced)
                    .description(spec.description())
                    .parameters(spec.inputSchema())
                    .build();
            slice.put(namespaced, new McpToolEntry(server, spec.name(), def));
        }
        if (!overlaps.isEmpty()) {
            log.warn("MCP 도구 이름 충돌 무시 — 한 서버의 tools/list 에 같은 이름이 거듭 왔다, 먼저 온 정의를 싣는다: alias={}, tools={}",
                    server.getAlias(), overlaps);
        }
        // 폴링 서버는 주기마다 여기를 지난다 — 같은 경고를 매번 찍지 않는다.
        if (!skipped.isEmpty() && !skipped.equals(registry.skippedFor(server.getId()))) {
            log.warn("MCP 도구를 싣지 않음 — LLM 이 받는 tool 이름 규칙(영문·숫자·_·-, 64자)을 어긴다: alias={}, tools={}",
                    server.getAlias(), skipped.stream().map(McpToolRegistry.Skipped::tool).toList());
        }
        int before = registry.countFor(server.getId());
        if (!registry.replaceServerIf(server.getId(), slice, skipped, current)) {
            log.info("MCP 발견 결과 버림 — 그 사이 연결이 교체·중지됐거나 서버가 꺼졌다: alias={}", server.getAlias());
            return OptionalInt.empty();
        }
        // 폴링 서버는 주기마다 여기를 지난다 — 수가 같은 발견까지 info 로 찍으면 heartbeat 가 된다. 수는 같고
        // 정의만 바뀐 경우는 레지스트리의 갱신 로그가 남긴다.
        if (slice.size() != before) {
            log.info("MCP Server 발견 완료: alias={}, tools={} (이전 {})", server.getAlias(), slice.size(), before);
        } else {
            log.debug("MCP Server 발견 완료: alias={}, tools={} (변화 없음)", server.getAlias(), slice.size());
        }
        return OptionalInt.of(slice.size());
    }
}
