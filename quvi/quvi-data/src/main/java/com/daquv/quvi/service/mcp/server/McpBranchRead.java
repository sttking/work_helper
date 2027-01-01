package com.daquv.quvi.service.mcp.server;

import com.daquv.quvi.agent.common.tool.ToolAccess;
import com.daquv.quvi.config.security.QuviRole;
import com.daquv.quvi.dto.sl.BranchListResponse;
import com.daquv.quvi.entity.LayerVersion;
import com.daquv.quvi.entity.LayerVersionStatus;
import com.daquv.quvi.service.sl.SlVersionService;
import jakarta.servlet.http.HttpServletRequest;
import lombok.RequiredArgsConstructor;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Service;

import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * 데이터 연결이 URL({@code ?branch=<name>})에 이름 붙인 Branch — 그 연결은 그 Branch 의 Version 을 읽고, 남는 것을 만드는 도구는
 * 내지 않는다.
 *
 * <p>함정: 받지 않는 자리(운영자 표면)에서 Branch 를 단 URL 을 무시하면 안 된다 — 조용히 main 을 읽으면 Branch 를 쟀다고
 * 믿은 Eval Run 이 main 을 잰다. 그래서 거절한다.
 */
@Service
@ConditionalOnProperty(name = McpServer.PROPERTY_ENABLED, havingValue = "true")
@RequiredArgsConstructor
public class McpBranchRead {

    public static final String PARAM = "branch";

    // 살아 있는 Branch — 머지·닫힌 이력은 배포 수명만큼 쌓여 받지 않는다.
    private static final String LIVE = LayerVersionStatus.ACTIVE.name() + "," + LayerVersionStatus.PR_OPEN.name();
    public static final String TO_READ_MAIN = " Remove `branch` from this connection's URL to read main.";

    /** 연결이 읽는 Branch — Universe 의 살아 있는(ACTIVE·PR_OPEN) main 아닌 Branch 다. */
    public record Pin(Long versionId, String name) {
    }

    /** {@code pin} 이 null 이면 main 을 읽는다. {@code refusal} 이 있으면 아무것도 열지 않는다. */
    public record Resolution(Pin pin, String refusal) {

        static Resolution main() {
            return new Resolution(null, null);
        }

        static Resolution refused(String reason) {
            return new Resolution(null, reason);
        }
    }

    private final SlVersionService slVersionService;

    /** URL 이 실은 이름 그대로(앞뒤 공백만 뺀다) — 싣지 않았으면 null, 비었으면 빈 문자열. 본문은 읽지 않는다. */
    public static String requested(HttpServletRequest req) {
        String query = req.getQueryString();
        if (query == null || query.isBlank()) {
            return null;
        }
        String value = req.getParameter(PARAM);
        return value == null ? null : value.strip();
    }

    /** main 아닌 이름을 실었는가 — 빈 이름도 실은 것이다(거절로 간다). */
    public static boolean namesBranch(HttpServletRequest req) {
        String name = requested(req);
        return name != null && !LayerVersion.MAIN_BRANCH_NAME.equalsIgnoreCase(name);
    }

    /**
     * 이 요청의 URL 이 그 session 을 연 URL 과 같은 이름을 싣는가 — 아니면 다른 연결의 session id 다. 철자 그대로 견준다: 대소문자만
     * 다른 이름은 다른 Branch 로 풀릴 수 있다.
     */
    public static boolean sameConnection(McpSession session, HttpServletRequest req) {
        String named = namesBranch(req) ? requested(req) : null;
        return Objects.equals(session.getReadBranchNamed(), named);
    }

