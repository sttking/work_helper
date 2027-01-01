package com.daquv.quvi.service.agentcustomcontext;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Set;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import com.daquv.quvi.BaseIntegrationTest;
import com.daquv.quvi.entity.AgentCustomContext;
import com.daquv.quvi.entity.AgentCustomContextKind;
import com.daquv.quvi.entity.AgentCustomContextOwnerType;
import com.daquv.quvi.entity.NodeType;
import com.daquv.quvi.entity.AgentType;
import com.daquv.quvi.repository.AgentCustomContextRepository;

import jakarta.persistence.EntityManager;

/**
 * Purpose: invariant — 개인 custom context 의 실릴 agent·node 는 그 항목의 제목·상태를 저장하는 행 저장이 덮지 않는다. 저장하는 쪽이
 * 실릴 자리를 바꾸기 전에 읽어 둔 사본이어도, 그 사이 바뀐 실릴 자리가 남는다.
 */
class PersonalPlacementOutlivesARowSaveTest extends BaseIntegrationTest {

    @Autowired private AgentCustomContextRepository repository;
    @Autowired private CustomContextScopes scopes;
    @Autowired private EntityManager entityManager;

    @Test
    void aStaleCopySavingItsTitleKeepsThePlacementChangedMeanwhile() {
        AgentCustomContext item = repository.saveAndFlush(AgentCustomContext.builder()
                .ownerType(AgentCustomContextOwnerType.USER).ownerKey("placement-row-save")
                .kind(AgentCustomContextKind.MEMORY).title("표기").priority(0).build());
        scopes.set(item, new CustomContextScope(Set.of(AgentType.NL2SQL), Set.of(NodeType.SCHEMA_LINKING)));
        entityManager.flush();
        entityManager.clear();
        AgentCustomContext stale = repository.findById(item.getId()).orElseThrow();
        entityManager.detach(stale);

        repository.place(item.getId(), "NL2SQL", "SQL_AGENT");
        stale.update("표기 바꿈", null, null);
        repository.saveAndFlush(stale);
        entityManager.clear();

        AgentCustomContext reloaded = repository.findById(item.getId()).orElseThrow();
        assertThat(reloaded.getTitle()).isEqualTo("표기 바꿈");
        assertThat(scopes.of(reloaded).nodes()).containsExactly(NodeType.SQL_AGENT);
    }
}
