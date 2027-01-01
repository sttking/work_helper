package com.daquv.quviagent.remotedir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Pattern;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import com.fasterxml.jackson.annotation.JsonIgnore;
import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.core.JacksonException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

/**
 * reach 파일({@code ssh-reach.json}) 읽기(RD-I25, RD-C7) — q-play {@code SshReachService} 의 형식 그대로:
 * {@code {generated_at, people: {email: [row…]}}}, 행은 {@code {host, address, port, user, route, tier, jump?, targets?, agent_user?}}.
 *
 * <p>q-play 와 다른 한 가지: 경로가 없거나 파일이 없으면 읽힌 것이고 행이 없다(q-play 는 필수 파일). 파일이 있는데 읽히지 않거나
 * JSON 이 아니거나 {@code people} 객체가 없으면 기동을 멈추고, 기동 뒤라면 읽히지 않은 것({@code available: false}, 행 없음)이다.
 * 형식이 틀린 행과 email 이 아닌 키는 빠진다. 로그와 예외는 파일 내용을 인용하지 않는다.
 */
public class ReachFileReader {

    private static final Logger log = LoggerFactory.getLogger(ReachFileReader.class);
    private static final Set<String> ROUTES = Set.of("vpn", "jump", "customer_vpn");

    // JavaScript 의 \s 와 String.prototype.trim() 이 보는 공백 — q-play 와 같은 키·값을 같게 판정하려고 그대로 옮긴다.
    private static final String JS_SPACE = "\\t\\n\\u000B\\f\\r \\u00A0\\u1680\\u2000-\\u200A\\u2028\\u2029\\u202F\\u205F\\u3000\\uFEFF";
    private static final Pattern EMAIL = Pattern.compile("^[^" + JS_SPACE + "@]+@[^" + JS_SPACE + "@]+$");
    private static final Pattern TRIM = Pattern.compile("^[" + JS_SPACE + "]+|[" + JS_SPACE + "]+$");
    // 이 값들은 명령줄에 오른다.
    private static final Pattern UNSAFE = Pattern.compile("[" + JS_SPACE + "\\u0000-\\u001F'\"`;|&$<>\\\\]");
    private static final Pattern CONTROL = Pattern.compile("[\\u0000-\\u001F]");

    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record JumpHost(String host, String address, int port, String user) {}

    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record JumpTarget(String address, int port, String name) {}

    /** {@code user}·{@code tier} 는 null 이어도 적고, {@code jump}·{@code targets}·{@code agent_user} 는 있을 때만 적는다. */
    public record ReachRow(String host, String address, int port,
                           @JsonInclude(JsonInclude.Include.ALWAYS) String user, String route,
                           @JsonInclude(JsonInclude.Include.ALWAYS) Integer tier,
                           @JsonInclude(JsonInclude.Include.NON_NULL) JumpHost jump,
                           @JsonInclude(JsonInclude.Include.NON_NULL) List<JumpTarget> targets,
                           @JsonProperty("agent_user") @JsonInclude(JsonInclude.Include.NON_NULL) String agentUser) {

        @JsonIgnore
        public boolean isInternalBox() {
            return user != null && !user.isBlank() && ("vpn".equals(route) || "jump".equals(route));
        }

        @JsonIgnore
        public boolean isJumpRoute() {
            return "jump".equals(route);
        }
    }

    public record HostsAnswer(boolean available, String generatedAt, List<ReachRow> hosts) {}

    /**
     * reach 파일을 한 번 읽은 것. {@code readable=false} 는 파일이 있는데 지금 읽히지 않는 것이다 — 행이 없고, 경로(route)를 알 수
     * 없으니 고객사 도메인은 아무도 쓰지 못한다(fail closed). 경로가 없거나 파일이 없는 배포는 읽힌 것이고 행이 없다.
     */
    public record Snapshot(boolean readable, String generatedAt, Map<String, List<ReachRow>> byUser) {

