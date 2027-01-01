package com.daquv.quvi.migration.boot;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import com.daquv.quvi.BaseIntegrationTest;
import com.daquv.quvi.entity.TextStoreEntityType;
import com.daquv.quvi.repository.StartupCorrectionRepository;
import com.daquv.quvi.service.TextStoreService;
import com.daquv.quvi.service.agent.ContextScopeKind;

/**
 * Purpose: invariant — seed 맞추기의 옛 지문 칸은 기동 한 번으로 지워지고, 같은 Universe 칸에 남은 옛 agentTypes 는 그것을 옮기는
 * 보정이 읽도록 그대로 남는다.
 *
 * Rule: DL-A2
 */
class SeedBootStampColumnMigrationTest extends BaseIntegrationTest {

    private static final TextStoreEntityType TYPE = TextStoreEntityType.CONTEXT_SCOPE;
    private static final String UNIVERSE = "987660411";

    @Autowired private SeedBootStampColumnMigration migration;
    @Autowired private TextStoreService textStoreService;
    @Autowired private StartupCorrectionRepository startupCorrections;

    @BeforeEach
    void setUp() {
        startupCorrections.deleteById(SeedBootStampColumnMigration.MARKER_ID);
    }

    @Test
    void theOldStampGoesAndTheUniversesOtherOldFieldsStay() {
        textStoreService.write(TYPE, UNIVERSE, SeedBootStampColumnMigration.LEGACY_FIELD, "abc|main=1|branches=2:OPEN");
        textStoreService.write(TYPE, UNIVERSE, ContextScopeKind.PROMPT.field(), "{\"p\":[\"NL2SQL\"]}");

        migration.migrate();

        assertThat(textStoreService.exists(TYPE, UNIVERSE, SeedBootStampColumnMigration.LEGACY_FIELD)).isFalse();
        assertThat(textStoreService.read(TYPE, UNIVERSE, ContextScopeKind.PROMPT.field())).isEqualTo("{\"p\":[\"NL2SQL\"]}");
        assertThat(startupCorrections.existsById(SeedBootStampColumnMigration.MARKER_ID)).isTrue();
    }
}
