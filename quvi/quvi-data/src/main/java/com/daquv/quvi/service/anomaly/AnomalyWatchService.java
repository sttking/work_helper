package com.daquv.quvi.service.anomaly;

import com.daquv.quvi.config.PublicBaseUrl;
import com.daquv.quvi.entity.AnomalyRuleType;
import com.daquv.quvi.entity.Detection;
import com.daquv.quvi.entity.DetectionStatus;
import com.daquv.quvi.entity.TextStoreEntityType;
import com.daquv.quvi.entity.Workflow;
import com.daquv.quvi.entity.WorkflowStatus;
import com.daquv.quvi.entity.WorkflowType;
import com.daquv.quvi.repository.DetectionRepository;
import com.daquv.quvi.repository.WorkflowRepository;
import com.daquv.quvi.service.TextStoreService;
import com.daquv.quvi.service.mcpevent.McpEventEvaluator;
import com.daquv.quvi.service.notification.NotificationContent;
import com.daquv.quvi.service.notification.NotificationGate;
import com.daquv.quvi.service.notification.NotificationOutcome;
import com.daquv.quvi.service.workflow.WorkflowService;
import com.daquv.quvi.sqlast.SqlAst;
import com.daquv.quvi.sqlast.dialect.Dialect;
import com.daquv.quvi.sqlast.exp.Table;
import com.daquv.quvi.util.InListChunks;
import com.daquv.quvi.util.ProductZone;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;

import java.time.Clock;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * 한 Universe 의 최근 질의 이력을 점검해 새 탐지를 알림으로 남기고, 규칙이 받는 곳을 골랐으면 Notification 문으로 넘긴다.
 *
 * <p>같은 이력을 여러 번 훑어도 안전하다 — 탐지의 {@code dedupKey} 가 같으면 다시 만들지 않는다. 그래서 점검은 어제 0시부터
 * 지금까지를 매번 다시 읽는다(자정을 넘는 시간대 규칙과 도는 도중에 닿은 기준값을 놓치지 않으려고). 시간대가 자정을 넘으면
 * 그저께 밤의 시작부터 읽는다.
 *
 * <p>함정: 질문 본문은 읽어서 지문으로만 접고 어디에도 남기지 않는다. 테이블 목록은 turn 의 첫 실행 SQL 에서 best-effort 로 뽑는다 —
 * 파싱하지 못한 turn 은 테이블 없이 센다(이상 질의 패턴만 놓치고 다른 규칙은 그대로).
 */
@Slf4j
@Service
public class AnomalyWatchService {

    static final ZoneId KST = ProductZone.ZONE;
    static final String SOURCE = "AnomalyWatch";
    static final String ACTOR = "anomaly-watch";
    // 첫 실행 항목의 SQL — Nl2sqlResultStorageService 가 쓰는 칸 이름.
    private static final String FIRST_SQL_FIELD = "exec:0:sql";
    private static final DateTimeFormatter AT = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm");
    private static final List<String> NOTIFY_COLUMNS = List.of("일시", "사용자", "유형", "걸린 이유", "심각도", "링크");
    // 질문과 첫 SQL 을 더 쓰지 않는 turn. canceled 는 빠진다 — 다른 instance 가 교체한 turn 은 취소된 뒤에도 끝까지 돌며 SQL 을 적는다.
    private static final Set<WorkflowStatus> SETTLED = EnumSet.of(WorkflowStatus.completed, WorkflowStatus.error);

    private final WorkflowRepository workflowRepository;
    private final DetectionRepository detectionRepository;
    private final AnomalyRulesStore rulesStore;
    private final TextStoreService textStore;
    private final NotificationGate gate;
    private final McpEventEvaluator evaluator;
    private final ExecuteSqlReads executeSqlReads;
    private final Clock clock;
    private final int maxTurns;
    private final int maxNotificationsPerRun;
    private final String baseUrl;
    // 점검은 창 전체를 매번 다시 읽지만(AW-I1) 끝난 turn 의 질문과 SQL 은 바뀌지 않는다 — 10분마다 창의 본문을 다시 읽고 SQL 을
    // 다시 파싱하지 않도록 Universe 마다 지난 창의 끝난 turn 만 기억한다. 창 밖으로 나간 turn 은 다음 점검에서 버려 창 크기에 묶이고,
    // 재기동하면 비어 첫 점검이 다시 채운다.
    private final Map<Long, Map<String, Optional<String>>> questionKeys = new ConcurrentHashMap<>();
    private final Map<Long, Map<String, SqlTables>> tableSets = new ConcurrentHashMap<>();

