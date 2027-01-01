package com.daquv.quvi.service.checkpoint;

import com.daquv.quvi.config.security.AuthContext;
import com.daquv.quvi.config.security.QuviRole;
import com.daquv.quvi.dto.attribute.AttributeMappingDto;
import com.daquv.quvi.dto.dbsource.ExecuteAsSettingDto;
import com.daquv.quvi.entity.DbSource;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.exception.ExceptionMessage;
import com.daquv.quvi.service.sql.access.AttributeMappingService;
import com.daquv.quvi.service.DbSourceService;
import com.daquv.quvi.service.universe.UniverseAssignmentService;
import com.daquv.quvi.service.guardrail.GuardrailPolicyService;
import com.daquv.quvi.service.guardrail.GuardrailScope;
import com.daquv.quvi.service.mcp.McpServerVersionService;
import com.daquv.quvi.service.sl.SlTableOwnerService;
import com.daquv.quvi.service.sql.ExecuteAsSettingService;
import com.daquv.quvi.service.sql.WriteSettingService;
import com.daquv.quvi.service.toolpolicy.McpGatewayService;
import com.daquv.quvi.service.toolpolicy.ToolPolicyService;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Resources Version 의 항목을 되돌린다 — 각 항목을 고치는 서비스를 그대로 부른다. 그 서비스가 권한을 재지 않는 자리
 * (요청 표면에서 재던 자리)는 여기서 같은 판정을 한다.
 */
@Component
@RequiredArgsConstructor
public class ResourcesRestorer implements CheckpointRestorer {

    private static final String RESTORE_MEMO = "Resources Version 되돌리기";

    private final UniverseAssignmentService assignmentService;
    private final SlTableOwnerService tableOwnerService;
    private final DbSourceService dbConnectionService;
    private final ExecuteAsSettingService executeAsSettingService;
    private final WriteSettingService writeSettingService;
    private final McpServerVersionService mcpServerVersionService;
    private final McpGatewayService mcpGatewayService;
    private final GuardrailPolicyService guardrailPolicyService;
    private final GuardrailScope guardrailScope;
    private final AttributeMappingService attributeMappingService;
    private final CheckpointVersionService versions;

    @Override
    public Set<VersionItemKind> kinds() {
        return Set.of(VersionItemKind.UNIVERSE_ASSIGNMENT, VersionItemKind.TABLE_OWNER, VersionItemKind.DB_SOURCE,
                VersionItemKind.EXECUTE_AS, VersionItemKind.WRITES, VersionItemKind.MCP_SERVER, VersionItemKind.TOOL_POLICY,
                VersionItemKind.TOOL_POLICY_DEFAULT, VersionItemKind.GUARDRAIL_RULE, VersionItemKind.GUARDRAIL_MODE,
                VersionItemKind.ATTRIBUTE_MAPPING);
    }

    @Override
    public List<String> restore(VersionItemKind kind, String key, Map<String, Object> state) {
        switch (kind) {
            case UNIVERSE_ASSIGNMENT -> {
                // 서비스의 범위 게이트는 역할을 재지 않는다 — 고치는 문의 역할은 `/universes/*/assignment-condition` 매처가
                // 쟀다(배정과 같은 사람, Access Admin 포함).
                AuthContext.requireAnyRole(QuviRole.UNIVERSE_ADMIN, QuviRole.SYSTEM_ADMIN, QuviRole.ACCESS_ADMIN);
                assignmentService.save(UniverseAssignmentService.universeIdOfAssignmentKey(key),
                        text(state.get("condition")));
            }
            case TABLE_OWNER -> restoreOwners(key, state);
            case DB_SOURCE -> {
                return restoreDbSource(key, state);
            }
            case EXECUTE_AS -> restoreExecuteAs(key, state);
            case WRITES -> {
                AuthContext.requireAnyRole(QuviRole.SYSTEM_ADMIN);
                writeSettingService.save(Long.valueOf(key.split(":")[1]), Boolean.TRUE.equals(state.get("enabled")));
            }
            case MCP_SERVER -> restoreMcpServer(key, state);
            case TOOL_POLICY -> {
                AuthContext.requireUniverseAdminAccess();
                // MCP Gateway 화면이 쓰는 문으로 쓴다 — 표면 숨김을 거르는 검사가 거기 있다. ToolPolicyService 에 바로 쓰면
                // 데이터 표면이 더는 내지 않는 tool 의 숨김이 되살아나 그 tool 이 누구에게나 막힌다.
                mcpGatewayService.put(key.substring("tool:".length()), new ToolPolicyService.Policy(
                        strings(state.get("roles")), longs(state.get("universeIds")), strings(state.get("users")),
                        text(state.get("denyMessage")), Boolean.TRUE.equals(state.get("hidden")),
                        Boolean.TRUE.equals(state.get("keepOnShow"))));
            }
            case TOOL_POLICY_DEFAULT -> {
                AuthContext.requireUniverseAdminAccess();
                mcpGatewayService.setDefaultAllow(Boolean.TRUE.equals(state.get("defaultAllow")));
            }
            case GUARDRAIL_RULE -> {
                // 키가 층을 든다 — 배포 규칙은 System Admin 만, Universe 규칙은 그 Universe 에 선 운영자만 되돌린다.
                Long scope = GuardrailPolicyService.scopeOfKey(key);
                guardrailScope.requireWriter(scope);
                guardrailPolicyService.restoreRule(scope, GuardrailPolicyService.ruleIdOfKey(key), state);
            }
            case GUARDRAIL_MODE -> {
                Long scope = GuardrailPolicyService.scopeOfKey(key);
                guardrailScope.requireWriter(scope);
                guardrailPolicyService.setMode(scope, GuardrailPolicyService.Mode.valueOf(text(state.get("mode"))));
            }
            case ATTRIBUTE_MAPPING -> {
                AuthContext.requireAnyRole(QuviRole.SYSTEM_ADMIN);
                attributeMappingService.putEntry(new AttributeMappingDto.Entry(text(state.get("attributeSource")),
                        text(state.get("attributeName")), Boolean.TRUE.equals(state.get("multiValued"))));
            }
            default -> throw new IllegalStateException("되돌리지 않는 종류: " + kind);
        }
        return List.of();
    }

