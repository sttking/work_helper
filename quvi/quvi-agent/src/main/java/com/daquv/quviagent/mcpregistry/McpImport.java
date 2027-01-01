package com.daquv.quviagent.mcpregistry;

import java.time.Instant;

import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;

import com.daquv.quviagent.relay.AuditEntry;
import com.daquv.quviagent.relay.AuditLog;
import com.daquv.quviagent.settings.DeploymentMarks;
import com.daquv.quviagent.settings.EarlierSettingStep;

import lombok.extern.slf4j.Slf4j;

/**
 * 옛 quvi 의 MCP Server 등록 가운데 켜진 HTTP 줄을 quring 의 등록으로 옮긴다 — 이름과 주소만, 쓰기 전에 묻는 채로(LLM-I27). 사람이 서버에서
 * 다시 동의하는 길(PID-I5)은 그대로라 자격은 옮기지 않는다.
 *
 * <p>불변식: 사람이 quring 에 등록한 서버가 하나라도 있으면 아무것도 옮기지 않는다. 등록한 줄에는 줄마다 표시가 서서 두 번 등록하지 않는다 — 그 뒤에
 * 사람이 지운 서버도 되살리지 않는다. 서버에 닿지 못한 줄이 있으면 걸음이 끝나지 않고 다음 기동에 다시 본다 — 메타데이터를 읽을 수 없거나 이름이 규칙에 맞지 않는 줄은
 * 다시 해도 같아 건너뛴다.
 */
@Slf4j
@Component
@Order(30)
class McpImport implements EarlierSettingStep {

    static final String ACTOR = "first-start";

    private final QuviMcpServers old;
    private final McpServers servers;
    private final QuringMcpServerRepository repository;
    private final AuditLog audit;
    private final DeploymentMarks marks;

    McpImport(QuviMcpServers old, McpServers servers, QuringMcpServerRepository repository, AuditLog audit,
              DeploymentMarks marks) {
        this.old = old;
        this.servers = servers;
        this.repository = repository;
        this.audit = audit;
        this.marks = marks;
    }

    @Override
    public String key() {
        return "mcp";
    }

    @Override
    public boolean run() {
        QuviMcpServers.Source source = old.read();
        if (repository.findAllByOrderByNameAsc().stream().anyMatch(s -> !ACTOR.equals(s.getRegisteredBy()))) {
            log.info("[mcp-import] MCP Servers are registered by a person; the earlier registrations are left out");
            return true;
        }
        int made = 0;
        int there = 0;
        int skipped = 0;
        int unreached = 0;
        for (QuviMcpServers.Row row : source.http()) {
            String mark = EarlierSettingStep.markOf("mcp") + "." + row.id();
            if (marks.has(mark)) {
                there++;
                continue;
            }
            try {
                servers.registerEarlier(ACTOR, row.alias(), row.endpoint(), true);
                marks.mark(mark, ACTOR);
                made++;
            } catch (McpServers.Refused refused) {
                switch (kindOf(refused)) {
                    case PRESENT -> {
                        marks.mark(mark, ACTOR);
                        there++;
                    }
                    case UNREACHED -> unreached++;
                    default -> skipped++;
                }
            }
        }
        // 이름·주소·서버가 쓴 글은 싣지 않는다 — 개수만.
        log.info("[mcp-import] registered {} MCP Server(s) asking before writes, {} already moved, {} left out, {} not"
                + " reached yet; {} earlier registration(s) are not HTTP or not on and are not carried", made, there,
                skipped, unreached, source.notCarried());
        if (made > 0) {
            audit.record(new AuditEntry(Instant.now(), null, null, ACTOR, AuditEntry.Action.MCP_SERVER_CHANGED,
                    "mcp-server:first-start:" + made, null, "FIRST_START", null, null));
        }
        return unreached == 0;
    }

    private enum Kind { PRESENT, UNREACHED, REFUSED }

    private static Kind kindOf(McpServers.Refused refused) {
        return switch (refused.code()) {
            case "mcpServer.nameTaken", "mcpServer.addressTaken" -> Kind.PRESENT;
            case "mcpServer.unreached" -> Kind.UNREACHED;
            default -> Kind.REFUSED;
        };
    }
}