    @Autowired
    public AnomalyWatchService(WorkflowRepository workflowRepository, DetectionRepository detectionRepository,
                               AnomalyRulesStore rulesStore, TextStoreService textStore, NotificationGate gate,
                               McpEventEvaluator evaluator, ExecuteSqlReads executeSqlReads,
                               @Value("${quvi.anomaly-watch.max-turns:20000}") int maxTurns,
                               @Value("${quvi.anomaly-watch.max-notifications-per-run:20}") int maxNotificationsPerRun,
                               PublicBaseUrl publicBaseUrl) {
        this(workflowRepository, detectionRepository, rulesStore, textStore, gate, evaluator, executeSqlReads,
                Clock.system(KST), maxTurns, maxNotificationsPerRun, publicBaseUrl);
    }

    AnomalyWatchService(WorkflowRepository workflowRepository, DetectionRepository detectionRepository,
                        AnomalyRulesStore rulesStore, TextStoreService textStore, NotificationGate gate,
                        McpEventEvaluator evaluator, Clock clock, int maxTurns, int maxNotificationsPerRun,
                        PublicBaseUrl publicBaseUrl) {
        this(workflowRepository, detectionRepository, rulesStore, textStore, gate, evaluator, ExecuteSqlReads.none(), clock,
                maxTurns, maxNotificationsPerRun, publicBaseUrl);
    }

    AnomalyWatchService(WorkflowRepository workflowRepository, DetectionRepository detectionRepository,
                        AnomalyRulesStore rulesStore, TextStoreService textStore, NotificationGate gate,
                        McpEventEvaluator evaluator, ExecuteSqlReads executeSqlReads, Clock clock, int maxTurns,
                        int maxNotificationsPerRun, PublicBaseUrl publicBaseUrl) {
        this.workflowRepository = workflowRepository;
        this.detectionRepository = detectionRepository;
        this.rulesStore = rulesStore;
        this.textStore = textStore;
        this.gate = gate;
        this.evaluator = evaluator;
        this.executeSqlReads = executeSqlReads;
        this.clock = clock;
        this.maxTurns = Math.max(100, maxTurns);
        this.maxNotificationsPerRun = Math.max(0, maxNotificationsPerRun);
        this.baseUrl = publicBaseUrl.value();
    }

