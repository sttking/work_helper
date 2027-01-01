package com.daquv.quvi.service.toolpolicy;

import com.daquv.quvi.agent.common.tool.NodeToolHandlers;
import com.daquv.quvi.agent.common.tool.ToolDispatcher;
import com.daquv.quvi.service.tool.ToolName;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.exception.ExceptionMessage;
import com.daquv.quvi.service.mcp.server.McpDataEndpointCatalog;
import com.daquv.quvi.service.mcp.server.McpDataPlaneService;
import com.daquv.quvi.service.mcp.server.McpScreenToolCatalog;
import com.daquv.quvi.service.mcp.server.McpServer;
import com.daquv.quvi.service.mcp.server.McpAuditLogCatalog;
import com.daquv.quvi.service.mcp.server.McpEvalCatalog;
import com.daquv.quvi.service.mcp.server.McpStarterQuestionCatalog;
import com.daquv.quvi.service.mcp.server.McpSurface;
import com.daquv.quvi.entity.LayerVersionStatus;
import com.daquv.quvi.entity.McpAuthMode;
import com.daquv.quvi.entity.McpTransport;
import com.daquv.quvi.entity.NodeType;
import com.daquv.quvi.entity.PromptStatus;
import com.daquv.quvi.entity.RemoteMcpServer;
import com.daquv.quvi.repository.LayerVersionRepository;
import com.daquv.quvi.repository.McpUserGrantRepository;
import com.daquv.quvi.repository.RemoteMcpServerRepository;
import com.daquv.quvi.repository.ToolMainRepository;
import com.daquv.quvi.service.TextStoreService;
import com.daquv.quvi.service.mcp.McpToolRegistry;
import com.daquv.quvi.service.agent.MainWiring;
import com.daquv.quvi.service.scheduler.OwnThreadTick;
import jakarta.annotation.PreDestroy;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.Set;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.LongSupplier;
import java.util.function.Predicate;

/**
 * MCP Gateway 화면이 읽는 것 — tool 목록에 Tool Policy 를 붙인 것, MCP Server 마다의 신원 연결.
 *
 * <p>tool 목록은 정의가 아니라 지금 보이는 것이다: quvi 자체 tool(main·열린 Branch 어디에든 살아 있는 것)과 MCP Server 에서
 * 발견된 tool, 그리고 정책만 남은 이름(그 tool 이 사라졌어도 정책은 남는다 — 다시 나타나면 그대로 걸린다).
 */
@Service
@RequiredArgsConstructor
public class McpGatewayService {

    private final ToolPolicyService toolPolicyService;
    private final ToolMainRepository toolMainRepository;
    private final LayerVersionRepository layerVersionRepository;
    private final McpToolRegistry mcpToolRegistry;
    private final RemoteMcpServerRepository remoteMcpServerRepository;
    private final McpUserGrantRepository mcpUserGrantRepository;
    private final MainWiring quviBotMainWiring;

    // MCP 서버를 연 배포에만 그 서버가 더 내는 도구의 줄이 선다.
    @Value("${" + McpServer.PROPERTY_ENABLED + ":false}")
    private boolean mcpServerEnabled;

    // 지금 main commit 과 열린 Branch — 지난 main commit·닫힌 Branch·Eval Run 사본은 고칠 수도 배선될 수도 없는데 행의 대부분이라 뺀다.
    private static final List<LayerVersionStatus> OPEN_VERSION_STATUSES =
            List.of(LayerVersionStatus.ACTIVE, LayerVersionStatus.PR_OPEN);

    // quvi 자체 tool 이름과 agent 배선은 version 을 가로질러 읽어야 해서, DB cache 가 식으면 그 읽기만으로 목록이 수십 초
    // 늦는다. 둘은 정책과 달리 드물게 바뀌므로 지어 둔 것을 곧바로 내고, 이만큼 지났으면 뒤에서 다시 지어 다음 읽기에 싣는다 —
    // 바뀐 tool·배선은 한 읽기 늦게 보인다. 정책 문서는 늘 새로 읽는다.
    static final long CATALOG_FRESH_MILLIS = 30_000;

    private record Catalog(Set<String> quviToolNames, Predicate<String> onAgentNode, long startedAt) {}

    private final AtomicReference<Catalog> catalog = new AtomicReference<>();
    private final OwnThreadTick catalogRebuild = new OwnThreadTick("mcp-gateway-catalog");

