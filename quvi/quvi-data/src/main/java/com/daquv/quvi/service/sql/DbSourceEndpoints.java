package com.daquv.quvi.service.sql;

import java.net.URI;
import java.sql.SQLException;
import java.sql.SQLNonTransientConnectionException;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.function.Function;

import javax.sql.DataSource;

import com.daquv.quvi.client.egress.EndpointCandidates;
import com.daquv.quvi.client.egress.EndpointHealth;
import com.daquv.quvi.entity.DbSource;
import com.daquv.quvi.entity.DbType;
import com.google.cloud.bigquery.BigQueryException;

import lombok.extern.slf4j.Slf4j;

/**
 * 직결 DB Source(JDBC·BigQuery)의 host 칸 해석 — JDBC 는 서버를 쉼표·공백으로 여럿 적으면 이중화이고 후보는 {@code host} 또는
 * {@code host:port}(port 를 안 쓰면 port 칸 값)다. BigQuery 는 host 칸의 http(s) 주소가 Google 기본 endpoint 대신 쓸 endpoint
 * (private endpoint 등)이고, 여럿이면 이중화다.
 *
 * <p>불변: JDBC 는 후보가 하나뿐이거나 읽을 수 없으면 "이중화 아님"이라 기존 경로가 한 글자도 달라지지 않는다. JDBC 서버는 HTTP 가
 * 아니라 연결만 점검하고({@link EndpointHealth#TCP_SCHEME}), BigQuery endpoint 는 HTTP 서버라 다른 HTTP 후보와 같이 점검한다 —
 * 점검에 살아 있어도 질의를 받는다는 뜻은 아니라서 실제로 여는 쪽({@link #openFirst})이 연결·검증 질의에 실패하면 그 후보를 건너뛰고
 * 다음으로 간다.
 */
@Slf4j
public final class DbSourceEndpoints {

    /** {@code url} 은 BigQuery endpoint 일 때만 있다. */
    public record Target(String host, int port, String url) {
        public String probeKey() {
            return url != null ? EndpointCandidates.originOf(url) : EndpointHealth.TCP_SCHEME + host + ":" + port;
        }
    }

    public record Opened<T>(Target target, T value) {}

    private DbSourceEndpoints() {
    }

    /** 이중화(또는 BigQuery 의 endpoint 지정)로 읽히는 후보들. 아니면 빈 목록. */
    public static List<Target> targets(DbSource conn) {
        String host = conn.getHost();
        // Salesforce 의 host 는 공인 instance 주소 하나다 — 이중화 후보를 고를 일이 없다.
        if (host == null || conn.isProxy() || conn.usesFilePathCoordinate() || conn.getDbType() == null
                || conn.getDbType() == DbType.SNOWFLAKE || conn.getDbType() == DbType.SALESFORCE
                || JdbcDialectConfig.usesSnowflakeKeyFile(conn)) {
            return List.of();
        }
        List<Target> targets = new ArrayList<>();
        if (conn.isBigQuery()) {
            // host 칸이 원래 쓰이지 않았다 — 옛 값(placeholder 등)이 endpoint 로 읽혀 접속을 깨지 않도록, 칸의 모든 값이 http(s)
            // 주소일 때만 읽는다. 하나만 적어도 private endpoint 지정이다.
            for (String token : EndpointCandidates.parse(host)) {
                Target target = bigQueryTarget(token);
                if (target == null) {
                    return List.of();
                }
                targets.add(target);
            }
            return targets;
        }
        if (!hasSeparator(host.strip())) {
            return List.of();
        }
        for (String token : EndpointCandidates.parse(host)) {
            Target target = jdbcTarget(token, conn.getPort());
            if (target == null) {
                return List.of();
            }
            targets.add(target);
        }
        return targets.size() > 1 ? targets : List.of();
    }

    /** 시도할 순서 — 살아 있다고 판단한 후보가 앞이다. 이중화가 아니면 빈 목록. */
    public static List<Target> ordered(DbSource conn) {
        List<Target> targets = targets(conn);
        if (targets.isEmpty()) {
            return targets;
        }
        List<String> keys = EndpointHealth.shared().order(targets.stream().map(Target::probeKey).toList());
        return keys.stream().map(key -> targets.stream().filter(t -> t.probeKey().equals(key)).findFirst().orElseThrow())
                .toList();
    }

    /** 지금 쓸 후보 — 살아 있다고 판단한 첫 후보. 이중화가 아니면 {@code null}. */
    public static Target preferred(DbSource conn) {
        List<Target> ordered = ordered(conn);
        return ordered.isEmpty() ? null : ordered.get(0);
    }

    /** 실행 경로 지문의 한 칸 — 쓸 후보가 바뀌면 경로가 다시 만들어진다. 이중화가 아니면 {@code null}. */
    public static String preferredKey(DbSource conn) {
        Target preferred = preferred(conn);
        return preferred == null ? null : preferred.probeKey();
    }

    /**
     * 경로가 {@code bound} 에 묶여 있어도 되는지를 가르는 값 — 적은 순서에서 {@code bound} 까지 후보마다 살아 있다는 판단. 묶을 때와
     * 달라졌으면 묶인 서버가 죽었거나 앞 서버가 살아 돌아온 것이라 다시 연다. {@code bound} 가 {@code null}(이중화 아님)이면
     * {@code null}.
     */
    public static String bindingOf(DbSource conn, Target bound) {
        if (bound == null) {
            return null;
        }
        StringBuilder states = new StringBuilder();
        for (Target target : targets(conn)) {
            states.append(target.probeKey()).append(EndpointHealth.shared().isUp(target.probeKey()) ? "=up;" : "=down;");
            if (target.probeKey().equals(bound.probeKey())) {
                return states.toString();
            }
        }
        return null;
    }

