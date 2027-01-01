package com.daquv.quvi.service.sql;

import com.daquv.quvi.service.DbSourceService;
import com.daquv.quvi.dto.connectivity.ConnectivityTestResult;
import com.daquv.quvi.entity.DbSource;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.repository.DbSourceRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.util.List;

/**
 * DB Source 테스트 — transport(JDBC/BigQuery/Salesforce/PROXY)별로 적절한 executor 에 위임해 trivial 왕복
 * (dialect 별 probe 질의)을 시도하고 {@link ConnectivityTestResult} 를 반환한다.
 *
 * <p>설정 화면(TUI {@code /db}, admin API)에서 Agent을 돌리지 않고 config-time 에 "실제로 붙는가"
 * 를 즉시 확인하기 위한 진단 경로. 영속화 없음. 각 executor 의 실행 로직을 그대로 재사용하며
 * (JDBC 는 캐시를 건드리지 않는 짧은 타임아웃 throwaway 풀), 실패는 예외를 잡아 근본 원인 메시지로 변환한다.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class ConnectionTester {

    private final DbSourceRepository dbConnectionRepository;
    private final JdbcTemplateResolver jdbcTemplateResolver;
    private final BigQueryService bigQueryService;
    private final SalesforceService salesforceService;
    private final ProxyService proxyService;

    /**
     * 편집분을 저장된 DbSource 위에 얹어 테스트한다(오버로드 셋 중 <b>병합하는</b> 것).
     * 편집 화면이 비밀번호를 마스킹해 돌려보내므로 pw 가 blank/마스킹 값이면 저장된
     * 값을 쓰고, 새로 입력했으면 그 값으로 검증한다. 이 병합 규칙은
     * {@code DbSourceService.updateConnection} 의 저장 병합과 <b>동일해야 한다</b>.
     *
     * @param edited id 없는 transient DbSource
     * @param dbConnectionId null 이면 병합 없이 edited 만 테스트
     */
    public ConnectivityTestResult test(DbSource edited, Long dbConnectionId, String userId) {
        if (edited == null) {
            return test(dbConnectionId, userId);
        }
        if (dbConnectionId != null) {
            DbSource stored = dbConnectionRepository.findById(dbConnectionId).orElse(null);
            if (stored != null) {
                // 보내지 않은 연결 방식은 저장된 값 그대로다 — 같은 대상 판정과 테스트 모두 저장과 같은 병합에서 나와야 한다.
                if (edited.getConnectionType() == null) {
                    edited.setConnectionType(stored.getConnectionType());
                }
                DbSourceService.normalizeSalesforceCoordinate(edited);
                String pw = edited.getDbUserPw();
                if (DbSourceService.keepsStoredPassword(pw)) {
                    if (edited.usesFilePathCoordinate()) {
                        // 파일 경로가 좌표면 저장 병합이 자격증명 칸을 비운다 — 다시 묻지도, 저장된 값을 얹지도 않는다.
                        edited.setDbUserPw(null);
                    } else if (!stored.sameTarget(edited)) {
                        return ConnectivityTestResult.fail(DbSourceService.RETYPE_PASSWORD, 0);
                    } else {
                        // stored 는 detached(짧은 read tx 후) — 값만 읽어 edited 에 복사, stored 는 미변경.
                        edited.setDbUserPw(stored.getDbUserPw());
                    }
                }
            }
        }
        return test(edited, userId);
    }

    /** id 로 로드 — 마스킹 없는 복호화 credential 로 테스트한다. */
    public ConnectivityTestResult test(Long dbConnectionId, String userId) {
        if (dbConnectionId == null) {
            return ConnectivityTestResult.fail("연결 id 가 없습니다.", 0);
        }
        DbSource conn = dbConnectionRepository.findById(dbConnectionId).orElse(null);
        if (conn == null) {
            return ConnectivityTestResult.fail("DbSource not found: " + dbConnectionId, 0);
        }
        return test(conn, userId);
    }

    /**
     * 주어진 객체를 <b>병합 없이</b> 그대로 테스트한다 — 저장 전 create 흐름에서 입력값
     * (비밀번호 포함)을 바로 검증하는 경로.
     */
    public ConnectivityTestResult test(DbSource conn, String userId) {
        if (conn == null || conn.getDbType() == null) {
            return ConnectivityTestResult.fail("DB 타입이 지정되지 않았습니다.", 0);
        }
        long start = System.nanoTime();
        try {
            // 저장과 같은 판정·문구로 먼저 거절한다 — 안 그러면 드라이버가 없는 종류는 풀을 만들다
            // "Failed to load driver class …" 같은 드라이버 원문으로 실패한다.
            DbSourceService.validateReachable(conn);
            List<String> warnings = List.of();
            switch (conn.transport()) {
                case JDBC -> {
                    List<String> found = jdbcTemplateResolver.testConnection(conn);
                    if (found != null) warnings = found;
                }
                case BIGQUERY -> warnings = bigQueryService.testConnection(conn);
                case SALESFORCE -> {
                    // Salesforce 의 실패 문구는 원인(HTTP 응답)에서 코드·설명을 뽑고 고칠 곳까지 적은 것이다 — 아래의 가장 깊은
                    // 원인을 보이면 그 안내가 빠지고 token 주소와 응답 원문이 대신 보인다.
                    try {
                        warnings = salesforceService.testConnection(conn);
                    } catch (BusinessException e) {
                        log.info("연결 테스트 실패 (type={}): {}", conn.getDbType(), e.getMessage());
                        return ConnectivityTestResult.fail(e.getMessage(), ConnectivityTestResult.elapsedMs(start));
                    }
                }
                case PROXY -> proxyService.probe(conn, userId);
                // transport 추가 시 여기서 즉시 터져 silent "성공"(미테스트)을 막는다.
                default -> throw new UnsupportedOperationException(
                        "지원하지 않는 transport: " + conn.transport());
            }
            return warnings.isEmpty()
                    ? ConnectivityTestResult.ok(ConnectivityTestResult.elapsedMs(start))
                    : ConnectivityTestResult.ok(String.join(" ", warnings), ConnectivityTestResult.elapsedMs(start));
        } catch (Exception e) {
            log.info("연결 테스트 실패 (type={}, transport={}): {}",
                    conn.getDbType(), conn.transport(), e.getMessage());
            return ConnectivityTestResult.error(e, ConnectivityTestResult.elapsedMs(start));
        }
    }
}