    // 테스트가 신선한 동안을 기다리지 않고 시계를 앞당기는 자리.
    LongSupplier clock = System::currentTimeMillis;

    /**
     * @param source    quvi 자체면 null, MCP tool 이면 그 서버의 alias. 정책만 남은 이름이면 {@code known} 이 거짓
     * @param exposable 운영자가 그 표면에서 내고 숨길 수 있는 줄인가 — quvi-data 가 MCP 표면에 내는 tool 이다
     * @param unwired   운영자 표면의 줄인데 어느 Universe 의 main agent 도 싣지 않는다 — 숨기지 않아도 아무에게도 나가지 않는다
     * @param inheritedFrom 표면 줄이면 그 tool 의 이름 — {@code policy} 가 없을 때 표면의 판정은 이 이름의 정책을 따른다
     *                      ({@link ToolPolicyService#forSurface}). 표면 줄이 아니면 null
     * @param inherited     {@code inheritedFrom} 의 정책. 그것도 없으면 null — 그때 비로소 기본값을 따른다
     */
    public record ToolRow(String name, String source, boolean known, boolean operation,
                          ToolPolicyService.Policy policy, boolean exposable, boolean unwired,
                          String inheritedFrom, ToolPolicyService.Policy inherited) {}

    public record ToolPolicies(boolean defaultAllow, List<ToolRow> tools) {}

    public record ServerIdentity(Long id, String alias, McpAuthMode authMode, boolean enabled, String oauthIssuer,
                                 long grantCount) {}

    @Transactional(readOnly = true)
    public ToolPolicies toolPolicies() {
        return withTools(toolPolicyService.read());
    }

    /** {@code source} 가 Alias 인 MCP Server 가 등록한 줄만. 정책만 남은 이름과 quvi 자체 tool 은 싣지 않는다. */
    @Transactional(readOnly = true)
    public ToolPolicies toolPolicies(String source) {
        ToolPolicyService.Document doc = toolPolicyService.read();
        // 전체 목록을 지어 거르지 않는다 — 그 목록은 quvi 자체 tool 과 표면 줄까지 읽느라 무겁고, 이 서버의 줄은 레지스트리에만 있다.
        // MCP tool 이름은 Alias 와 "__" 로 이어져 quvi 자체 tool 이름과 겹치지 않는다.
        Map<String, ToolRow> rows = new TreeMap<>(String.CASE_INSENSITIVE_ORDER);
        mcpToolRegistry.all().forEach((name, entry) -> {
            if (source.equals(entry.server().getAlias())) {
                rows.putIfAbsent(name, row(name, source, true, doc));
            }
        });
        return new ToolPolicies(doc.defaultAllow(), new ArrayList<>(rows.values()));
    }

    public ToolPolicies setDefaultAllow(boolean defaultAllow) {
        return withTools(toolPolicyService.setDefaultAllow(defaultAllow));
    }

    public ToolPolicies put(String tool, ToolPolicyService.Policy policy) {
        if (policy.hidden() && !isSurfaceTool(tool)) {
            throw new BusinessException(ExceptionMessage.INVALID_INPUT,
                    "표면에서 숨길 수 있는 것은 quvi 가 MCP 표면에 내는 tool 뿐입니다: " + tool);
        }
        // 화면 줄의 표기는 저장된 키와 대소문자만 다를 수 있다 — 같은 정책을 고치는 것이니 저장된 키에 쓴다. 그 이름으로 쓰면
        // 대소문자만 다른 정책으로 거절되는데, 저장된 키는 제 줄이 없어 고칠 길이 없다.
        return withTools(toolPolicyService.put(storedKey(tool), policy));
    }

    private String storedKey(String tool) {
        Map<String, ToolPolicyService.Policy> stored = toolPolicyService.read().tools();
        if (tool == null || stored.containsKey(tool)) {
            return tool;
        }
        List<String> matches = stored.keySet().stream().filter(k -> k.equalsIgnoreCase(tool)).toList();
        return matches.size() == 1 ? matches.get(0) : tool;
    }

