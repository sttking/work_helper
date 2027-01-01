package com.daquv.quviagent.settings;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDateTime;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.daquv.quviagent.relay.AuditEntry;
import com.daquv.quviagent.relay.AuditLog;

/**
 * 사람이 자기 대화에만 쓸 MCP Server 를 스스로 등록하는 것에 배포가 거는 것. 저장한 값이 없으면 등록이 열려 있고, 어느 공개 host 든 받고,
 * 사설망 주소는 받지 않는다. System Admin 만 바꾼다. 이미 등록한 것에도 바로 걸린다.
 */
@Service
public class PersonalMcpServerSetting {

    static final String ENABLED = "personalMcpServer.enabled";
    static final String HOSTS = "personalMcpServer.hosts";
    static final String PRIVATE = "personalMcpServer.privateAddresses";
    // setting_value 의 길이.
    private static final int HOSTS_MAX = 255;
    private static final Pattern HOST = Pattern.compile("(?:\\*\\.)?[a-z0-9](?:[a-z0-9.-]*[a-z0-9])?");
    private static final String REFUSED = "only a System Admin changes what people may register as their own MCP Servers";

    /** @param hosts 등록할 수 있는 host. {@code *.} 로 시작하면 그 아래 모두다. 비면 어느 host 든 된다 */
    public record Limits(boolean enabled, List<String> hosts, boolean privateAddresses) {

        public Limits {
            hosts = List.copyOf(hosts);
        }

        public boolean allows(String host) {
            String asked = host == null ? "" : host.toLowerCase(Locale.ROOT);
            return hosts.isEmpty() || hosts.stream().anyMatch(h -> h.startsWith("*.") ? asked.endsWith(h.substring(1))
                    : asked.equals(h));
        }
    }

    private final DeploymentSettingRepository settings;
    private final SystemAdmins admins;
    private final AuditLog audit;

    PersonalMcpServerSetting(DeploymentSettingRepository settings, SystemAdmins admins, AuditLog audit) {
        this.settings = settings;
        this.admins = admins;
        this.audit = audit;
    }

    @Transactional(readOnly = true)
    public Limits limits() {
        Map<String, String> stored = settings.findBySettingKeyIn(List.of(ENABLED, HOSTS, PRIVATE)).stream()
                .collect(Collectors.toMap(DeploymentSetting::getSettingKey, DeploymentSetting::getSettingValue));
        return new Limits(!"false".equals(stored.get(ENABLED)), split(stored.get(HOSTS)), "true".equals(stored.get(PRIVATE)));
    }

    /**
     * 쉼표나 공백으로 가른 host 목록.
     *
     * @throws IllegalArgumentException host 가 아닌 것이 있거나 저장할 수 있는 길이를 넘는다
     */
    public static List<String> hosts(String written) {
        List<String> hosts = split(written == null ? null : written.toLowerCase(Locale.ROOT));
        for (String host : hosts) {
            if (!HOST.matcher(host).matches()) {
                throw new IllegalArgumentException("'" + host + "' is not a host name; write api.example.com or *.example.com");
            }
        }
        if (String.join(",", hosts).length() > HOSTS_MAX) {
            throw new IllegalArgumentException("the hosts take more than " + HOSTS_MAX + " characters");
        }
        return hosts;
    }

    /** @throws SystemAdmins.Refused System Admin 이 아니다 */
    @Transactional
    public void change(String actor, Limits limits) {
        admins.require(actor, REFUSED);
        Map<String, String> values = new LinkedHashMap<>();
        values.put(ENABLED, String.valueOf(limits.enabled()));
        // 빈 글을 NULL 로 두는 DB 가 있어 빈 목록은 '-' 로 적는다.
        values.put(HOSTS, limits.hosts().isEmpty() ? "-" : String.join(",", limits.hosts()));
        values.put(PRIVATE, String.valueOf(limits.privateAddresses()));
        LocalDateTime at = LocalDateTime.now(Clock.systemUTC());
        values.forEach((key, value) -> {
            DeploymentSetting row = settings.findBySettingKeyIn(List.of(key)).stream().findFirst().orElse(null);
            if (row == null) {
                row = DeploymentSetting.builder().settingKey(key).settingValue(value).updatedBy(actor).updatedAt(at).build();
            } else {
                row.change(value, actor, at);
            }
            settings.save(row);
        });
        audit.record(new AuditEntry(Instant.now(), null, null, actor, AuditEntry.Action.SETTING_CHANGED,
                "setting:personal-mcp-servers", null, (limits.enabled() ? "open" : "closed")
                        + (limits.hosts().isEmpty() ? "" : ":hosts") + (limits.privateAddresses() ? ":private" : ""), null, null));
    }

    private static List<String> split(String written) {
        return written == null || "-".equals(written.strip()) ? List.of()
                : Arrays.stream(written.strip().split("[,\\s]+")).filter(h -> !h.isEmpty()).distinct().toList();
    }
}