    /** @return 이번 점검이 새로 만든 탐지 수 */
    public int scan(Long universeId) {
        AnomalyRules rules = rulesStore.loadEffective(universeId);
        if (!rules.isEnabled()) {
            questionKeys.remove(universeId);
            tableSets.remove(universeId);
            executeSqlReads.forget(universeId);
            return 0;
        }
        LocalDateTime now = LocalDateTime.now(clock);
        LocalDateTime since = now.toLocalDate().minusDays(1).atStartOfDay();
        // 자정을 넘는 시간대면 그저께 밤이 시작한 시각부터 읽는다 — 어제 0시부터면 그 밤의 새벽만 보여, 이미 선 탐지의 수를
        // 줄여 다시 쓴다. 그 앞 몇 시간으로는 그저께 하루를 다 못 세므로 다른 규칙의 그저께 탐지는 아래에서 버린다.
        AnomalyRules.OffHours offHours = rules.getOffHours();
        LocalDateTime readFrom = offHours.isEnabled() && offHours.getStartHour() > offHours.getEndHour()
                ? since.minusDays(1).withHour(offHours.getStartHour()) : since;
        // 꺼져 있던 동안의 turn 은 다시 켜도 세지 않는다 — 켠 직후의 점검이 어제 0시부터 읽으면 감시하지 않기로 했던 이력이 탐지로 선다.
        if (rules.getEnabledAt() != null && rules.getEnabledAt().isAfter(readFrom)) readFrom = rules.getEnabledAt();
        ZoneId serverZone = ZoneId.systemDefault();
        LocalDateTime from = ProductZone.toServerClock(readFrom, serverZone);
        LocalDateTime until = ProductZone.toServerClock(now.plusMinutes(1), serverZone);
        // 제외 대상(사람의 조회가 아닌 계정 — 서비스 계정 등)은 조회에서 뺀다 — 읽은 뒤에 거르면 많이 묻는 제외 계정의 turn 이 상한을
        // 채워 사람의 가장 새로운 turn 이 밀려난다.
        List<String> excluded = rules.excludedUserKeys();
        List<Workflow> workflows = excluded.isEmpty()
                ? workflowRepository.findUserTurns(universeId, from, until, WorkflowType.USER_QUESTION,
                        PageRequest.of(0, maxTurns))
                : workflowRepository.findUserTurnsExcluding(universeId, from, until, WorkflowType.USER_QUESTION,
                        excluded, PageRequest.of(0, maxTurns));
        // 조회는 오래된 순이라 상한에 닿으면 가장 새로운 turn 이 빠진다 — 그 turn 은 창이 지나가기 전까지 어떤 규칙에도 보이지 않는다.
        // 기록하지 않으면 그 공백이 조용하다.
        if (workflows.size() >= maxTurns) {
            log.warn("이상 징후 점검의 turn 상한에 닿았다 — 이 창의 가장 새로운 turn 이 점검에서 빠진다 - universeId: {}, maxTurns: {}, readFrom: {}",
                    universeId, maxTurns, readFrom);
        }
        // 데이터 표면이 받은 읽기 ExecuteSql 도 질의다 — quvi-data 의 turn 이 없는 대화(quring)의 조회가 여기서 들어온다.
        List<AnomalyDetector.Turn> reads = executeSqlReads.reads(universeId, from, until, serverZone, excluded, rules,
                maxTurns);
        if (reads.size() >= maxTurns) {
            log.warn("이상 징후 점검의 조회 상한에 닿았다 — 이 창의 가장 새로운 조회가 점검에서 빠진다 - universeId: {}, maxTurns: {}, readFrom: {}",
                    universeId, maxTurns, readFrom);
        }
        if (workflows.isEmpty() && reads.isEmpty()) return 0;

        List<AnomalyDetector.Turn> turns = turnsOf(universeId, workflows, rules, serverZone);
        turns.addAll(reads);
        List<AnomalyDetector.Finding> findings = AnomalyDetector.detect(turns, rules).stream()
                .filter(f -> f.type() == AnomalyRuleType.OFF_HOURS || !f.occurredAt().isBefore(since)).toList();
        if (findings.isEmpty()) return 0;

        Map<String, Detection> existing = new HashMap<>();
        for (Detection a : InListChunks.query(
                findings.stream().map(AnomalyDetector.Finding::dedupKey).toList(),
                chunk -> detectionRepository.findByDedupKeys(universeId, chunk))) {
            existing.putIfAbsent(a.getDedupKey(), a);
        }
        List<Detection> created = new ArrayList<>();
        for (AnomalyDetector.Finding f : findings) {
            Detection known = existing.get(f.dedupKey());
            if (known != null) {
                refresh(known, f);
                continue;
            }
            try {
                created.add(detectionRepository.saveAndFlush(Detection.builder()
                        .universeId(universeId).userId(f.userId()).ruleType(f.type()).severity(f.severity())
                        .status(DetectionStatus.OPEN).occurredAt(f.occurredAt()).detectedAt(now)
                        .reason(truncate(f.reason())).workflowId(f.workflowId()).sessionId(f.sessionId())
                        .dedupKey(f.dedupKey()).build()));
            } catch (DataIntegrityViolationException raced) {
                // 다른 instance 가 먼저 만들었다 — 같은 탐지다.
                log.debug("[anomaly-watch] 이미 만들어진 탐지 (universeId={}, key={})", universeId, f.dedupKey());
            }
        }
        notifyRecipient(universeId, rules, created);
        if (!created.isEmpty()) {
            log.info("[anomaly-watch] universeId={} 새 탐지 {}건", universeId, created.size());
        }
        return created.size();
    }

    // 같은 탐지는 다시 만들지 않지만(AW-I1) 수와 등급은 그 날(밤)의 turn 이 쌓이는 대로 따라간다 — 처음 본 점검에서 굳히면 등급은
    // 한 점검 간격에 들어온 turn 수만 재고, 대시보드·정렬·알림이 가장 심한 경우를 낮춰 말한다. 상태와 검토는 건드리지 않는다 — 읽어 둔 엔티티를 save 하면 그 사이 운영자가 바꾼 상태를 옛 값으로 덮으므로 두 칸만 갱신한다.
    private void refresh(Detection known, AnomalyDetector.Finding f) {
        boolean raised = f.severity().ordinal() > known.getSeverity().ordinal();
        String reason = truncate(f.reason());
        if (!raised && Objects.equals(reason, known.getReason())) return;
        detectionRepository.updateSeverityAndReason(known.getDetectionId(), raised ? f.severity() : known.getSeverity(), reason);
    }

