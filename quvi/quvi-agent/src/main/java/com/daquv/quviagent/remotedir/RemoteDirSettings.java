package com.daquv.quviagent.remotedir;

import java.net.URI;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.regex.Pattern;

import org.springframework.core.env.Environment;

/**
 * 원격 서버의 배포 설정 여섯 가지({@code quvi.agent.remote.*}, RD-C8):
 * <ul>
 *   <li>{@code reach-file}: 누가 어떤 서버에 닿는지 적은 reach 파일 경로</li>
 *   <li>{@code domains-dir}: 고객사 도메인 설정({@code .env.<domain>})이 놓인 읽기 전용 디렉토리</li>
 *   <li>{@code ssh-issuer-url}: SSH 인증서 발급기 주소(순수 {@code https://} URL)</li>
 *   <li>{@code trusted-git-orgs}: 신뢰하는 git 조직 목록 — 쉼표로 나눈 git 호스트/owner({@code github.com/acme}). 사내 박스에서 그
 *   저장소들의 clone·fetch·pull 은 그 일로는 묻지 않는다(RD-I32)</li>
 *   <li>{@code files-max-bytes}: {@code password} 도메인의 파일 창이 올리거나 내려받는 파일 하나의 최대 크기 — 0 이면 제한이 없다(RD-I35)</li>
 *   <li>{@code mcp-address}: 원격 서버 MCP Server 를 등록부에 등록한 주소 — 비면 compose 의 service 이름과 듣는 포트로 만든 주소다(RD-C9)</li>
 * </ul>
 * 모두 선택값이며, 비면 앞의 넷은 각 기능이 꺼진 상태다. 값이 있는데 형식이 틀리면 기동을 멈춘다.
 */