        public List<ReachRow> rowsOf(String email) {
            if (email == null) {
                return List.of();
            }
            return byUser.getOrDefault(norm(email), List.of());
        }

        /** 누구의 것이든 이 이름의 {@code jump} 행 하나 — 없으면 null. */
        public ReachRow jumpRowOf(String host) {
            if (host == null || host.isBlank()) {
                return null;
            }
            for (List<ReachRow> rows : byUser.values()) {
                for (ReachRow row : rows) {
                    if (host.equals(row.host()) && row.isJumpRoute()) {
                        return row;
                    }
                }
            }
            return null;
        }
    }

    private record Parsed(Map<String, List<ReachRow>> people, String generatedAt, String fault) {}

    private final Path path;
    private final ObjectMapper mapper;
    private final Set<String> told = ConcurrentHashMap.newKeySet();

    public ReachFileReader(RemoteDirSettings settings, ObjectMapper mapper) {
        this.path = settings.hasReachFile() ? Path.of(settings.reachFile()) : null;
        this.mapper = mapper;
    }

    /** 기동 시 검증: 경로가 있고 파일이 존재하면 반드시 읽히고 형식에 맞아야 한다(RD-I25, RD-C8). */
    public void validateOnStart() {
        if (path == null || !Files.exists(path)) {
            return;
        }
        Parsed parsed = parseFile(path);
        if (parsed.people() == null) {
            throw new IllegalStateException("reach file at " + path + " " + parsed.fault());
        }
    }

    /** 지금의 reach 파일. 읽기가 실패하면 로그를 남기고 읽히지 않은 것으로 답한다. */
    public Snapshot read() {
        if (path == null || !Files.exists(path)) {
            return new Snapshot(true, null, Map.of());
        }
        Parsed parsed = parseFile(path);
        if (parsed.people() == null) {
            once(parsed.fault());
            return new Snapshot(false, null, Map.of());
        }
        return new Snapshot(true, parsed.generatedAt(), parsed.people());
    }

    /** 한 사람의 reach 행 목록. */
    public HostsAnswer forPerson(String email) {
        Snapshot snapshot = read();
        return new HostsAnswer(snapshot.readable(), snapshot.generatedAt(), snapshot.rowsOf(email));
    }

    private Parsed parseFile(Path file) {
        String text;
        try {
            text = Files.readString(file);
        } catch (NoSuchFileException e) {
            return new Parsed(null, null, "could not be read (ENOENT)");
        } catch (IOException e) {
            return new Parsed(null, null, "could not be read (" + e.getClass().getSimpleName() + ")");
        }
        JsonNode doc;
        try {
            doc = mapper.readTree(text);
        } catch (JacksonException e) {
            // 파서의 메시지는 쓰지 않는다 — 잘못된 곳 둘레의 내용을 인용한다.
            return new Parsed(null, null, "is not JSON");
        }
        return parse(doc);
    }

    private Parsed parse(JsonNode doc) {
        if (doc == null || !doc.isObject() || doc.get("people") == null || !doc.get("people").isObject()) {
            return new Parsed(null, null, "has no people object");
        }
        Map<String, List<ReachRow>> people = new LinkedHashMap<>();
        int dropped = 0;
        Iterator<Map.Entry<String, JsonNode>> entries = doc.get("people").fields();
        while (entries.hasNext()) {
            Map.Entry<String, JsonNode> entry = entries.next();
            String email = entry.getKey();
            JsonNode rows = entry.getValue();
            if (!rows.isArray() || !EMAIL.matcher(jsTrim(email)).matches()) {
                dropped++;
                continue;
            }
            List<ReachRow> kept = new ArrayList<>(people.getOrDefault(norm(email), List.of()));
            for (JsonNode r : rows) {
                ReachRow row = rowOf(r);
                if (row == null) {
                    dropped++;
                } else {
                    kept.add(row);
                }
            }
            people.put(norm(email), List.copyOf(kept));
        }
        if (dropped > 0) {
            once(dropped + " malformed entries left out");
        }
        JsonNode generatedAt = doc.get("generated_at");
        return new Parsed(Collections.unmodifiableMap(people),
                generatedAt != null && generatedAt.isTextual() ? generatedAt.asText() : null, null);
    }