    public ToolPolicies remove(String tool) {
        // 화면 줄의 표기는 저장된 키와 대소문자만 다를 수 있다 — 정책이 없는 이름의 삭제를 성공으로 돌려주지 않는다.
        if (toolPolicyService.read().policyOf(tool) == null) {
            throw new BusinessException(ExceptionMessage.NOT_FOUND, "삭제할 Tool Policy 가 없습니다: " + tool);
        }
        return withTools(toolPolicyService.remove(tool));
    }

    private boolean isSurfaceTool(String policyName) {
        if (policyName == null) {
            return false;
        }
        for (McpSurface surface : McpSurface.PATHS) {
            String prefix = surface.getServerName() + ToolPolicyService.SURFACE_SEPARATOR;
            if (policyName.regionMatches(true, 0, prefix, 0, prefix.length())) {
                String tool = policyName.substring(prefix.length());
                return surfaceCatalog(surface).stream().anyMatch(t -> t.equalsIgnoreCase(tool));
            }
        }
        return false;
    }

    @Transactional(readOnly = true)
    public List<ServerIdentity> identity() {
        // Webhook 은 대화의 tool 을 내지 않아 신원 연결이 없다.
        return remoteMcpServerRepository.findAll().stream()
                .filter(s -> s.getTransport() != McpTransport.WEBHOOK)
                .sorted(Comparator.comparing(RemoteMcpServer::getId))
                .map(s -> new ServerIdentity(s.getId(), s.getAlias(), s.getAuthMode(), s.isEnabled(), s.getOauthIssuer(),
                        mcpUserGrantRepository.countByMcpServerId(s.getId())))
                .toList();
    }

    // 배포 직후 첫 화면이 식은 DB 를 기다리지 않게 미리 짓는다.
    @EventListener(ApplicationReadyEvent.class)
    void warmCatalog() {
        catalogRebuild.submit(this::buildCatalog);
    }

    @PreDestroy
    void shutdown() {
        catalogRebuild.close();
    }

    // 다음 읽기가 호출자의 transaction 안에서 새로 짓는다 — 그 transaction 이 쓴 행까지 보여야 하는 테스트의 자리.
    void forgetCatalog() {
        catalog.set(null);
    }

    private Catalog catalog() {
        Catalog current = catalog.get();
        if (current == null) {
            return buildCatalog();
        }
        if (clock.getAsLong() - current.startedAt() > CATALOG_FRESH_MILLIS) {
            catalogRebuild.submit(this::buildCatalog);
        }
        return current;
    }

    private Catalog buildCatalog() {
        long startedAt = clock.getAsLong();
        Catalog built = new Catalog(quviToolNames(), quviBotMainWiring.carriedOnAnyMain(), startedAt);
        // 늦게 끝난 앞의 짓기가 그 뒤에 시작한 짓기의 결과를 덮지 않게 시작 시각으로 가린다.
        catalog.accumulateAndGet(built, (cur, next) -> cur == null || next.startedAt() >= cur.startedAt() ? next : cur);
        return built;
    }

    private ToolPolicies withTools(ToolPolicyService.Document doc) {
        Catalog known = catalog();
        Map<String, ToolRow> rows = new TreeMap<>(String.CASE_INSENSITIVE_ORDER);
        for (String name : known.quviToolNames()) {
            rows.putIfAbsent(name, row(name, null, true, doc));
        }
        mcpToolRegistry.all().forEach((name, entry) ->
                rows.putIfAbsent(name, row(name, entry.server().getAlias(), true, doc)));
        // quvi-data 가 MCP 로 밖에 내는 tool — 표면마다 따로 정책을 걸 자리다. 걸지 않으면 tool 이름의 정책을 따른다.
        // 운영자 표면은 그 사람의 agent 가 받는 것만 낸다 — 줄은 배선과 상관없이 서야 미리 숨길 수 있지만, 아무 agent 도
        // 싣지 않는 줄을 그대로 "내는 중" 으로 그리면 배선이 빠진 배포가 운영자에게 보이지 않는다.
        Predicate<String> onAgentNode = known.onAgentNode();
        for (McpSurface surface : McpSurface.PATHS) {
            String server = surface.getServerName();
            for (String tool : surfaceCatalog(surface)) {
                String name = server + ToolPolicyService.SURFACE_SEPARATOR + tool;
                boolean unwired = switch (surface) {
                    // Eval 도구는 agent 배선이 아니라 MCP 서버가 내는 것이다 — 줄이 섰으면 낸다.
                    case BOT -> !onAgentNode.test(tool) && !McpEvalCatalog.names().contains(tool);
                    case DATA -> false;
                    case ONE -> throw onePolicyRows();
                };
                rows.putIfAbsent(name, new ToolRow(name, "MCP " + server, true, !isRead(surface, tool),
                        doc.policyOf(name), true, unwired, tool, doc.policyOf(tool)));
            }
        }
        doc.tools().keySet().forEach(name -> rows.putIfAbsent(name, row(name, null, false, doc)));
        return new ToolPolicies(doc.defaultAllow(), new ArrayList<>(rows.values()));
    }