public record RemoteDirSettings(String reachFile, String domainsDir, String sshIssuerUrl, List<String> trustedGitOrgs,
                                long filesMaxBytes, String mcpAddress) {

    // 데스크톱 앱의 규칙(commandRules.ts 의 GIT_ORG)과 같은 꼴 — 앱은 이 값을 받아 같은 식으로 다시 판정한다.
    private static final Pattern GIT_ORG = Pattern.compile(
            "^[A-Za-z0-9](?:[A-Za-z0-9-]{0,61}[A-Za-z0-9])?(?:\\.[A-Za-z0-9](?:[A-Za-z0-9-]{0,61}[A-Za-z0-9])?)+"
                    + "/[A-Za-z0-9](?:[A-Za-z0-9._-]{0,98}[A-Za-z0-9])?$");

    // docker-compose.quring.yml 의 service 이름 — 그 안내대로 등록한 주소가 이것이다.
    private static final String DEFAULT_MCP_HOST = "http://quring-agent:";

    public RemoteDirSettings {
        reachFile = reachFile == null ? "" : reachFile.trim();
        domainsDir = domainsDir == null ? "" : domainsDir.trim();
        sshIssuerUrl = validateIssuerUrl(sshIssuerUrl);
        trustedGitOrgs = validateTrustedGitOrgs(trustedGitOrgs);
        if (filesMaxBytes < 0) {
            throw new IllegalStateException("quvi.agent.remote.files-max-bytes must be 0 (no limit) or a number of bytes: " + filesMaxBytes);
        }
        mcpAddress = validateMcpAddress(mcpAddress);
    }

    public RemoteDirSettings(String reachFile, String domainsDir, String sshIssuerUrl, List<String> trustedGitOrgs) {
        this(reachFile, domainsDir, sshIssuerUrl, trustedGitOrgs, 0, DEFAULT_MCP_HOST + "8020" + RemoteDirsMcpController.PATH);
    }

    public static RemoteDirSettings read(Environment env) {
        String prefix = "quvi.agent.remote.";
        String reachFile = env.getProperty(prefix + "reach-file", "");
        String domainsDir = env.getProperty(prefix + "domains-dir", "");
        String issuerUrl = env.getProperty(prefix + "ssh-issuer-url", "");
        String rawOrgs = env.getProperty(prefix + "trusted-git-orgs", "");
        String mcpAddress = env.getProperty(prefix + "mcp-address", "");
        if (mcpAddress.isBlank()) {
            mcpAddress = DEFAULT_MCP_HOST + env.getProperty("server.port", "8020") + RemoteDirsMcpController.PATH;
        }
        return new RemoteDirSettings(reachFile, domainsDir, issuerUrl, parseOrgs(rawOrgs),
                parseBytes(env.getProperty(prefix + "files-max-bytes", "")), mcpAddress);
    }

    public boolean hasReachFile() {
        return !reachFile.isEmpty();
    }

    public boolean hasDomainsDir() {
        return !domainsDir.isEmpty();
    }

    public boolean hasSshIssuer() {
        return sshIssuerUrl != null;
    }

    private static String validateIssuerUrl(String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        String trimmed = raw.trim().replaceAll("/+$", "");
        URI uri;
        try {
            uri = URI.create(trimmed);
        } catch (IllegalArgumentException e) {
            throw new IllegalStateException("quvi.agent.remote.ssh-issuer-url must be a plain https:// URL: " + raw, e);
        }
        if (!"https".equalsIgnoreCase(uri.getScheme()) || uri.getHost() == null || uri.getHost().isBlank()
                || uri.getUserInfo() != null || uri.getQuery() != null || uri.getFragment() != null) {
            throw new IllegalStateException(
                    "quvi.agent.remote.ssh-issuer-url must be a plain https:// URL without credentials, query, or fragment: " + raw);
        }
        return trimmed;
    }

    private static String validateMcpAddress(String raw) {
        String trimmed = raw == null ? "" : raw.trim().replaceAll("/+$", "");
        URI uri;
        try {
            uri = URI.create(trimmed);
        } catch (IllegalArgumentException e) {
            throw new IllegalStateException("quvi.agent.remote.mcp-address must be an http(s):// URL: " + raw, e);
        }
        if (!("http".equalsIgnoreCase(uri.getScheme()) || "https".equalsIgnoreCase(uri.getScheme())) || uri.getHost() == null
                || uri.getUserInfo() != null || uri.getQuery() != null || uri.getFragment() != null
                || !RemoteDirsMcpController.PATH.equals(uri.getPath())) {
            throw new IllegalStateException("quvi.agent.remote.mcp-address must be an http(s):// URL whose path is "
                    + RemoteDirsMcpController.PATH + ", without credentials, query, or fragment: " + raw);
        }
        return trimmed;
    }

    private static long parseBytes(String raw) {
        if (raw == null || raw.isBlank()) {
            return 0;
        }
        try {
            return Long.parseLong(raw.trim());
        } catch (NumberFormatException e) {
            throw new IllegalStateException("quvi.agent.remote.files-max-bytes must be a number of bytes: " + raw, e);
        }
    }

    private static List<String> parseOrgs(String raw) {
        if (raw == null || raw.isBlank()) {
            return List.of();
        }
        List<String> out = new ArrayList<>();
        for (String part : raw.split(",")) {
            String trimmed = part.trim();
            if (!trimmed.isEmpty()) {
                out.add(trimmed);
            }
        }
        return out;
    }

    private static List<String> validateTrustedGitOrgs(List<String> orgs) {
        if (orgs == null || orgs.isEmpty()) {
            return List.of();
        }
        Set<String> dedup = new LinkedHashSet<>();
        for (String raw : orgs) {
            String org = raw == null ? "" : raw.trim();
            if (org.isEmpty()) {
                continue;
            }
            if (!GIT_ORG.matcher(org).matches()) {
                throw new IllegalStateException("quvi.agent.remote.trusted-git-orgs must be one git host and one owner"
                        + " (github.com/acme): " + org);
            }
            dedup.add(org);
        }
        return List.copyOf(dedup);
    }
}
