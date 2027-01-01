package com.daquv.quvi.service.guardrail;

import com.daquv.quvi.BaseIntegrationTest;
import com.daquv.quvi.entity.GuardrailEvent;
import com.daquv.quvi.entity.Universe;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.repository.GuardrailEventRepository;
import com.daquv.quvi.repository.UniverseRepository;
import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import java.time.LocalDateTime;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.tuple;

/**
 * Purpose: boundary — Event 표가 규칙별 탐지 수·오탐 수를 세고, 오탐 표시는 그 줄 하나만 바꾸며, 상한을 넘으면 그 창
 * (호출한 사람의 Universe × 규칙 층)의 앞쪽만 지운다.
 * 표가 어느 DBMS 에서나 같은 JPQL 로 도는지도 여기서 본다. Universe 층은 화면이 번호가 아니라 이름으로 부를 수 있게 이름을 함께 싣는다.
 *
 * Rule: GR-I2, GR-I8
 */
class GuardrailEventStoreTest extends BaseIntegrationTest {

    @Autowired private GuardrailEventRepository events;
    @Autowired private GuardrailService service;
    @Autowired private EntityManager entityManager;
    @Autowired private UniverseRepository universes;

    private static final GuardrailScope.Viewer ALL = new GuardrailScope.Viewer(true, null);

    private GuardrailEvent save(String rule, boolean falsePositive) {
        return save(rule, falsePositive, null, null);
    }

    private GuardrailEvent save(String rule, boolean falsePositive, Long universeId, Long ruleUniverseId) {
        return events.save(GuardrailEvent.builder().occurredAt(LocalDateTime.now()).ruleId(rule).direction("INBOUND")
                .detector("PII").action("FLAG").enforced(false).surface("quvi-data").tool("AskData").actor("u1")
                .preview("[masked:RRN]").falsePositive(falsePositive).universeId(universeId).ruleUniverseId(ruleUniverseId)
                .build());
    }

    @Test
    void countsPerRuleSeparateFalsePositives() {
        String rule = "store-" + System.nanoTime();
        save(rule, false);
        save(rule, false);
        save(rule, true);

        List<Object[]> counts = events.countsSince(LocalDateTime.now().minusDays(1));
        Object[] row = counts.stream().filter(r -> rule.equals(r[0])).findFirst().orElseThrow();
        assertThat(((Number) row[2]).longValue()).isEqualTo(3);
        assertThat(((Number) row[3]).longValue()).isEqualTo(1);
    }

    @Test
    void falsePositiveMarkChangesOnlyThatEvent() {
        String rule = "mark-" + System.nanoTime();
        GuardrailEvent a = save(rule, false);
        GuardrailEvent b = save(rule, false);

        service.markFalsePositive(ALL, a.getGuardrailEventId(), true);

        assertThat(events.findById(a.getGuardrailEventId()).orElseThrow().isFalsePositive()).isTrue();
        assertThat(events.findById(b.getGuardrailEventId()).orElseThrow().isFalsePositive()).isFalse();
        assertThat(service.events(ALL, null, rule, 0, 10).rows()).extracting(GuardrailService.EventView::id)
                .containsExactly(b.getGuardrailEventId(), a.getGuardrailEventId());
    }

    @Test
    void pruningKeepsTheNewestRowsOfOneWindow_andLeavesOtherUniversesAndLayersAlone() {
        String rule = "prune-" + System.nanoTime();
        GuardrailEvent oldest = save(rule, false, 970_011L, 970_011L);
        GuardrailEvent kept1 = save(rule, false, 970_011L, 970_011L);
        GuardrailEvent sameUniverseDeploymentRule = save(rule, false, 970_011L, null);
        GuardrailEvent otherUniverse = save(rule, false, 970_012L, 970_012L);
        GuardrailEvent noUniverse = save(rule, false, null, null);
        GuardrailEvent kept2 = save(rule, false, 970_011L, 970_011L);

        service.prune(970_011L, 970_011L, 2);
        // 벌크 delete 는 영속성 컨텍스트를 거치지 않는다 — 비우지 않으면 지운 줄이 1차 cache 에서 읽힌다.
        entityManager.clear();

        assertThat(events.findById(oldest.getGuardrailEventId())).isEmpty();
        assertThat(List.of(kept1, kept2, sameUniverseDeploymentRule, otherUniverse, noUniverse))
                .allSatisfy(e -> assertThat(events.findById(e.getGuardrailEventId())).isPresent());
    }