    /**
     * 이름을 그 사람의 Universe 의 Branch 로 푼다. {@code main} 은 main 이다.
     *
     * @param roles 그 사람의 지금 역할 — Branch 는 큐레이션 기록이라 그것을 읽는 사람만 읽는다
     */
    public Resolution resolve(String name, Long universeId, Set<QuviRole> roles) {
        if (name == null) {
            return Resolution.main();
        }
        if (name.isEmpty()) {
            return Resolution.refused("The `branch` names no Branch.");
        }
        if (LayerVersion.MAIN_BRANCH_NAME.equalsIgnoreCase(name)) {
            return Resolution.main();
        }
        if (universeId == null) {
            return Resolution.refused("This account stands in no Universe, so it has no Branch to read.");
        }
        if (roles == null || !ToolAccess.readsCuration(QuviRole.expand(roles))) {
            return Resolution.refused("Branch '" + name + "' cannot be read by this account: a Branch is curation "
                    + "work, read only by a role that reads the Semantic Layer's curation records.");
        }
        BranchListResponse open = slVersionService.listBranchesForUniverse(universeId, LIVE);
        List<LayerVersion> matches = (open == null || open.getBranches() == null ? List.<LayerVersion>of()
                : open.getBranches()).stream()
                .filter(McpBranchRead::live)
                .filter(v -> name.equalsIgnoreCase(v.getBranchName()))
                .toList();
        // 대소문자까지 같은 이름이 이긴다. 그것이 없는데 대소문자만 다른 둘이 맞으면 고르지 않는다 — 첫 것을 고르면 사람이 뜻한 것과
        // 다른 Branch 를 말없이 잰다.
        List<LayerVersion> exact = matches.stream().filter(v -> name.equals(v.getBranchName())).toList();
        List<LayerVersion> chosen = exact.isEmpty() ? matches : exact;
        if (chosen.isEmpty()) {
            return Resolution.refused("No open Branch named '" + name + "' in this Universe — a merged, closed or "
                    + "deleted Branch cannot be read.");
        }
        if (chosen.size() > 1) {
            return Resolution.refused("More than one open Branch in this Universe is named '" + name + "' when case is "
                    + "ignored: " + chosen.stream().map(v -> "'" + v.getBranchName() + "'")
                            .collect(Collectors.joining(", ")) + ". Name one exactly as it is written.");
        }
        LayerVersion v = chosen.get(0);
        return new Resolution(new Pin(v.getVersionId(), v.getBranchName()), null);
    }

    /**
     * 그 연결의 Branch 를 지금도 읽을 수 있는가 — 읽을 수 없으면 그 까닭, 읽으면 null. 머지·닫힘·지움 뒤에 main 으로 옮겨 읽지
     * 않는다: 그 연결의 답은 Branch 의 답으로 기록된다.
     */
    public String unreadableReason(McpSession session, Set<QuviRole> roles) {
        Pin pin = session.getReadBranch();
        if (pin == null) {
            return null;
        }
        if (roles == null || !ToolAccess.readsCuration(QuviRole.expand(roles))) {
            return "Branch '" + pin.name() + "' cannot be read by this account any more: its role no longer reads "
                    + "the Semantic Layer's curation records." + TO_READ_MAIN;
        }
        boolean live = slVersionService.findVersionById(pin.versionId())
                .filter(McpBranchRead::live)
                .filter(v -> session.getUniverseId() == null
                        || Objects.equals(session.getUniverseId(), v.getUniverseId()))
                .isPresent();
        return live ? null : "Branch '" + pin.name() + "', which this connection reads, was merged, closed or "
                + "deleted, so nothing is read in its place." + TO_READ_MAIN;
    }

    /** 그 연결에 서지 않는 도구를 부른 호출의 거절 — 이 연결은 읽기만 한다. */
    static String notOnThisConnection(Pin pin, String tool) {
        return tool + " is not offered on this connection: it reads Branch '" + pin.name() + "' and stores nothing, "
                + "because a Branch can be dropped while what this tool keeps must stand on main. Call it on a "
                + "connection without `branch` in its URL.";
    }

    /** 이 연결에서 읽기 전용이 아닌 SQL 의 거절. */
    static String writeRefusal(Pin pin) {
        return "Not run — this connection reads Branch '" + pin.name() + "' and writes nothing; run a statement that "
                + "changes data on a connection without `branch` in its URL. Nothing was written.";
    }

    private static boolean live(LayerVersion v) {
        return (v.getStatus() == LayerVersionStatus.ACTIVE || v.getStatus() == LayerVersionStatus.PR_OPEN)
                && !LayerVersion.MAIN_BRANCH_NAME.equalsIgnoreCase(v.getBranchName());
    }
}