    private void once(String what) {
        if (told.add(what)) {
            log.warn("reach file {}: {}", path, what);
        }
    }

    private static String norm(String email) {
        return jsTrim(email).toLowerCase(Locale.ROOT);
    }

    private static String jsTrim(String s) {
        return TRIM.matcher(s).replaceAll("");
    }

    private static boolean absent(JsonNode v) {
        return v == null || v.isNull();
    }

    private static String text(JsonNode v) {
        if (v == null || !v.isTextual()) {
            return null;
        }
        String raw = v.asText();
        String trimmed = jsTrim(raw);
        return !trimmed.isEmpty() && raw.length() <= 255 && !UNSAFE.matcher(trimmed).find() ? trimmed : null;
    }

    private static Integer integer(JsonNode v) {
        return v != null && v.isNumber() && v.canConvertToExactIntegral() && v.canConvertToInt() ? v.asInt() : null;
    }

    private static Integer port(JsonNode v) {
        Integer p = integer(v);
        return p != null && p >= 1 && p <= 65535 ? p : null;
    }

    /** 있는 칸이 모두 올바를 때만 행으로 남긴다 — 이 값들은 명령줄에 오른다. */
    private static ReachRow rowOf(JsonNode v) {
        if (v == null || !v.isObject()) {
            return null;
        }
        String host = text(v.get("host"));
        String address = text(v.get("address"));
        Integer p = port(v.get("port"));
        String user = absent(v.get("user")) ? null : text(v.get("user"));
        JsonNode r = v.get("route");
        String route = r != null && r.isTextual() && ROUTES.contains(r.asText()) ? r.asText() : null;
        if (host == null || address == null || p == null || route == null || (!absent(v.get("user")) && user == null)) {
            return null;
        }
        Integer tier = integer(v.get("tier"));
        JumpHost jump = null;
        if (!absent(v.get("jump"))) {
            JsonNode j = v.get("jump");
            if (!j.isObject()) {
                return null;
            }
            // jump VM 의 이름(host)은 없어도 된다 — 그 다리의 인증서가 도메인 이름으로 돌아갈 뿐. 틀린 이름은 행을 뺀다.
            String jh = absent(j.get("host")) ? null : text(j.get("host"));
            String ja = text(j.get("address"));
            Integer jp = port(j.get("port"));
            String ju = text(j.get("user"));
            if ((!absent(j.get("host")) && jh == null) || ja == null || jp == null || ju == null) {
                return null;
            }
            jump = new JumpHost(jh, ja, jp, ju);
        }
        if ("jump".equals(route) && jump == null) {
            return null;
        }
        List<JumpTarget> targets = null;
        if (!absent(v.get("targets"))) {
            if (!v.get("targets").isArray()) {
                return null;
            }
            List<JumpTarget> list = new ArrayList<>();
            for (JsonNode t : v.get("targets")) {
                String ta = t.isObject() ? text(t.get("address")) : null;
                Integer tp = t.isObject() ? port(t.get("port")) : null;
                if (ta == null || tp == null) {
                    return null;
                }
                // 이름은 보여 주기만 한다 — 틀린 이름은 행이 아니라 이름을 뺀다.
                JsonNode n = t.get("name");
                String tn = n != null && n.isTextual() && !jsTrim(n.asText()).isEmpty() && n.asText().length() <= 64
                        && !CONTROL.matcher(n.asText()).find() ? jsTrim(n.asText()) : null;
                list.add(new JumpTarget(ta, tp, tn));
            }
            targets = List.copyOf(list);
        }
        String agentUser = absent(v.get("agent_user")) ? null : text(v.get("agent_user"));
        if (!absent(v.get("agent_user")) && agentUser == null) {
            return null;
        }
        return new ReachRow(host, address, p, user, route, tier, jump, targets, agentUser);
    }
}