    @Test
    void aUniverseOperatorSeesAndMarksOnlyCallsFromTheirUniverse_andSameIdsInTwoLayersStayApart() {
        String rule = "layer-" + System.nanoTime();
        GuardrailEvent mineByDeploymentRule = save(rule, false, 970_001L, null);
        GuardrailEvent mineByUniverseRule = save(rule, false, 970_001L, 970_001L);
        GuardrailEvent theirs = save(rule, false, 970_002L, null);
        GuardrailScope.Viewer mine = new GuardrailScope.Viewer(false, 970_001L);

        assertThat(service.events(mine, null, rule, 0, 10).rows()).extracting(GuardrailService.EventView::id)
                .containsExactly(mineByDeploymentRule.getGuardrailEventId());
        assertThat(service.events(mine, GuardrailScope.UNIVERSE, rule, 0, 10).rows())
                .extracting(GuardrailService.EventView::id).containsExactly(mineByUniverseRule.getGuardrailEventId());
        assertThat(service.events(ALL, GuardrailScope.DEPLOYMENT, rule, 0, 10).rows())
                .extracting(GuardrailService.EventView::id)
                .containsExactly(theirs.getGuardrailEventId(), mineByDeploymentRule.getGuardrailEventId());
        assertThatThrownBy(() -> service.markFalsePositive(mine, theirs.getGuardrailEventId(), true))
                .isInstanceOf(BusinessException.class);

        List<Object[]> counts = events.countsSinceIn(LocalDateTime.now().minusDays(1), 970_001L);
        assertThat(counts.stream().filter(r -> rule.equals(r[0])).toList()).hasSize(2);
    }

    @Test
    void universeLayersCarryTheUniverseName_andAGoneUniverseKeepsOnlyItsNumber() {
        String rule = "named-" + System.nanoTime();
        Long sales = universes.save(Universe.builder().name("Acme Sales").build()).getUniverseId();
        Long gone = 970_003L;
        GuardrailEvent byUniverseRule = save(rule, false, sales, sales);
        GuardrailEvent byGoneUniverseRule = save(rule, false, gone, gone);
        GuardrailEvent byDeploymentRule = save(rule, false, sales, null);

        assertThat(service.events(new GuardrailScope.Viewer(true, sales), GuardrailScope.UNIVERSE, rule, 0, 10).rows())
                .extracting(GuardrailService.EventView::id, GuardrailService.EventView::ruleUniverseName)
                .containsExactly(tuple(byUniverseRule.getGuardrailEventId(), "Acme Sales"));
        assertThat(service.events(new GuardrailScope.Viewer(true, gone), GuardrailScope.UNIVERSE, rule, 0, 10).rows())
                .extracting(GuardrailService.EventView::id, GuardrailService.EventView::ruleUniverseName)
                .containsExactly(tuple(byGoneUniverseRule.getGuardrailEventId(), null));
        assertThat(service.events(ALL, GuardrailScope.DEPLOYMENT, rule, 0, 10).rows())
                .extracting(GuardrailService.EventView::id, GuardrailService.EventView::ruleUniverseName)
                .containsExactly(tuple(byDeploymentRule.getGuardrailEventId(), null));

        GuardrailService.Overview overview = service.overview(new GuardrailScope.Viewer(false, sales));
        assertThat(overview.universe().universeName()).isEqualTo("Acme Sales");
        assertThat(overview.deployment().universeName()).isNull();
    }
}
