package com.daquv.quviagent.remotedir;

import java.io.IOException;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * 고객사 도메인 설정 디렉토리의 {@code .env.<domain>} 파일을 읽기 전용으로 읽는다(RD-I28). 키는 q-play 의 것 그대로다 — 옮겨 오는
 * 배포가 파일을 그대로 복사해 둔다: {@code TARGET_HOST}·{@code TARGET_DIR}·{@code JUMP_HOST}·{@code SHIP_AUTH}·
 * {@code SHIP_AGENT_ALLOWED}·{@code JUMP_PROJECT}.
 */
public class CustomerDomainStore {

    private static final Logger log = LoggerFactory.getLogger(CustomerDomainStore.class);
    private static final String PREFIX = ".env.";
    private static final Pattern NAME = Pattern.compile("^[a-z0-9][a-z0-9-]*$");

    // 대괄호의 IPv6, 대괄호 없는 IPv6(콜론이 둘 이상이라 포트를 가를 수 없다), 그 밖의 호스트.
    private static final Pattern ADDRESS = Pattern.compile(
            "\\[(?<v6>[^\\]\\s]+)](?::(?<port6>\\d{1,5}))?|(?<bare>[^\\[\\]\\s/:]*(?::[^\\[\\]\\s/:]*){2,})|(?<host>[^\\[\\]\\s/:]+)(?::(?<port>\\d{1,5}))?");

    /** @param user 설정에 적힌 로그인 계정, 없으면 null — {@code password} 도메인은 보관 계정이 자기 사용자 이름을 가져 쓰지 않는다 */
    public record Endpoint(String user, String host, int port) {}

    /** @param jumpProject 이 도메인이 타는 jump 프로젝트 — reach 파일의 {@code jump} 행 이름. 따로 적지 않았으면 도메인 이름이다 */
    public record CustomerDomain(String name, String auth, Endpoint target, String targetDir,
                                 Endpoint jump, boolean agentEnabled, String jumpProject) {

        public String targetHost() {
            return target.host();
        }

        public int targetPort() {
            return target.port();
        }

        /**
         * 화면과 앱에 말하는 호스트(포트는 따로) — {@code key} 도메인은 앱이 로그인할 계정을 여기서 읽으므로 {@code user@} 를 두고,
         * {@code password} 도메인은 주소만이다.
         */
        public String statedHost(Endpoint e) {
            String host = e.host().indexOf(':') != e.host().lastIndexOf(':') && !e.host().contains(",") ? "[" + e.host() + "]" : e.host();
            return e.user() == null || "password".equals(auth) ? host : e.user() + "@" + host;
        }
    }

    private final Path dir;

    public CustomerDomainStore(RemoteDirSettings settings) {
        this.dir = settings.hasDomainsDir() ? Path.of(settings.domainsDir()) : null;
    }

    public List<CustomerDomain> list() {
        if (dir == null || !Files.isDirectory(dir)) {
            return List.of();
        }
        List<CustomerDomain> out = new ArrayList<>();
        try (DirectoryStream<Path> stream = Files.newDirectoryStream(dir, PREFIX + "*")) {
            for (Path file : stream) {
                if (!Files.isRegularFile(file)) {
                    continue;
                }
                String fileName = file.getFileName().toString();
                if (!fileName.startsWith(PREFIX) || fileName.length() <= PREFIX.length()) {
                    continue;
                }
                String domain = fileName.substring(PREFIX.length());
                if (!NAME.matcher(domain).matches() || "example".equals(domain)) {
                    continue;
                }
                parseDomain(domain, file).ifPresent(out::add);
            }
        } catch (IOException e) {
            log.warn("Failed to list customer domains in {}: {}", dir, e.getMessage());
            return List.of();
        }
        out.sort(Comparator.comparing(CustomerDomain::name));
        return List.copyOf(out);
    }

    public Optional<CustomerDomain> find(String name) {
        if (name == null || name.isBlank()) {
            return Optional.empty();
        }
        return list().stream().filter(d -> d.name().equals(name)).findFirst();
    }