    private List<AnomalyDetector.Turn> turnsOf(Long universeId, List<Workflow> workflows, AnomalyRules rules,
                                               ZoneId serverZone) {
        Map<String, Optional<String>> questions = Map.of();
        if (rules.getRepeat().isEnabled()) {
            questions = remembered(questionKeys, universeId, workflows, ids -> {
                Map<String, String> read = textStore.readBatch(TextStoreEntityType.WORKFLOW, ids,
                        WorkflowService.INPUT_QUESTION_FIELD);
                Map<String, Optional<String>> keys = new HashMap<>();
                ids.forEach(id -> keys.put(id, Optional.ofNullable(AnomalyDetector.questionKey(read.get(id)))));
                return keys;
            });
        } else {
            questionKeys.remove(universeId);
        }
        Map<String, SqlTables> tables = Map.of();
        if (rules.getPattern().isEnabled()) {
            tables = remembered(tableSets, universeId, workflows, ids -> {
                Map<String, String> read = textStore.readBatch(TextStoreEntityType.NL2SQL_RESULT, ids, FIRST_SQL_FIELD);
                Map<String, SqlTables> parsed = new HashMap<>();
                ids.forEach(id -> parsed.put(id, SqlTables.of(read.get(id))));
                return parsed;
            });
        } else {
            tableSets.remove(universeId);
        }
        List<AnomalyDetector.Turn> turns = new ArrayList<>(workflows.size());
        int withSql = 0;
        int unparsed = 0;
        for (Workflow w : workflows) {
            LocalDateTime at = ProductZone.fromServerClock(w.getWorkflowStart(), serverZone);
            SqlTables sql = tables.getOrDefault(w.getWorkflowId(), SqlTables.NONE);
            if (sql.hadSql()) {
                withSql++;
                if (!sql.parsed()) unparsed++;
            }
            turns.add(new AnomalyDetector.Turn(w.getUserId(), w.getWorkflowId(), w.getSessionId(), at,
                    questions.getOrDefault(w.getWorkflowId(), Optional.empty()).orElse(null), sql.tables()));
        }
        // 파싱하지 못한 SQL 은 "테이블 없음"이 되어 서로 다른 테이블 규칙에 보이지 않는다 — 전부 못 읽었다면 그 방언을 모르는 것이니 드러낸다.
        if (unparsed > 0) {
            if (unparsed == withSql) {
                log.warn("[anomaly-watch] 이번 점검의 SQL {}건을 모두 읽지 못해 테이블 규칙이 보이지 않는다", withSql);
            } else {
                log.debug("[anomaly-watch] 테이블을 읽지 못한 SQL {}건 / {}건", unparsed, withSql);
            }
        }
        return turns;
    }

    /**
     * 창의 모든 turn 의 값 — 기억에 없는 turn 만 {@code read} 로 읽는다. {@code read} 는 받은 id 마다 값을 하나씩 돌려준다.
     * 기억은 이번 창의 끝난 turn 으로 바꿔 둔다.
     */
    private static <V> Map<String, V> remembered(Map<Long, Map<String, V>> memory, Long universeId,
                                                 List<Workflow> workflows, Function<List<String>, Map<String, V>> read) {
        Map<String, V> before = memory.getOrDefault(universeId, Map.of());
        List<String> unseen = workflows.stream().map(Workflow::getWorkflowId).filter(id -> !before.containsKey(id)).toList();
        Map<String, V> fresh = unseen.isEmpty() ? Map.of() : read.apply(unseen);
        Map<String, V> window = new HashMap<>();
        Map<String, V> next = new HashMap<>();
        for (Workflow w : workflows) {
            String id = w.getWorkflowId();
            V value = before.containsKey(id) ? before.get(id) : fresh.get(id);
            window.put(id, value);
            // 아직 도는 turn 은 질문 뒤에 SQL 이 적히고, 되물음 대기 turn 은 재개하며 SQL 을 적는다 — 끝나기 전에는 기억하지 않는다.
            if (SETTLED.contains(w.getWorkflowStatus())) next.put(id, value);
        }
        memory.put(universeId, next);
        return window;
    }

    /** turn 의 첫 실행 SQL 에서 읽은 테이블. {@code parsed} 가 false 면 어느 방언으로도 읽지 못한 SQL 이다. */
    record SqlTables(Set<String> tables, boolean hadSql, boolean parsed) {
        static final SqlTables NONE = new SqlTables(Set.of(), false, true);

