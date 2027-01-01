package com.daquv.quvi.service.anomaly;

import com.daquv.quvi.BaseIntegrationTest;
import com.daquv.quvi.entity.AnomalyRuleType;
import com.daquv.quvi.entity.AuditLog;
import com.daquv.quvi.entity.Detection;
import com.daquv.quvi.entity.User;
import com.daquv.quvi.repository.AuditLogRepository;
import com.daquv.quvi.repository.DetectionRepository;
import com.daquv.quvi.repository.UserRepository;
import com.daquv.quvi.util.ProductZone;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.EnumSet;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;

/**
 * Purpose: invariant — 데이터 표면이 받은 읽기 ExecuteSql 요청은 그 줄의 사람의 질의 하나로 세어져, quvi-data 에 turn 이 없는 대화의 조회도
 * 규칙이 탐지로 세우고, 화면의 질의 수(합계·사용자별·시간대)도 같은 줄을 센다. 이어 읽기·거절된 호출·쓰기 줄·다른 도구·다른 Universe 사람의 줄은 세지 않는다.
 * 줄에 적힌 Universe 의 질의는 그 사람이 뒤에 지워지거나 다른 Universe 로 옮겨 가도 그 Universe 의 것으로 남는다.
 *
 * Rule: AW-I4
 */
class AnomalyWatchCountsDataSurfaceReadsTest extends BaseIntegrationTest {

    private static final Long UNIVERSE = 990_061L;
    private static final Long OTHER_UNIVERSE = 990_062L;

    @Autowired private AnomalyWatchService service;
    @Autowired private DetectionService detectionService;
    @Autowired private ExecuteSqlReads executeSqlReads;
    @Autowired private AnomalyRulesStore rulesStore;
    @Autowired private AnomalyFloorStore floorStore;
    @Autowired private DetectionRepository detectionRepository;
    @Autowired private AuditLogRepository auditLogRepository;
    @Autowired private UserRepository userRepository;

    @BeforeEach
    void rulesWithOnlyTheDailyLimit() {
        AnomalyFloor open = new AnomalyFloor();
        open.setReviewRequired(false);
        open.setRequiredRules(EnumSet.noneOf(AnomalyRuleType.class));
        floorStore.save(open);
        AnomalyRules rules = new AnomalyRules();
        rules.setEnabled(true);
        rules.getExcessive().setDailyLimit(3);
        rules.getOffHours().setEnabled(false);
        rules.getRepeat().setEnabled(false);
        rules.getPattern().setEnabled(false);
        rulesStore.save(UNIVERSE, rules);
        person("dsr-kim", UNIVERSE);
        person("dsr-park", UNIVERSE);
        person("dsr-lee", OTHER_UNIVERSE);
    }

    private void person(String id, Long universe) {
        User user = User.builder().userId(id).userPwd("pw").userNm(id).build();
        user.assignUniverse(universe);
        userRepository.saveAndFlush(user);
    }

    private void line(String actor, String action, boolean allowed, String summary) {
        auditLogRepository.save(AuditLog.builder().actor(actor).action(action).target("data").allowed(allowed)
                .requestSummary(summary).build());
    }

    private void lineIn(Long universe, String actor, String summary) {
        auditLogRepository.save(AuditLog.builder().actor(actor).action("tool.ExecuteSql").target("data").allowed(true)
                .requestSummary(summary).universeId(universe).build());
    }

    private List<Detection> detections() {
        return detectionRepository.findAll().stream().filter(d -> UNIVERSE.equals(d.getUniverseId())).toList();
    }

    @Test
    void readsTheDataSurfaceSendsAreCountedAsTheirPersonsQueries_withNoConversationBehindThem() {
        for (int i = 0; i < 3; i++) line("dsr-kim", "tool.ExecuteSql", true, "sql=SELECT " + i + " FROM orders");

        assertThat(service.scan(UNIVERSE)).isEqualTo(1);
        assertThat(detections()).extracting(Detection::getUserId, Detection::getRuleType, Detection::getWorkflowId)
                .containsExactly(tuple("dsr-kim", AnomalyRuleType.EXCESSIVE, null));
        assertThat(service.scan(UNIVERSE)).as("같은 줄을 다시 훑어도 새 탐지는 서지 않는다").isZero();
    }

