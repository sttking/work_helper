package com.daquv.quvi.service.agent;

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
 * Purpose: invariant — Semantic Layer import 도 node 편집기와 같은 기준으로, 모르는 Effort Preset 이름이나 모르는 effort 를 적은
 * 생각 수준을 저장하지 않는다. 그 단계만 버리고 경고를 남기며 다른 단계와 override 의 나머지 칸은 들인다.
 *
 * Rule: PL-I15
 */
class ImportedPresetEffortsTest {

    @Test
    void anUnknownPresetOrEffortIsDroppedWithAWarningAndTheRestIsKept() {
        List<String> warnings = new ArrayList<>();

        NodeConfig row = importOverride(
                "{\"maxIterations\":7,\"presetEfforts\":{\"low\":\"none\",\"turbo\":\"high\",\"high\":\"max\"}}",
                warnings);

        assertThat(NodeOverrideJson.parse(row)).satisfies(o -> {
            assertThat(o.getPresetEfforts()).containsExactly(Map.entry("low", "none"));
            assertThat(o.getMaxIterations()).isEqualTo(7);
        });
        assertThat(warnings).hasSize(2);
        assertThat(warnings).anySatisfy(w -> assertThat(w).contains("ORCHESTRATOR", "turbo"));
        assertThat(warnings).anySatisfy(w -> assertThat(w).contains("ORCHESTRATOR", "max"));
    }

    @Test
    void anOverrideHoldingOnlyRefusedLevelsIsNotStored() {
        List<String> warnings = new ArrayList<>();

        assertThat(importOverride("{\"presetEfforts\":{\"medium\":\"xhigh\"}}", warnings).getNodeOverride()).isNull();
        assertThat(warnings).singleElement().asString().contains("xhigh");
    }

    @Test
    void knownLevelsAreKeptAsWritten() {
        List<String> warnings = new ArrayList<>();
        String override = "{\"presetEfforts\":{\"none\":\"none\",\"high\":\"high\"}}";

        assertThat(importOverride(override, warnings).getNodeOverride()).isEqualTo(override);
        assertThat(warnings).isEmpty();
    }

    private static NodeConfig importOverride(String override, List<String> warnings) {
        NodeType type = NodeType.ORCHESTRATOR;
        NodeConfig row = NodeConfig.builder().universeId(1L).versionId(2L).nodeType(type).build();
        NodeConfigRepository nodes = mock(NodeConfigRepository.class);
        when(nodes.findByVersionIdAndNodeType(2L, type)).thenReturn(Optional.of(row));
        when(nodes.save(any())).thenAnswer(inv -> inv.getArgument(0));
        new WiringVersioning(nodes, mock(LayerVersionRepository.class), null, null, null, null, null).importNodes(2L,
                List.of(Map.of("nodeType", type.name(), "nodeOverride", override)), warnings);
        return row;
    }
}
