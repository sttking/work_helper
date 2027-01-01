package com.daquv.quvi.service.sl.columnlabel;

import com.daquv.quvi.entity.NodeType;
import com.daquv.quvi.entity.AgentType;
import com.daquv.quvi.fixture.UserFixtures;
import com.daquv.quvi.repository.ColumnLabelQueryRepository;
import com.daquv.quvi.repository.ColumnLabelRepository;
import com.daquv.quvi.service.agent.NodeConfigResolver;
import com.daquv.quvi.service.agent.AgentStepConfig;
import com.daquv.quvi.service.sl.columnlabel.ColumnLabelService.LabelScope;
import com.daquv.quvi.service.universe.UniverseService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.security.core.context.SecurityContextHolder;

import java.util.Arrays;
import java.util.List;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Purpose: invariant — Column Label 화면이 LABEL Node 의 꺼짐을 말하는 근거는 호출자 Universe 의 active main 에 LABEL step 이
 * 있는가 하나다. 있으면 켜짐, 없으면(그 Node 를 켜지 않은 Universe) 꺼짐이다.
 */
class ColumnLabelNodeOnTest {

    private static final long UNIVERSE_ID = 7L;

    private final NodeConfigResolver resolver = mock(NodeConfigResolver.class);
    private ColumnLabelManagementService service;

    @BeforeEach
    void setUp() {
        ColumnLabelService labels = mock(ColumnLabelService.class);
        when(labels.resolveScope("user1")).thenReturn(new LabelScope(UNIVERSE_ID));
        service = new ColumnLabelManagementService(mock(ColumnLabelRepository.class),
                mock(ColumnLabelQueryRepository.class), labels, mock(UniverseService.class),
                mock(ColumnLabelHistoryService.class), resolver);
        UserFixtures.setAuthentication(UserFixtures.createUser("user1"));
    }

    @AfterEach
    void tearDown() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void aUniverseWhoseMainWiresTheLabelNodeIsOn() {
        stepsAre(NodeType.SQL_AGENT, NodeType.LABEL);

        assertThat(service.isLabelNodeOn()).isTrue();
    }

    @Test
    void aUniverseWhoseMainDoesNotWireItIsOff() {
        stepsAre(NodeType.SQL_AGENT);

        assertThat(service.isLabelNodeOn()).isFalse();
    }

    private void stepsAre(NodeType... types) {
        List<AgentStepConfig> steps = Arrays.stream(types)
                .map(t -> AgentStepConfig.builder().nodeType(t).build()).toList();
        when(resolver.resolve(eq(UNIVERSE_ID), isNull(), eq(Set.of(AgentType.NL2SQL)))).thenReturn(steps);
    }
}