    // BOT 은 agent 에 배선될 수 있는 도구 전부다 — 이 표면만 좁히는 목록을 코드에 두지 않는다(MSF-C2). 어느 Universe 의
    // agent 에 무엇을 배선했는지와 상관없이 줄이 서야, 배선으로 더한 도구와 외부 MCP 서버의 도구도 숨길 수 있다.
    // quvi-data 의 도구 전부로 재면 안 된다 — Orchestrator 의 것처럼 이 표면이 결코 내지 않는 이름이 "보임" 으로 서고 숨김을 받는다.
    // McpServerToolService#offers 와 같은 집합이다(MCP 서버를 연 배포는 Eval 도구 서비스의 offers 도).
    private Collection<String> surfaceCatalog(McpSurface surface) {
        return switch (surface) {
            case BOT -> {
                Set<String> names = new TreeSet<>(String.CASE_INSENSITIVE_ORDER);
                NodeToolHandlers.of(NodeType.QUVI_BOT).stream().map(ToolName::wire).forEach(names::add);
                names.addAll(mcpToolRegistry.all().keySet());
                if (mcpServerEnabled) {
                    names.addAll(McpEvalCatalog.names());
                }
                yield names;
            }
            case DATA -> {
                Set<String> names = new TreeSet<>(String.CASE_INSENSITIVE_ORDER);
                names.addAll(McpDataPlaneService.catalog());
                // 정책 줄이 따로 없는 도구 — CallDataEndpoint 의 정책을 따르므로 줄을 세우면 걸어도 듣지 않는 줄이 된다.
                names.removeIf(name -> !McpDataEndpointCatalog.policyToolOf(name).equals(name));
                if (mcpServerEnabled) {
                    names.addAll(McpAuditLogCatalog.names());
                    names.addAll(McpStarterQuestionCatalog.names());
                    names.addAll(McpScreenToolCatalog.names());
                }
                yield names;
            }
            case ONE -> throw onePolicyRows();
        };
    }

    // 문 하나는 정책 줄을 따로 두지 않는다 — 그 문의 도구는 저마다 자기 반쪽(BOT·DATA)의 줄을 따른다.
    private static IllegalArgumentException onePolicyRows() {
        return new IllegalArgumentException("ONE has no Tool Policy rows of its own — each tool follows its half's");
    }

    // 열린 version 의 id 를 먼저 받아 그 version 의 tool 행만 읽는다 — tool 행과 version 을 한 질의로 이으면 DB 가 tool 행
    // 전부(version 마다 본문째 쌓인 사본)를 훑는 계획을 고를 수 있어, 사본이 쌓이는 만큼 목록이 느려진다.
    private Set<String> quviToolNames() {
        List<Long> open = layerVersionRepository.findVersionIdsByStatusIn(OPEN_VERSION_STATUSES);
        Set<String> names = new TreeSet<>();
        for (int i = 0; i < open.size(); i += TextStoreService.IN_CHUNK) {
            names.addAll(toolMainRepository.findToolNamesByVersionIdInAndStatus(
                    open.subList(i, Math.min(i + TextStoreService.IN_CHUNK, open.size())), PromptStatus.ACTIVE));
        }
        return names;
    }

    private static boolean isRead(McpSurface surface, String tool) {
        return switch (surface) {
            case BOT -> ToolDispatcher.isReadOnly(tool);
            case DATA -> McpDataPlaneService.isRead(tool);
            case ONE -> throw onePolicyRows();
        };
    }

    private static ToolRow row(String name, String source, boolean known, ToolPolicyService.Document doc) {
        return new ToolRow(name, source, known, !ToolDispatcher.isReadOnly(name), doc.policyOf(name), false, false,
                null, null);
    }
}
