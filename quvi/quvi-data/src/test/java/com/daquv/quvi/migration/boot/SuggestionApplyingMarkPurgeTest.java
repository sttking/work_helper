package com.daquv.quvi.migration.boot;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import com.daquv.quvi.BaseIntegrationTest;
import com.daquv.quvi.entity.TextStoreEntityType;
import com.daquv.quvi.repository.StartupCorrectionRepository;
import com.daquv.quvi.service.TextStoreService;

/**
 * Purpose: invariant — 걷어낸 Suggestion 의 옛 반영 중 표시 칸은 기동 한 번으로 남지 않고, 같은 entity 의 후보 목록과 짝 칸은 그대로
 * 남는다. 이름이 비슷한 다른 칸(출처 이름 뒤 밑줄이 아닌 것)은 지우지 않는다. 끝 표시가 선 뒤에는 다시 훑지 않는다.
 *
 * Rule: DL-A2
 */
class SuggestionApplyingMarkPurgeTest extends BaseIntegrationTest {

    private static final TextStoreEntityType TYPE = TextStoreEntityType.SUGGESTION;
    private static final String ENTITY = "990918:wf-applying";

    @Autowired private SuggestionApplyingMarkPurge purge;
    @Autowired private TextStoreService textStoreService;
    @Autowired private StartupCorrectionRepository startupCorrections;

    @BeforeEach
    void forgetEarlierRuns() {
        startupCorrections.deleteById(SuggestionApplyingMarkPurge.MARKER);
    }

    @Test
    void leftoverMarksGoAndTheListsStay() {
        textStoreService.write(TYPE, ENTITY, "SQL_AGENT", "[]");
        textStoreService.write(TYPE, ENTITY, "SQL_AGENT_OPEN", "[]");
        textStoreService.write(TYPE, ENTITY, "SQL_AGENT_APPLYING_0", "2026-12-01T09:00:00");
        textStoreService.write(TYPE, ENTITY, "QUVI_BOT_APPLYING_3", "2026-12-01T09:00:00");
        // LIKE 의 '_' 가 아무 글자로 읽히면 함께 지워진다.
        textStoreService.write(TYPE, ENTITY, "SQL_AGENTXAPPLYINGX0", "keep");

        purge.run(null);

        assertThat(textStoreService.read(TYPE, ENTITY, "SQL_AGENT_APPLYING_0")).isNull();
        assertThat(textStoreService.read(TYPE, ENTITY, "QUVI_BOT_APPLYING_3")).isNull();
        assertThat(textStoreService.read(TYPE, ENTITY, "SQL_AGENT")).isEqualTo("[]");
        assertThat(textStoreService.read(TYPE, ENTITY, "SQL_AGENT_OPEN")).isEqualTo("[]");
        assertThat(textStoreService.read(TYPE, ENTITY, "SQL_AGENTXAPPLYINGX0")).isEqualTo("keep");
        assertThat(startupCorrections.existsById(SuggestionApplyingMarkPurge.MARKER)).isTrue();

        textStoreService.write(TYPE, ENTITY, "SQL_AGENT_APPLYING_1", "2026-12-01T09:00:00");
        purge.run(null);
        assertThat(textStoreService.read(TYPE, ENTITY, "SQL_AGENT_APPLYING_1")).isNotNull();
    }
}