    @Test
    void whatIsNotARead_isNotCounted() {
        line("dsr-kim", "tool.ExecuteSql", true, "sql=SELECT 1 FROM orders");
        line("dsr-kim", "tool.ExecuteSql", true, "sql=SELECT 2 FROM orders");
        line("dsr-kim", "tool.ExecuteSql", false, "sql=SELECT 3 FROM orders");
        line("dsr-kim", "tool.ExecuteSql", true, "resultIndex=0 offset=100");
        line("dsr-kim", "write.ExecuteSql", true, "sql=UPDATE orders SET x = 1");
        line("dsr-kim", "tool.GetTableSchema", true, "tables=orders");
        line("dsr-lee", "tool.ExecuteSql", true, "sql=SELECT 4 FROM orders");
        line("dsr-lee", "tool.ExecuteSql", true, "sql=SELECT 5 FROM orders");
        line("dsr-lee", "tool.ExecuteSql", true, "sql=SELECT 6 FROM orders");

        assertThat(service.scan(UNIVERSE)).as("세는 줄은 둘뿐이라 기준 3 에 닿지 않는다").isZero();
        assertThat(detections()).isEmpty();
    }

    @Test
    void theScreenCountsTheSameReadsTheScanCounts() {
        for (int i = 0; i < 3; i++) line("dsr-kim", "tool.ExecuteSql", true, "sql=SELECT " + i + " FROM orders");
        line("dsr-park", "tool.ExecuteSql", true, "workflowId=w1 sql=SELECT 1 FROM orders resultIndex=0");
        line("dsr-kim", "tool.ExecuteSql", false, "sql=SELECT 3 FROM orders");
        line("dsr-kim", "tool.ExecuteSql", true, "resultIndex=0 offset=100");
        line("dsr-kim", "tool.ExecuteSql", true, "sql= resultIndex=0");
        line("dsr-kim", "tool.ExecuteSql", true, null);
        line("dsr-kim", "write.ExecuteSql", true, "sql=UPDATE orders SET x = 1");
        line("dsr-lee", "tool.ExecuteSql", true, "sql=SELECT 4 FROM orders");
        service.scan(UNIVERSE);
        LocalDate today = LocalDate.now(ProductZone.ZONE);

        DetectionService.Dashboard all = detectionService.dashboard("dsr-kim", today.minusDays(1), today, null, null);
        assertThat(all.summary().totalQueries()).isEqualTo(4);
        assertThat(all.perUser()).containsExactly(new DetectionService.UserCount("dsr-kim", 3, true),
                new DetectionService.UserCount("dsr-park", 1, false));
        assertThat(Arrays.stream(all.heatmap()).flatMapToInt(Arrays::stream).sum()).isEqualTo(4);

        DetectionService.Dashboard one = detectionService.dashboard("dsr-kim", today.minusDays(1), today, "dsr-park", null);
        assertThat(one.summary().totalQueries()).isEqualTo(1);
        assertThat(one.perUser()).containsExactly(new DetectionService.UserCount("dsr-park", 1, false));
    }

    @Test
    void aDeletedAccountsReadsStayInTheUniverseTheyWereMadeIn() {
        for (int i = 0; i < 3; i++) lineIn(UNIVERSE, "dsr-kim", "sql=SELECT " + i + " FROM orders");
        lineIn(UNIVERSE, "dsr-kim", "resultIndex=0 offset=100");
        lineIn(OTHER_UNIVERSE, "dsr-kim", "sql=SELECT 9 FROM orders");
        User kim = userRepository.findLive("dsr-kim").orElseThrow();
        kim.markDeleted(LocalDateTime.now());
        userRepository.saveAndFlush(kim);

        assertThat(service.scan(UNIVERSE)).isEqualTo(1);
        assertThat(detections()).extracting(Detection::getUserId, Detection::getRuleType)
                .containsExactly(tuple("dsr-kim", AnomalyRuleType.EXCESSIVE));
        LocalDate today = LocalDate.now(ProductZone.ZONE);
        for (String filter : Arrays.asList(null, "dsr-kim")) {
            DetectionService.Dashboard board = detectionService.dashboard("dsr-park", today.minusDays(1), today, filter,
                    null);
            assertThat(board.summary().totalQueries()).isEqualTo(3);
            assertThat(board.perUser()).containsExactly(new DetectionService.UserCount("dsr-kim", 3, true));
            assertThat(Arrays.stream(board.heatmap()).flatMapToInt(Arrays::stream).sum()).isEqualTo(3);
        }
    }

