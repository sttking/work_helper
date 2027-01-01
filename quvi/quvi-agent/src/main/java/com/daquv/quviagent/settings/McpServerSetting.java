package com.daquv.quviagent.settings;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDateTime;
import java.util.List;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.daquv.quviagent.relay.AuditEntry;
import com.daquv.quviagent.relay.AuditLog;

/**
 * quring 자신의 MCP Server 를 여는가 — 다른 quring 과 MCP 클라이언트가 그 사람의 동의로 이 quring 의 도구를 부르는 자리다. 저장한 값이 없으면
 * 열려 있고, System Admin 만 바꾼다. 도구 하나를 사람들에게서 닫는 것은 Group 이 한다.
 */
@Service
public class McpServerSetting {

    static final String OPEN = "mcpServer.open";
    private static final String REFUSED = "only a System Admin opens or closes this deployment's own MCP Server";

    private final DeploymentSettingRepository settings;
    private final SystemAdmins admins;
    private final AuditLog audit;

    McpServerSetting(DeploymentSettingRepository settings, SystemAdmins admins, AuditLog audit) {
        this.settings = settings;
        this.admins = admins;
        this.audit = audit;
    }

    @Transactional(readOnly = true)
    public boolean open() {
        return settings.findBySettingKeyIn(List.of(OPEN)).stream().noneMatch(s -> "false".equals(s.getSettingValue()));
    }

    /** @throws SystemAdmins.Refused System Admin 이 아니다 */
    @Transactional
    public void change(String actor, boolean open) {
        admins.require(actor, REFUSED);
        LocalDateTime at = LocalDateTime.now(Clock.systemUTC());
        DeploymentSetting row = settings.findBySettingKeyIn(List.of(OPEN)).stream().findFirst().orElse(null);
        if (row == null) {
            row = DeploymentSetting.builder().settingKey(OPEN).settingValue(String.valueOf(open)).updatedBy(actor)
                    .updatedAt(at).build();
        } else {
            row.change(String.valueOf(open), actor, at);
        }
        settings.save(row);
        audit.record(new AuditEntry(Instant.now(), null, null, actor, AuditEntry.Action.SETTING_CHANGED,
                "setting:mcp-server", null, open ? "open" : "closed", null, null));
    }
}
