package com.daquv.quvi.migration.boot;

import com.daquv.quvi.BaseUniverseIntegrationTest;
import com.daquv.quvi.entity.UniverseConfig;
import com.daquv.quvi.repository.UniverseConfigRepository;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Purpose: refactor-safety — 범위 설정에 남은 Respondent f-string 값은 읽는 node 가 없어 옮겨 가지 않고 비워진다. 칸이 빈 범위는
 * 대기 중이 아니다.
 */
class NodeSwitchSettingMigrationTest extends BaseUniverseIntegrationTest {

    @Autowired private NodeSwitchSettingMigration migration;
    @Autowired private UniverseConfigRepository universeConfigRepository;

    @Test
    void theRespondentFstringValueIsClearedAndTheScopeIsNoLongerPending() {
        Long universeId = universeIdFor(1);
        universeConfigRepository.saveAndFlush(UniverseConfig.builder().universeId(universeId)
                .respondentFstringEnabled(false).build());
        assertThat(migration.isPending(universeId)).isTrue();

        migration.migrate(universeId);

        assertThat(universeConfigRepository.findById(universeId).orElseThrow().getRespondentFstringEnabled()).isNull();
        assertThat(migration.isPending(universeId)).isFalse();
    }

    @Test
    void aScopeWithoutTheValueIsNotPending() {
        Long universeId = universeIdFor(2);
        universeConfigRepository.saveAndFlush(UniverseConfig.builder().universeId(universeId).build());

        assertThat(migration.isPending(universeId)).isFalse();
    }
}