    /**
     * 후보를 앞에서부터 열어 처음 성공한 것을 돌려준다. 실패한 후보는 제외로 알리고 다음으로 간다 — 모두 실패하면 마지막 예외를
     * 던진다. 이중화가 아니면 {@code open(null)} 한 번이다(기존 경로 그대로).
     */
    public static <T> Opened<T> openFirst(DbSource conn, Function<Target, T> open) {
        List<Target> ordered = ordered(conn);
        if (ordered.isEmpty()) {
            return new Opened<>(null, open.apply(null));
        }
        RuntimeException last = null;
        for (Target target : ordered) {
            try {
                return new Opened<>(target, open.apply(target));
            } catch (RuntimeException e) {
                // 다음 후보로는 어떤 실패든 넘어가지만, 죽은 것으로 표시하는 것은 서버에 닿지 못한(또는 502·503·504 로 답한) 실패뿐이다
                // — 인증·DB 이름이 틀린 실패는 서버가 산 채로 답한 것이다.
                observeFailure(target, e);
                log.warn("DB Source {} 의 후보 {}:{} 에 열지 못해 다음 후보로 간다: {}", conn.getId(), target.host(), target.port(),
                        e.getClass().getSimpleName());
                last = e;
            }
        }
        throw last;
    }

    /**
     * 후보에 묶인 풀의 접속 획득을 생존 판단에 알리도록 감싼다 — 같은 서버로 풀을 여는 곳이 여럿이어도 모두 이것을 지나야 판단이 한쪽
     * 실패만 놓치지 않는다. {@code target} 이 {@code null}(이중화 아님)이면 풀을 그대로 돌려준다.
     */
    public static DataSource observed(DataSource pool, Target target) {
        return target == null ? pool : new EndpointHealthDataSource(pool, target);
    }

    /** 이 후보로 가던 질의가 연결 단계에서 실패했다 — 제외로 알린다(SQLSTATE 08 계열·연결 예외·BigQuery endpoint 의 502/503/504). */
    public static void observeFailure(Target target, Throwable cause) {
        if (target == null) {
            return;
        }
        if (EndpointHealth.isUnreachable(cause) || isConnectionFailure(cause)) {
            EndpointHealth.shared().reportFailure(target.probeKey());
            return;
        }
        Integer status = httpStatusOf(cause);
        if (status != null) {
            EndpointHealth.shared().observeStatus(target.probeKey(), status);
        }
    }

    public static void observeSuccess(Target target) {
        if (target != null) {
            EndpointHealth.shared().reportSuccess(target.probeKey());
        }
    }

    // BigQuery client 는 HTTP 답을 BigQueryException 의 code 로 싣는다 — 0 은 HTTP 답이 아니다(job 오류·전송 실패).
    private static Integer httpStatusOf(Throwable cause) {
        for (Throwable t = cause; t != null; t = t.getCause() == t ? null : t.getCause()) {
            if (t instanceof BigQueryException bq && bq.getCode() > 0) {
                return bq.getCode();
            }
        }
        return null;
    }

    private static boolean isConnectionFailure(Throwable cause) {
        for (Throwable t = cause; t != null; t = t.getCause() == t ? null : t.getCause()) {
            // SQLTransientConnectionException 은 종류만으로 세지 않는다 — 풀이 꽉 차 빌리기를 기다리다 시간이 다 된 것도 이것이라(원인
            // 없음·SQLSTATE 없음) 바쁘지만 산 서버가 죽은 것으로 보인다. 풀이 연 연결이 실제로 실패했다면 그 실패가 원인과 08 SQLSTATE 로
            // 실려 온다.
            if (t instanceof SQLNonTransientConnectionException) {
                return true;
            }
            if (t instanceof SQLException sql && sql.getSQLState() != null && sql.getSQLState().startsWith("08")) {
                return true;
            }
        }
        return false;
    }

    private static boolean hasSeparator(String host) {
        return host.chars().anyMatch(c -> c == ',' || Character.isWhitespace(c));
    }

    private static Target jdbcTarget(String token, Integer defaultPort) {
        String host = token;
        Integer port = defaultPort;
        int colon = token.lastIndexOf(':');
        boolean bracketedV6 = token.startsWith("[") && token.contains("]");
        if (colon > 0 && (bracketedV6 ? colon > token.indexOf(']') : token.indexOf(':') == colon)) {
            String tail = token.substring(colon + 1);
            if (tail.chars().allMatch(Character::isDigit) && !tail.isEmpty()) {
                host = token.substring(0, colon);
                port = Integer.parseInt(tail);
            }
        }
        if (host.isEmpty() || port == null || port <= 0) {
            return null;
        }
        return new Target(host, port, null);
    }

    private static Target bigQueryTarget(String token) {
        String lower = token.toLowerCase(Locale.ROOT);
        if (!lower.startsWith("http://") && !lower.startsWith("https://")) {
            return null;
        }
        try {
            URI uri = URI.create(token);
            if (uri.getHost() == null) {
                return null;
            }
            int port = uri.getPort() > 0 ? uri.getPort() : "https".equals(uri.getScheme().toLowerCase(Locale.ROOT)) ? 443 : 80;
            return new Target(uri.getHost(), port, token);
        } catch (IllegalArgumentException e) {
            return null;
        }
    }
}
