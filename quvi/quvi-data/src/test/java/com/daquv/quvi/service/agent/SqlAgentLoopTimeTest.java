package com.daquv.quvi.service.agent;

import com.daquv.quvi.config.QuviSettingDefaults;
import com.daquv.quvi.entity.NodeConfig;
import com.daquv.quvi.entity.NodeType;
import com.daquv.quvi.repository.LayerVersionRepository;
import com.daquv.quvi.repository.NodeConfigRepository;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Purpose: invariant — SQL agent 의 루프 시간은 SQL_AGENT node 의 값이고, 비었거나 1 미만이면 node 종류의 기본값이며, 어느 쪽이든
 * 배포 천장을 넘지 않는다. 1 미만은 저장되지 않는다 — Semantic Layer import 의 node 배선은 거절 대신 그 칸만 버리고 경고를 남기며
 * override 의 나머지 칸은 들인다.
 *

 */
class SqlAgentLoopTimeTest {

    private static final long CEILING_MS = 600_000L;
    private final SqlAgentLoopTime loopTime = new SqlAgentLoopTime(null, CEILING_MS);

    @Test
    void theNodeValueStands() {
        assertThat(loopTime.limitMs(seconds(90))).isEqualTo(90_000L);
    }

    @Test
    void blankOrInvalidFallsBackToTheNodeKindDefault() {
        long defaultMs = 1000L * QuviSettingDefaults.SQL_AGENT_MAX_LOOP_SECONDS;
        assertThat(loopTime.limitMs((NodeOverride) null)).isEqualTo(defaultMs);
        assertThat(loopTime.limitMs(new NodeOverride())).isEqualTo(defaultMs);
        assertThat(loopTime.limitMs(seconds(0))).isEqualTo(defaultMs);
    }

    @Test
    void aNodeValueAboveTheCeilingIsCutToTheCeiling() {
        assertThat(loopTime.limitMs(seconds(3_600))).isEqualTo(CEILING_MS);
    }

    @Test
    void aDefaultAboveTheCeilingIsCutToo() {
        SqlAgentLoopTime low = new SqlAgentLoopTime(null, 60_000L);
        assertThat(low.limitMs((NodeOverride) null)).isEqualTo(60_000L);
    }

    @Test
    void savingRefusesLessThanOneSecond() {
        assertThat(NodeOverrideChoices.loopTimeRefusal(seconds(0))).contains("maxLoopSeconds");
        assertThat(NodeOverrideChoices.loopTimeRefusal(seconds(1))).isNull();
        assertThat(NodeOverrideChoices.loopTimeRefusal(new NodeOverride())).isNull();
    }

    @Test
    void anImportedLoopTimeBelowOneIsDroppedAndTheRestOfTheOverrideKept() {
        List<String> warnings = new ArrayList<>();
        assertThat(importOverride("{\"maxLoopSeconds\":0,\"maxIterations\":7}", warnings).getNodeOverride())
                .isEqualTo("{\"maxIterations\":7}");
        assertThat(warnings).singleElement().asString().contains("SQL_AGENT", "maxLoopSeconds must be 1 or more: 0");

        assertThat(importOverride("{\"maxLoopSeconds\":-5}", new ArrayList<>()).getNodeOverride()).isNull();
    }

    @Test
    void anImportedLoopTimeOfOneOrMoreIsKeptAsWritten() {
        List<String> warnings = new ArrayList<>();
        String override = "{\"maxLoopSeconds\":3600}";

        assertThat(importOverride(override, warnings).getNodeOverride()).isEqualTo(override);
        assertThat(warnings).isEmpty();
    }

    private static NodeConfig importOverride(String override, List<String> warnings) {
        NodeConfig row = NodeConfig.builder()
                .universeId(1L).versionId(2L).nodeType(NodeType.SQL_AGENT).build();
        NodeConfigRepository nodes = mock(NodeConfigRepository.class);
        when(nodes.findByVersionIdAndNodeType(2L, NodeType.SQL_AGENT)).thenReturn(Optional.of(row));
        when(nodes.save(any())).thenAnswer(inv -> inv.getArgument(0));
        new WiringVersioning(nodes, mock(LayerVersionRepository.class), null, null, null, null, null).importNodes(2L,
                List.of(Map.of("nodeType", NodeType.SQL_AGENT.name(), "nodeOverride", override)), warnings);
        return row;
    }

    private static NodeOverride seconds(int s) {
        NodeOverride o = new NodeOverride();
        o.setMaxLoopSeconds(s);
        return o;
    }
}