    private static Optional<CustomerDomain> parseDomain(String name, Path file) {
        Map<String, String> env;
        try {
            env = parseEnvFile(Files.readAllLines(file));
        } catch (IOException e) {
            log.warn("Failed to read domain file {}: {}", file, e.getMessage());
            return Optional.empty();
        }
        String rawTargetHost = env.get("TARGET_HOST");
        String targetDir = env.get("TARGET_DIR");
        if (rawTargetHost == null || rawTargetHost.isBlank() || targetDir == null || targetDir.isBlank()) {
            return Optional.empty();
        }
        Endpoint target = parseEndpoint(rawTargetHost, parsePort(env.get("TARGET_PORT"), 22));
        String rawJump = env.get("JUMP_HOST");
        Endpoint jump = (rawJump == null || rawJump.isBlank()) ? null : parseEndpoint(rawJump, 22);
        String auth = "password".equals(env.get("SHIP_AUTH")) ? "password" : "key";
        boolean agentEnabled = "true".equals(env.get("SHIP_AGENT_ALLOWED"));
        String rawProject = env.getOrDefault("JUMP_PROJECT", "").trim();
        String jumpProject = rawProject.isEmpty() ? name : rawProject;
        return Optional.of(new CustomerDomain(name, auth, target, targetDir.trim(), jump, agentEnabled,
                jumpProject));
    }

    static Map<String, String> parseEnvFile(List<String> lines) {
        Map<String, String> map = new LinkedHashMap<>();
        for (String rawLine : lines) {
            String line = rawLine.trim();
            if (line.isEmpty() || line.startsWith("#")) {
                continue;
            }
            if (line.startsWith("export ")) {
                line = line.substring("export ".length()).trim();
            }
            int eq = line.indexOf('=');
            if (eq <= 0) {
                continue;
            }
            String key = line.substring(0, eq).trim();
            String value = line.substring(eq + 1).trim();
            if ((value.startsWith("\"") && value.endsWith("\"") && value.length() >= 2)
                    || (value.startsWith("'") && value.endsWith("'") && value.length() >= 2)) {
                value = value.substring(1, value.length() - 1);
            }
            map.put(key, value);
        }
        return map;
    }

    /**
     * {@code [user@]host[:port]}, {@code [v6]:port}, {@code ssh://…} — q-play 가 쓰고 읽던 형식. 읽을 수 없는 값은 쓰인 그대로
     * 호스트에 남는다: 도메인은 목록에 있고 접속이 거절된다. 점프 호스트 여럿({@code a,b})도 그대로 남고, 앱이 가른다.
     */
    private static Endpoint parseEndpoint(String raw, int defaultPort) {
        String s = raw.trim();
        if (s.contains(",")) {
            return new Endpoint(null, s, defaultPort);
        }
        if (s.startsWith("ssh://")) {
            s = s.substring("ssh://".length()).replaceFirst("/$", "");
        }
        int at = s.lastIndexOf('@');
        String user = at > 0 ? s.substring(0, at).trim() : "";
        Matcher m = ADDRESS.matcher(s.substring(at + 1).trim());
        if (!m.matches()) {
            return new Endpoint(null, raw.trim(), defaultPort);
        }
        String host = m.group("v6") != null ? m.group("v6") : m.group("bare") != null ? m.group("bare") : m.group("host");
        String stated = m.group("v6") != null ? m.group("port6") : m.group("port");
        int port = stated == null ? defaultPort : Integer.parseInt(stated);
        if (port < 1 || port > 65535) {
            return new Endpoint(null, raw.trim(), defaultPort);
        }
        return new Endpoint(user.isEmpty() ? null : user, host, port);
    }

    private static int parsePort(String raw, int fallback) {
        if (raw == null || raw.isBlank()) {
            return fallback;
        }
        try {
            int p = Integer.parseInt(raw.trim());
            return (p >= 1 && p <= 65535) ? p : fallback;
        } catch (NumberFormatException e) {
            return fallback;
        }
    }
}
