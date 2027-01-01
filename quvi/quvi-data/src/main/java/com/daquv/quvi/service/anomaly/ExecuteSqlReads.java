package com.daquv.quvi.service.anomaly;

import com.daquv.quvi.entity.User;
import com.daquv.quvi.repository.AuditLogQueryRepository;
import com.daquv.quvi.repository.UserRepository;
import com.daquv.quvi.service.SettingService;
import com.daquv.quvi.util.InListChunks;
import com.daquv.quvi.util.ProductZone;
import org.springframework.stereotype.Component;

import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 데이터 표면이 받은 읽기 {@code ExecuteSql} 요청을 규칙 점검의 질의로 읽는다 — Audit Log 의 한 줄이 질의 하나다(AW-I4).
 *
 * <p>줄은 거기 적힌 Universe 의 것이다 — 그 사람이 뒤에 지워지거나 옮겨 가도 남는다. Universe 가 적히지 않은 옛 줄만 지금 그 Universe 에
 * 서는 사람의 것으로 읽는다.
 *
 * <p>함정: 줄에는 SQL 이 요청 요약({@code name=value} 을 공백으로 이은 글)으로만 있어 {@code sql} 값의 끝을 다음 인자 이름으로
 * 가른다 — 모르는 인자 뒤에서는 그 인자가 SQL 에 붙는다(지문과 테이블이 어긋날 뿐 세는 수는 같다). 요약이 길어 잘린 SQL 은 테이블 없이 센다.
 */
@Component
public class ExecuteSqlReads {

    // ExecuteSql 이 받는 SQL 말고 줄에 같이 오는 인자 이름 — sql 값의 끝이다.
    private static final Pattern SQL_START = Pattern.compile("(?:^|\\s)sql=");
    private static final Pattern NEXT_ARGUMENT = Pattern.compile(
            "\\s(?:resultIndex|offset|load|workflowId|conversationTriggerId|starterCheck|inquiryPurpose\\w*)=");

    private final AuditLogQueryRepository auditLog;
    private final UserRepository userRepository;
    private final SettingService settingService;
    // 줄은 고쳐 쓰지 않으니 한 번 읽은 줄의 지문과 테이블은 다시 읽지 않는다 — 창 밖으로 나간 줄은 다음 점검에서 버려 창 크기에 묶인다.
    private final Map<Long, Map<Long, Read>> remembered = new ConcurrentHashMap<>();

    public ExecuteSqlReads(AuditLogQueryRepository auditLog, UserRepository userRepository, SettingService settingService) {
        this.auditLog = auditLog;
        this.userRepository = userRepository;
        this.settingService = settingService;
    }

    /** 줄을 읽지 않는 것 — 질의가 turn 에서만 오는 점검을 시험할 때 쓴다. */
    static ExecuteSqlReads none() {
        return new ExecuteSqlReads(null, null, null);
    }

    private record Read(Optional<String> key, AnomalyWatchService.SqlTables sql) {
    }

    /**
     * 그 Universe 의 사람이 {@code [from, until)} 에 보낸 읽기 {@code ExecuteSql} 요청 — 오래된 순. 시각은 서버 벽시계를 {@code serverZone}
     * 에서 KST 로 옮긴 것이다. 점검이 꺼진 Universe 는 {@link #forget} 으로 기억을 버린다.
     *
     * @param excludedUserKeys {@link AnomalyRules#excludedUserKeys} 의 꼴 — 이 사람들의 줄은 읽지 않는다
     * @param rules            꺼진 규칙이 쓰는 값(지문·테이블)은 읽지 않는다
     */
    public List<AnomalyDetector.Turn> reads(Long universeId, LocalDateTime from, LocalDateTime until, ZoneId serverZone,
                                            List<String> excludedUserKeys, AnomalyRules rules, int max) {
        if (auditLog == null) return List.of();
        List<String> actors = actorsOf(universeId, excludedUserKeys);
        List<Object[]> lines = InListChunks.query(actors, chunk -> auditLog.executeSqlReads(chunk, from, until));
        lines.addAll(auditLog.executeSqlReadsIn(universeId, excludedUserKeys, from, until));
        lines.sort(Comparator.comparing((Object[] l) -> (LocalDateTime) l[2]).thenComparing(l -> (Long) l[0]));
        List<Object[]> window = lines.size() > max ? lines.subList(0, max) : lines;

        Map<Long, Read> before = remembered.getOrDefault(universeId, Map.of());
        Map<Long, Read> next = new HashMap<>();
        List<AnomalyDetector.Turn> turns = new ArrayList<>(window.size());
        for (Object[] line : window) {
            String sql = sqlOf((String) line[3]);
            // 이어 읽기(sql 이 없거나 빈 호출)는 질의가 아니다.
            if (sql == null) continue;
            Long id = (Long) line[0];
            Read read = before.get(id);
            if (read == null) {
                read = new Read(Optional.ofNullable(AnomalyDetector.questionKey(sql)), AnomalyWatchService.SqlTables.of(sql));
            }
            next.put(id, read);
            turns.add(new AnomalyDetector.Turn((String) line[1], null, null,
                    ProductZone.fromServerClock((LocalDateTime) line[2], serverZone),
                    rules.getRepeat().isEnabled() ? read.key().orElse(null) : null,
                    rules.getPattern().isEnabled() ? read.sql().tables() : Set.of()));
        }
        remembered.put(universeId, next);
        return turns;
    }

