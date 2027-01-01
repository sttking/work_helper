package com.daquv.quvi.util;

import com.daquv.quvi.entity.DbType;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * DbSource 를 사람에게 가리켜 보이는 한 줄 — 접속 좌표를 URL 모양으로 조합한다.
 *
 * <p><b>표시 전용이다. 접속에 쓰지 않는다.</b> 실행이 쓰는 접속 서술자는
 * {@code JdbcTemplateResolver} 가 따로 만들고 문법도 다르며(`jdbc:oracle:thin:@…`), 위임(PROXY)
 * transport 에는 아예 없다. 이 문자열을 파싱해 접속 경로로 되먹이면 그 경로에서 조용히 깨진다.
 *
 * <p>이 값은 저장하지 않는다 — 좌표에서 매번 조합하므로 늘 현재다.
 *
 * <p>독자가 둘이라 라벨도 둘이다: 배선을 다루는 운영자는 {@link #labels}(좌표 전체), 고객 화면은
 * {@link #customerLabels}(이름만). 고객 표면에 {@link #labels} 를 흘리지 말 것 — 그 한 줄이 배포
 * 토폴로지다.
 */
public final class DbSourceDisplay {

    private DbSourceDisplay() {
    }

    /**
     * 접속 좌표 한 벌. {@code schemaName} 은 기본 라벨에 안 들어가고 {@link #labels} 의 중복 해소에만 쓰인다.
     */
    public record Coordinate(DbType dbType, String host, Integer port,
                             String databaseName, String sid, String schemaName) {
    }

    /**
     * 계약: 빈 슬롯은 인쇄하지 않고 접는다 — {@code ://null:0/} 이 보이는 순간 라벨의 신뢰가 끝난다.
     */
    public static String url(Coordinate c) {
        if (c == null) return "";
        // scheme 은 dialect() 토큰이 아니라 db_type 이름이다 — dialect 토큰은 Redshift·Tibero·MariaDB 를
        // 각각 postgres·oracle·mysql 로 뭉개므로 서로 다른 소스가 같은 이름으로 보인다.
        String scheme = c.dbType() == null ? "db" : c.dbType().name().toLowerCase(Locale.ROOT);
        String path = pathSlot(c);
        String host = trimmed(c.host());

        if (host == null) {
            // 위임 transport·BigQuery·파일 기반은 주소 슬롯이 빈다. 파일 경로는 그대로 path 라
            // `duckdb:///data/wh.duckdb` 처럼 authority 없는 모양이 된다.
            return path == null ? scheme : scheme + "://" + path;
        }
        StringBuilder sb = new StringBuilder(scheme).append("://").append(host);
        if (c.port() != null) sb.append(':').append(c.port());
        if (path != null) sb.append('/').append(path);
        return sb.toString();
    }

    /**
     * 목록에 함께 놓일 좌표들의 라벨. 같은 줄이 둘 이상 나오는 그룹에만 기본 schema 를 덧붙여 가른다.
     *
     * <p>중복 해소를 라벨 규칙 안에 두는 이유: 화면마다 따로 붙이면 같은 소스가 화면마다 다르게 불린다.
     *
     * @return 입력과 같은 순서·같은 길이
     */
    public static List<String> labels(List<Coordinate> coordinates) {
        List<String> base = new ArrayList<>(coordinates.size());
        Map<String, Integer> counts = new HashMap<>();
        for (Coordinate c : coordinates) {
            String url = url(c);
            base.add(url);
            counts.merge(url, 1, Integer::sum);
        }
        List<String> result = new ArrayList<>(coordinates.size());
        for (int i = 0; i < coordinates.size(); i++) {
            String url = base.get(i);
            String schema = trimmed(coordinates.get(i).schemaName());
            result.add(counts.get(url) > 1 && schema != null ? url + "?schema=" + schema : url);
        }
        return result;
    }

    /**
     * 같은 목록에 놓일 좌표들의 <b>고객용</b> 이름 — DB 이름만 남기고 접속 좌표는 어떤 경우에도 넣지
     * 않는다. host·port 는 배포 토폴로지라 이 독자가 알 이유가 없다({@code /db-browse/sources}).
     *
     * <p>겹치는 이름에 schema·순번 같은 구분자를 붙이지 않는다 — 겹침은 배선을 아는 쪽의 관심사이고,
     * 고르는 항목은 라벨이 아니라 binding id 가 가른다.
     *
     * @return 입력과 같은 순서·같은 길이
     */
    public static List<String> customerLabels(List<Coordinate> coordinates) {
        List<String> result = new ArrayList<>(coordinates.size());
        for (Coordinate c : coordinates) {
            result.add(customerName(c));
        }
        return result;
    }

    private static String customerName(Coordinate c) {
        if (c == null) return "";
        String path = pathSlot(c);
        if (path != null) {
            // 파일 기반 소스의 path 는 경로다 — 파일 이름만 남긴다(`/data/wh.duckdb` → `wh.duckdb`).
            // 서버 디렉토리 구조도 이 독자가 알 이유가 없는 값이라 여기서 함께 떨어진다.
            int slash = Math.max(path.lastIndexOf('/'), path.lastIndexOf('\\'));
            return slash >= 0 && slash + 1 < path.length() ? path.substring(slash + 1) : path;
        }
        // 이름 슬롯이 비는 소스(위임 transport·BigQuery)에서도 host 로 내려가지 않는다.
        String schema = trimmed(c.schemaName());
        if (schema != null) return schema;
        return c.dbType() == null ? "db" : c.dbType().name().toLowerCase(Locale.ROOT);
    }

    private static String pathSlot(Coordinate c) {
        // sid 는 Oracle 만 database 이름 슬롯 대신 쓰는 접속 서술자다 — 실행 URL 조립과 같은 dialect·우선순위로 읽는다.
        // 다른 dialect 에 남은 sid 를 먼저 읽으면 실행이 붙는 곳과 다른 이름이 보인다.
        return c.dbType() == DbType.ORACLE ? firstPresent(c.sid(), c.databaseName()) : trimmed(c.databaseName());
    }

    private static String firstPresent(String first, String second) {
        String value = trimmed(first);
        return value != null ? value : trimmed(second);
    }

    private static String trimmed(String value) {
        if (value == null) return null;
        String trimmed = value.trim();
        return trimmed.isEmpty() ? null : trimmed;
    }
}