        static SqlTables of(String sql) {
            if (sql == null || sql.isBlank()) return NONE;
            return parseTables(sql).map(t -> new SqlTables(t, true, true)).orElseGet(() -> new SqlTables(Set.of(), true, false));
        }
    }

    // 저장된 SQL 은 그 DB Source 의 방언으로 쓰여 있다 — 한 방언으로만 읽으면 다른 DBMS 의 문장은 통째로 못 읽는다. 결과에 방언 표시가
    // 없어 알려진 방언을 차례로 시도하고, 읽힌 첫 방언의 테이블을 쓴다(테이블 이름은 방언 사이에서 같다).
    private static final List<String> TABLE_DIALECTS = List.of("postgres", "oracle", "tsql", "mysql", "bigquery");

    static Set<String> tablesOf(String sql) {
        if (sql == null || sql.isBlank()) return Set.of();
        return parseTables(sql).orElse(Set.of());
    }

    /** @return 어느 방언으로도 읽지 못하면 empty — 읽었으나 테이블이 없는 문장(빈 집합)과 다르다 */
    static Optional<Set<String>> parseTables(String sql) {
        for (String token : TABLE_DIALECTS) {
            try {
                return Optional.of(SqlAst.parseOne(sql, Dialect.of(token)).findAll(Table.class).stream()
                        .map(Table::name).filter(n -> n != null && !n.isBlank())
                        .map(n -> n.toLowerCase(Locale.ROOT)).collect(Collectors.toSet()));
            } catch (RuntimeException e) {
                // 다음 방언으로
            }
        }
        return Optional.empty();
    }

    // 받는 곳이 정해져 있고 저장한 운영자가 있을 때만. 한 번에 상한까지만 — 나머지는 화면에서 본다.
    void notifyRecipient(Long universeId, AnomalyRules rules, List<Detection> created) {
        if (rules.getRecipient() == null || rules.getSavedBy() == null || created.isEmpty()) return;
        String caller = rules.getSavedBy();
        int sent = 0;
        for (Detection a : created) {
            if (sent++ >= maxNotificationsPerRun) break;
            try {
                NotificationOutcome outcome = evaluator.asPerson(caller, Map.of(),
                        () -> gate.send(universeId, caller, rules.getRecipient(), contentOf(a, baseUrl)));
                log.info("[anomaly-watch] detectionId={} recipient={} → {}", a.getDetectionId(), rules.getRecipient(),
                        outcome.status());
            } catch (McpEventEvaluator.AccountGone e) {
                // 저장한 운영자의 계정이 사라졌다 — 문을 부를 신원이 없으니 남은 탐지도 못 넘긴다. 화면 배지는 그대로 선다.
                log.info("[anomaly-watch] 받는 곳으로 넘기지 못함 (detectionId={}): {}", a.getDetectionId(), e.getMessage());
                return;
            } catch (RuntimeException e) {
                // 뜻밖의 실패는 이 한 건만 놓친다 — 다음 점검은 같은 탐지를 다시 넘기지 않으므로 여기서 멈추면 남은 탐지가 영영 안 간다.
                log.warn("[anomaly-watch] 받는 곳으로 넘기지 못함 (detectionId={}, recipient={})", a.getDetectionId(),
                        rules.getRecipient(), e);
            }
        }
    }

    static NotificationContent contentOf(Detection a, String baseUrl) {
        String link = baseUrl + "/admin/prospector#detections";
        List<Object[]> rows = new ArrayList<>();
        rows.add(new Object[]{a.getOccurredAt().format(AT), a.getUserId(), a.getRuleType().name(), a.getReason(),
                a.getSeverity().name(), link});
        String subject = "[QUVI] Detection — " + a.getRuleType().name();
        String text = a.getUserId() + ": " + a.getReason() + "\n" + link;
        return new NotificationContent(SOURCE, subject, text,
                new NotificationContent.Evidence("anomaly-alert " + a.getDedupKey(), NOTIFY_COLUMNS,
                        List.of(false, false, false, false, false, false), rows, 1, SOURCE + " " + a.getDetectionId()))
                .withActor(ACTOR);
    }

    private static String truncate(String reason) {
        return reason.length() <= Detection.MAX_REASON_LENGTH ? reason : reason.substring(0, Detection.MAX_REASON_LENGTH);
    }
}
