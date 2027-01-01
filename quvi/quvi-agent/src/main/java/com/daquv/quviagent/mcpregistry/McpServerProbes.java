package com.daquv.quviagent.mcpregistry;

import java.net.URI;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;

import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Service;

import com.daquv.quviagent.contract.McpServersApi;
import com.daquv.quviagent.contract.McpServersApi.ProbeStep;
import com.daquv.quviagent.issuer.IssuerSettings;
import com.daquv.quviagent.mcp.AttachedServers;
import com.daquv.quviagent.mcp.McpAuthMode;
import com.daquv.quviagent.mcp.McpEndpoints;
import com.daquv.quviagent.mcp.PcRoute;
import com.daquv.quviagent.mcp.PcRouteUnavailable;
import com.daquv.quviagent.permission.McpServerRegistrations;
import com.daquv.quviagent.permission.PermissionCatalog;
import com.daquv.quviagent.permission.Permissions;

/**
 * 주소 하나를 등록하기 전에 읽어 본다 — 닿는지·메타데이터가 있는지·resource 가 주소와 같은지·인가 서버를 읽는지를 단계마다 알린다.
 * 아무것도 저장하지 않고 감사에도 남기지 않는다(등록·삭제가 남는다).
 *
 * <p>불변식: 금지 주소({@link McpServerRegistrations})면 그 주소로 아무것도 보내지 않는다 — 서버가 인가 서버로 밝힌 주소도 같다. 앞 단계가 막히면 뒤 단계는 {@code skipped} 다.
 * 인가 서버 단계의 문제는 경고일 뿐 등록을 막지 않는다 — 등록이 막는 것은 {@link McpServers#register} 가 막는 것과 같다.
 */
@Service
public class McpServerProbes {

    static final int NAME_MAX = 32;
    private static final String OK = "ok";
    private static final String FAILED = "failed";
    private static final String WARNING = "warning";
    private static final String SKIPPED = "skipped";
    private static final Set<String> GENERIC_LABELS = Set.of("mcp", "www", "api", "app", "server");

    private final McpServerRegistrations registrations;
    private final ProtectedResources resources;
    private final Permissions permissions;
    private final PermissionCatalog catalog;
    private final QuringMcpServerRepository repository;
    private final ObjectProvider<IssuerSettings> issuer;

    McpServerProbes(McpServerRegistrations registrations, ProtectedResources resources, Permissions permissions,
                    PermissionCatalog catalog, QuringMcpServerRepository repository,
                    ObjectProvider<IssuerSettings> issuer) {
        this.registrations = registrations;
        this.resources = resources;
        this.permissions = permissions;
        this.catalog = catalog;
        this.repository = repository;
        this.issuer = issuer;
    }

    /** @throws McpServers.Refused 그 권한이 없다 — 거절은 감사에 남는다 */
    McpServersApi.McpServerProbe probe(String userId, String address) {
        return probe(userId, address, null);
    }

    /** @throws McpServers.Refused 그 권한이 없다 — 거절은 감사에 남는다 */
    McpServersApi.McpServerProbe probe(String userId, String address, String authModeRaw) {
        return probe(userId, address, authModeRaw, null);
    }