    @Test
    void readsOfAPersonWhoMovedAreCountedOnce_whereTheyWereMade() {
        for (int i = 0; i < 3; i++) lineIn(OTHER_UNIVERSE, "dsr-kim", "sql=SELECT " + i + " FROM orders");
        lineIn(UNIVERSE, "dsr-kim", "sql=SELECT 9 FROM orders");

        assertThat(service.scan(UNIVERSE)).isZero();
        LocalDate today = LocalDate.now(ProductZone.ZONE);
        assertThat(detectionService.dashboard("dsr-park", today.minusDays(1), today, null, null).summary().totalQueries())
                .isEqualTo(1);
    }

    @Test
    void anExcludedAccountsReadsAreNotScanned_whateverTheLetterCase() {
        AnomalyRules rules = rulesStore.load(UNIVERSE);
        AnomalyRules.Exclusion exclusion = new AnomalyRules.Exclusion();
        exclusion.setUserId("DSR-KIM");
        rules.setExclusions(new ArrayList<>(List.of(exclusion)));
        rulesStore.save(UNIVERSE, rules);
        for (int i = 0; i < 3; i++) lineIn(UNIVERSE, "dsr-kim", "sql=SELECT " + i + " FROM orders");

        assertThat(service.scan(UNIVERSE)).isZero();
    }

    @Test
    void aContinuationThatCarriesAnEmptySql_isCountedByNeitherTheScanNorTheScreen() {
        for (String page : List.of("sql=null resultIndex=0 offset=100", "resultIndex=0 offset=100 sql=null",
                "workflowId=w1 sql=null offset=100 resultIndex=0", "sql= offset=100 resultIndex=0",
                "sql=  load=false offset=100 resultIndex=0", "resultIndex=0 offset=100 sql=", "resultIndex=0 sql= offset=100")) {
            line("dsr-kim", "tool.ExecuteSql", true, page);
        }
        assertCounted("dsr-kim", 0);

        // 질의도 비운 인자를 null 로 실어 온다 — resultIndex 라는 이름만 보고 빼면 이 질의들이 사라진다.
        line("dsr-park", "tool.ExecuteSql", true, "sql=SELECT 1 FROM orders resultIndex=null offset=null");
        line("dsr-park", "tool.ExecuteSql", true, "resultIndex=null offset=0 sql=SELECT 2 FROM orders");
        line("dsr-park", "tool.ExecuteSql", true, "sql=SELECT 3 FROM orders WHERE sql=null AND a = 1");
        assertCounted("dsr-park", 3);
    }

    private void assertCounted(String userId, int queries) {
        AnomalyRules rules = rulesStore.load(UNIVERSE);
        LocalDate today = LocalDate.now(ProductZone.ZONE);
        assertThat(executeSqlReads.reads(UNIVERSE, today.minusDays(1).atStartOfDay(), today.plusDays(2).atStartOfDay(),
                ZoneId.systemDefault(), List.of(), rules, 100))
                .as("규칙 점검이 세는 수").filteredOn(t -> userId.equals(t.userId())).hasSize(queries);
        assertThat(detectionService.dashboard("dsr-kim", today.minusDays(1), today, userId, null).summary().totalQueries())
                .as("화면이 세는 수").isEqualTo(queries);
    }

    @Test
    void theSqlIsReadOutOfTheSummaryUpToTheNextArgument() {
        assertThat(ExecuteSqlReads.sqlOf("workflowId=w1 sql=SELECT a, b FROM t WHERE x = 1 resultIndex=2"))
                .isEqualTo("SELECT a, b FROM t WHERE x = 1");
        assertThat(ExecuteSqlReads.sqlOf("sql=SELECT 1")).isEqualTo("SELECT 1");
        assertThat(ExecuteSqlReads.sqlOf("resultIndex=0 offset=100")).isNull();
        assertThat(ExecuteSqlReads.sqlOf(null)).isNull();
    }
}
