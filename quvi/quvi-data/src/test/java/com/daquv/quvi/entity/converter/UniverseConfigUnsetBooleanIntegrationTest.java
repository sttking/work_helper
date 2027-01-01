package com.daquv.quvi.entity.converter;

import com.daquv.quvi.BaseIntegrationTest;
import com.daquv.quvi.dto.setting.Setting;
import com.daquv.quvi.entity.UniverseConfig;
import com.daquv.quvi.repository.UniverseConfigRepository;
import com.daquv.quvi.service.universe.UniverseConfigService;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Purpose: invariant — 전역 설정 행의 boolean 의 NULL 은 끔이 아니라 "제품 기본값을 따름" 이라는
 * 값이라, NULL 로 저장되고 NULL 로 읽히며 다른 칸만 고쳐 저장해도 NULL 로 남는다.
 *
 * <p>incident — 2026-10-02 운영 설정의 Respondent f-string 을 Default 로 저장하면 DB 에 0 이 들어가
 * Off 로 읽혔고, NL2SQL 응답에 값이 안 채워진 f-string 템플릿이 그대로 나갔다.
 */
class UniverseConfigUnsetBooleanIntegrationTest extends BaseIntegrationTest {

    private static final Long RANGE = 1635L;

    @Autowired private UniverseConfigService service;
    @Autowired private UniverseConfigRepository repository;
    @PersistenceContext private EntityManager em;

    private Object rawColumn(String column) {
        return em.createNativeQuery(
                        "SELECT " + column + " FROM quvi_universe_config WHERE universe_id = :id")
                .setParameter("id", RANGE)
                .getSingleResult();
    }

    private void saveRange(UniverseConfig row) {
        repository.save(row);
        em.flush();
        em.clear();
    }

    @Test
    void unsetBoolean_isStoredAsNull_andReadBackAsUnset() {
        saveRange(UniverseConfig.builder().universeId(RANGE).build());

        assertThat(rawColumn("eval_global_ignore_column_order")).isNull();
        assertThat(rawColumn("eval_global_ignore_row_order")).isNull();
        assertThat(repository.findById(RANGE).orElseThrow().getEvalGlobalIgnoreColumnOrder()).isNull();
    }

    @Test
    void savingAnotherField_leavesUnsetBooleansUnset() throws Exception {
        saveRange(UniverseConfig.builder().universeId(RANGE).build());

        // 범위 행에 남은 항목을 고친다 — 채점 기본값·LLM 설정은 Semantic Layer version 으로 옮겨 이 행에서 읽지 않는다.
        Setting resolved = service.assemble(null, RANGE);
        resolved.mergeScalarFields(new ObjectMapper().readTree("{\"evalRetentionDays\":3}"));
        service.writeRange(RANGE, resolved);
        em.flush();
        em.clear();

        assertThat(rawColumn("eval_global_ignore_column_order")).isNull();
        assertThat(rawColumn("eval_global_allow_extra_column")).isNull();
        assertThat(repository.findById(RANGE).orElseThrow().getEvalGlobalIgnoreColumnOrder()).isNull();
        assertThat(service.assemble(null, RANGE).getEvalRetentionDays()).isEqualTo(3);
    }

    @Test
    void explicitValues_surviveTheRoundTrip() {
        saveRange(UniverseConfig.builder().universeId(RANGE)
                .evalGlobalIgnoreColumnOrder(false)
                .evalGlobalIgnoreRowOrder(true)
                .build());

        UniverseConfig reread = repository.findById(RANGE).orElseThrow();
        assertThat(reread.getEvalGlobalIgnoreColumnOrder()).isFalse();
        assertThat(reread.getEvalGlobalIgnoreRowOrder()).isTrue();
    }
}