    private void restoreOwners(String key, Map<String, Object> state) {
        // owner:<universeId>:<sourceId>:<tableName>[@<database>.<schema>] — 테이블 이름에 ':' 가 있어도 앞 둘만 자른다.
        // 테이블은 state 에서 읽는다. database·schema 를 가르기 전의 state 는 그 둘이 없다 — 소스의 기본값이다.
        String[] parts = key.split(":", 4);
        Long universeId = Long.valueOf(parts[1]);
        Long sourceId = Long.valueOf(parts[2]);
        String tableName = state.get("tableName") != null ? text(state.get("tableName")) : parts[3];
        List<SlTableOwnerService.OwnerInput> owners = maps(state.get("owners")).stream()
                .map(m -> new SlTableOwnerService.OwnerInput(text(m.get("userId")), text(m.get("kind"))))
                .toList();
        tableOwnerService.restoreOwners(key, universeId, sourceId, text(state.get("dbName")),
                text(state.get("schemaName")), tableName, owners);
    }

    private List<String> restoreDbSource(String key, Map<String, Object> state) {
        AuthContext.requireAnyRole(QuviRole.SYSTEM_ADMIN);
        Long id = idAfter(key, "db:");
        // 비밀번호는 비워 보낸다 — 비면 지금 값이 남는다(되돌리기는 비밀값을 옛 값으로 돌리지 않는다).
        DbSource wanted = DbSourceService.fromVersionState(state);
        return dbConnectionService.updateConnection(AuthContext.getCurrentUserId(), id, wanted).getWarnings();
    }

    private void restoreExecuteAs(String key, Map<String, Object> state) {
        AuthContext.requireAnyRole(QuviRole.SYSTEM_ADMIN);
        Long id = Long.valueOf(key.split(":")[1]);
        DbSource connection = dbConnectionService.findById(id)
                .orElseThrow(() -> new BusinessException(ExceptionMessage.NOT_FOUND, "DB Source 가 없습니다: " + id));
        executeAsSettingService.save(connection, new ExecuteAsSettingDto(Boolean.TRUE.equals(state.get("enabled")),
                text(state.get("roleTemplate")), Boolean.TRUE.equals(state.get("lowercase"))));
    }

    // 정의가 다르면 그 MCP Server Version 을 다시 요청한다 — 승인이 켜진 배포에서는 승인돼야 쓰인다. 번호로 재지 않는다:
    // 같은 정의도 요청마다 번호가 달라, 켬·끔만 다른 건을 되돌릴 때 같은 정의를 또 요청하게 된다.
    private void restoreMcpServer(String key, Map<String, Object> state) {
        AuthContext.requireUniverseAdminAccess();
        Long id = idAfter(key, "mcp:");
        Map<String, Object> current = versions.latest(VersionChain.RESOURCES, key)
                .map(CheckpointVersionService.Entry::after).orElse(Map.of());
        Object revision = state.get("revision");
        Object enabled = state.get("enabled");
        Boolean setEnabled = enabled instanceof Boolean on && !on.equals(current.get("enabled")) ? on : null;
        // 둘 다 다르면 한 번에 넘긴다 — 따로 쓰면 승인이 꺼진 배포에서 되돌리기 한 번이 Resources Version 둘을 남긴다.
        if (revision instanceof Number n && !mcpDefinition(state).equals(mcpDefinition(current))) {
            mcpServerVersionService.requestRestore(id, n.intValue(), RESTORE_MEMO, setEnabled);
        } else if (setEnabled != null) {
            mcpServerVersionService.setEnabled(id, setEnabled);
        }
    }

    private static Map<String, Object> mcpDefinition(Map<String, Object> state) {
        Map<String, Object> out = new HashMap<>(state);
        out.keySet().removeAll(Set.of("revision", "enabled"));
        return out;
    }

    private static Long idAfter(String key, String prefix) {
        return Long.valueOf(key.substring(prefix.length()));
    }

    private static String text(Object v) {
        return v == null ? null : String.valueOf(v);
    }

    private static List<String> strings(Object v) {
        return v instanceof List<?> l ? l.stream().map(String::valueOf).toList() : List.of();
    }

    private static List<Long> longs(Object v) {
        return v instanceof List<?> l ? l.stream().map(x -> ((Number) x).longValue()).toList() : List.of();
    }

    @SuppressWarnings("unchecked")
    private static List<Map<String, Object>> maps(Object v) {
        return v instanceof List<?> l ? l.stream().map(x -> (Map<String, Object>) x).toList() : List.of();
    }
}