    /**
     * @param route 묻는 대화의 길 — quring 이 닿지 못한 주소를 이 길로 다시 읽는다. 대화 밖이면 null
     * @throws McpServers.Refused 그 권한이 없다 — 거절은 감사에 남는다
     */
    McpServersApi.McpServerProbe probe(String userId, String address, String authModeRaw, PcRoute route) {
        McpAuthMode authMode;
        try {
            authMode = McpAuthMode.parse(authModeRaw);
        } catch (IllegalArgumentException e) {
            throw new McpServers.Refused(400, "request.invalid", e.getMessage());
        }
        if (!permissions.admit(userId, McpServerPermissions.MCP_SERVER_REGISTER)) {
            throw new McpServers.Refused(403, "auth.forbidden", "MCP Servers need their permission");
        }
        String stripped = address == null ? "" : address.strip();
        List<ProbeStep> steps = new ArrayList<>();
        Optional<McpServerRegistrations.Blocked> blocked = stripped.length() > McpServers.ADDRESS_MAX
                ? Optional.of(McpServerRegistrations.Blocked.INVALID) : registrations.blockedAmong(stripped);
        if (blocked.isPresent()) {
            steps.add(new ProbeStep("address", FAILED, codeOf(blocked.get()), null));
            return skippedFrom(stripped, steps, "reach");
        }
        if (repository.findAllByOrderByNameAsc().stream().anyMatch(s -> McpServers.sharesServer(s.getAddress(), stripped))) {
            steps.add(new ProbeStep("address", FAILED, "taken", null));
            return skippedFrom(stripped, steps, "reach");
        }
        steps.add(new ProbeStep("address", OK, "ok", null));
        List<URI> listed = McpEndpoints.uris(stripped);
        URI uri = listed.get(0);

        if (authMode != McpAuthMode.OAUTH) {
            Optional<ProtectedResources.ServerInfo> info = serverInfo(listed);
            steps.add(new ProbeStep("reach", OK, "ok", null));
            steps.add(new ProbeStep("metadata", SKIPPED, "skipped", null));
            steps.add(new ProbeStep("resource", SKIPPED, "skipped", null));
            steps.add(new ProbeStep("authorization", OK, authMode.name().toLowerCase(Locale.ROOT), null));
            String serverName = info.map(i -> i.title() != null ? i.title() : i.name()).orElse(null);
            String suggested = suggest(List.of(info.map(ProtectedResources.ServerInfo::name).orElse(""),
                    info.map(ProtectedResources.ServerInfo::title).orElse(""), hostLabel(uri)), taken());
            return new McpServersApi.McpServerProbe(stripped, true, steps, suggested, serverName, false, List.of());
        }

        ProtectedResources.Found found;
        try {
            found = resources.readFrom(listed, route);
        } catch (ProtectedResources.Unreadable e) {
            if (e.stage() == ProtectedResources.Stage.UNREACHED) {
                steps.add(new ProbeStep("reach", FAILED, "unreached", e.detail()));
                return skippedFrom(stripped, steps, "metadata");
            }
            steps.add(new ProbeStep("reach", OK, "ok", null));
            steps.add(new ProbeStep("metadata", FAILED,
                    e.stage() == ProtectedResources.Stage.HTTP ? "notFound" : "malformed", e.detail()));
            return skippedFrom(stripped, steps, "resource");
        }
        try (PcRoute.Scope scope = PcRoute.along(found.viaPc() ? route : null)) {
            return readFound(stripped, uri, steps, found);
        }
    }

    private McpServersApi.McpServerProbe readFound(String stripped, URI uri, List<ProbeStep> steps,
                                                   ProtectedResources.Found found) {
        ProtectedResources.Metadata metadata = found.metadata();
        boolean viaPc = found.viaPc();
        steps.add(found.unreached().isEmpty() ? new ProbeStep("reach", OK, viaPc ? "viaPc" : "ok", null)
                : new ProbeStep("reach", WARNING, "partly", found.unreached().stream().map(URI::toString)
                        .collect(Collectors.joining(", "))));
        steps.add(new ProbeStep("metadata", OK, "ok", null));
        Optional<String> other = found.otherResource(uri);
        if (other.isPresent()) {
            steps.add(new ProbeStep("resource", FAILED, "mismatch", other.get()));
            return skippedFrom(stripped, steps, "authorization");
        }
        steps.add(new ProbeStep("resource", OK, "ok", null));

        IssuerSettings quring = issuer.getIfAvailable();
        boolean quringIssued = quring != null && metadata.authorizationServers().stream()
                .anyMatch(a -> McpServers.sameResource(a, quring.issuer()));
        steps.add(authorization(metadata, quringIssued));

        Optional<ProtectedResources.ServerInfo> info = serverInfo(List.copyOf(found.read().keySet()));
        String serverName = info.map(i -> i.title() != null ? i.title() : i.name()).orElse(metadata.resourceName());
        String suggested = suggest(List.of(info.map(ProtectedResources.ServerInfo::name).orElse(""),
                metadata.resourceName() == null ? "" : metadata.resourceName(),
                info.map(ProtectedResources.ServerInfo::title).orElse(""), hostLabel(uri)), taken());
        return new McpServersApi.McpServerProbe(stripped, true, steps, suggested, serverName, quringIssued,
                quringIssued ? List.copyOf(new LinkedHashSet<>(metadata.scopesSupported())) : List.of(), viaPc);
    }

    private Optional<ProtectedResources.ServerInfo> serverInfo(List<URI> servers) {
        return servers.stream().flatMap(server -> resources.serverInfo(server).stream()).findFirst();
    }