    /**
     * 화면의 질의 수에 드는 읽기 — {@link #reads} 와 같은 줄을 사용자별로 센 {@code (userId, Long 수)} — 같은 사람이 두 번 올 수 있다. turn 의 수처럼
     * 제외 대상도 들고, 상한이 없다.
     *
     * @param userId null 이면 그 Universe 의 모든 사람
     */
    public List<Object[]> countByUser(Long universeId, LocalDateTime from, LocalDateTime until, String userId) {
        if (auditLog == null) return List.of();
        List<Object[]> counts = InListChunks.query(countedActors(universeId, userId),
                chunk -> auditLog.countExecuteSqlReadsByActor(chunk, from, until));
        counts.addAll(auditLog.countExecuteSqlReadsByActorIn(universeId, userId, from, until));
        return counts;
    }

    /** {@link #countByUser} 의 줄을 시(時)별로 센 {@code (년, 월, 일, 시, Long 수)}, KST — 같은 시가 여러 번 올 수 있다. */
    public List<Object[]> countByHour(Long universeId, LocalDateTime from, LocalDateTime until, String userId) {
        if (auditLog == null) return List.of();
        List<Object[]> counts = InListChunks.query(countedActors(universeId, userId),
                chunk -> auditLog.countExecuteSqlReadsByHour(chunk, from, until));
        counts.addAll(auditLog.countExecuteSqlReadsByHourIn(universeId, userId, from, until));
        return counts;
    }

    private List<String> countedActors(Long universeId, String userId) {
        List<String> actors = actorsOf(universeId, List.of());
        return userId == null ? actors : actors.stream().filter(userId::equals).toList();
    }

    public void forget(Long universeId) {
        remembered.remove(universeId);
    }

    /** 지금 이 Universe 에 서는 사람 — 배정이 빈 사람은 배포 기본 Universe 에 선다. 제외 대상은 뺀다. */
    private List<String> actorsOf(Long universeId, List<String> excludedUserKeys) {
        List<User> users = new ArrayList<>(userRepository.findLiveByUniverseId(universeId));
        if (universeId.equals(settingService.deploymentDefaultUniverseId())) {
            users.addAll(userRepository.findLiveUnassigned());
        }
        return users.stream().map(User::getUserId)
                .filter(id -> id != null && !excludedUserKeys.contains(AnomalyRules.userKey(id))).distinct().toList();
    }

    /** @return 요약에 실린 SQL, {@code sql} 인자가 없거나 비었거나 null 이면 null */
    static String sqlOf(String summary) {
        if (summary == null) return null;
        Matcher start = SQL_START.matcher(summary);
        if (!start.find()) return null;
        String rest = summary.substring(start.end());
        Matcher end = NEXT_ARGUMENT.matcher(rest);
        String sql = (end.find() ? rest.substring(0, end.start()) : rest).strip();
        // 줄은 null 인 인자를 글자 null 로 적는다.
        return sql.isEmpty() || sql.equals("null") || sql.startsWith("null ") ? null : sql;
    }
}