    private ProbeStep authorization(ProtectedResources.Metadata metadata, boolean quringIssued) {
        if (quringIssued) {
            return new ProbeStep("authorization", OK, "quring", null);
        }
        if (metadata.authorizationServers().isEmpty()) {
            return new ProbeStep("authorization", WARNING, "none", null);
        }
        // MCP 인증 규격의 client 처럼 첫 인가 서버를 쓴다.
        String server = metadata.authorizationServers().get(0);
        // 서버가 밝힌 주소라 금지 주소(루프백·링크 로컬·quring)를 적어 quring 이 그리로 읽게 할 수 있다 — 읽기 전에 거른다.
        if (registrations.blocked(server).isPresent()) {
            return new ProbeStep("authorization", WARNING, "forbidden", server);
        }
        try {
            ProtectedResources.AuthorizationServer read = resources.authorizationServer(server);
            if (!read.endpoints()) {
                return new ProbeStep("authorization", WARNING, "incomplete", server);
            }
            if (!read.pkce()) {
                return new ProbeStep("authorization", WARNING, "noPkce", server);
            }
            if (!read.registers()) {
                return new ProbeStep("authorization", WARNING, "noRegistration", server);
            }
            return new ProbeStep("authorization", OK, "ok", server);
        } catch (PcRouteUnavailable e) {
            return new ProbeStep("authorization", WARNING, "unreadable", server + " — " + e.forModel());
        } catch (ProtectedResources.Unreadable e) {
            return new ProbeStep("authorization", WARNING, "unreadable", server + " — " + e.detail());
        }
    }

    private McpServersApi.McpServerProbe skippedFrom(String address, List<ProbeStep> steps, String next) {
        List<String> all = List.of("reach", "metadata", "resource", "authorization");
        List<ProbeStep> done = new ArrayList<>(steps);
        for (String id : all.subList(all.indexOf(next), all.size())) {
            done.add(new ProbeStep(id, SKIPPED, "skipped", null));
        }
        return new McpServersApi.McpServerProbe(address, false, done, null, null, false, List.of());
    }

    private static String codeOf(McpServerRegistrations.Blocked blocked) {
        return switch (blocked) {
            case INVALID -> "invalid";
            case LOOPBACK -> "loopback";
            case LINK_LOCAL -> "linkLocal";
        };
    }

    private Set<String> taken() {
        return repository.findAllByOrderByNameAsc().stream().map(QuringMcpServer::getName)
                .collect(Collectors.toSet());
    }

    // 서버가 자기를 부른 이름 가운데 처음으로 등록 이름 꼴이 되는 것 — 이미 있는 이름이면 숫자를 붙인다. 아무것도 쓸 수 없으면 null.
    String suggest(List<String> sources, Set<String> taken) {
        for (String source : sources) {
            String slug = slug(source);
            if (slug == null) {
                continue;
            }
            String candidate = slug;
            for (int n = 2; n < 100 && (taken.contains(candidate) || catalog.declaresComponent(candidate)); n++) {
                String suffix = "-" + n;
                candidate = slug.substring(0, Math.min(slug.length(), NAME_MAX - suffix.length())) + suffix;
            }
            if (AttachedServers.NAME.matcher(candidate).matches() && !taken.contains(candidate)
                    && !catalog.declaresComponent(candidate)) {
                return candidate;
            }
        }
        return null;
    }

    /** 소문자 영숫자와 {@code -} 로 고친 이름 — 쓸 글자가 없으면 null. */
    static String slug(String text) {
        if (text == null) {
            return null;
        }
        String slug = text.toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9]+", "-").replaceAll("^-+|-+$", "");
        if (slug.length() > NAME_MAX) {
            slug = slug.substring(0, NAME_MAX).replaceAll("-+$", "");
        }
        return slug.isEmpty() ? null : slug;
    }

    // mcp.example.com → example. 주소가 IP 면 이름이 될 만한 것이 없다.
    static String hostLabel(URI uri) {
        String host = uri.getHost() == null ? "" : uri.getHost().toLowerCase(Locale.ROOT);
        if (host.isEmpty() || host.startsWith("[") || host.matches("[0-9.]+")) {
            return "";
        }
        List<String> labels = new ArrayList<>(List.of(host.split("\\.")));
        while (labels.size() > 2 && GENERIC_LABELS.contains(labels.get(0))) {
            labels.remove(0);
        }
        return labels.get(0);
    }
}
