package com.daquv.quvi.service.agent;

import com.daquv.quvi.config.bootstrap.SeedManifest;
import com.daquv.quvi.dto.context.Tool;
import com.daquv.quvi.entity.NodeType;
import com.daquv.quvi.service.tool.NativeToolDefaults;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Purpose: invariant — node 의 기본 배선에는 핸들러가 받는 지금 이름만 적힌다. 개명한 도구의 행이 아직 옛 이름으로
 * 남은 version 에서 node 가 태어나도 그 node 는 지금 이름을 받는다 — 옛 이름째 붙으면 agent 가 부를 수 없는 도구를
 * 보고, 건너뛰면 기동이 행을 옮긴 뒤에도 그 node 에 도구가 붙지 않는다.
 *
 * Rule: CTX-A11
 */
class DefaultWiringUsesOnlyCurrentToolNamesTest {

    private final NativeToolDefaults defaults = new NativeToolDefaults();
    private final DefaultNodeConfigSeeder seeder = new DefaultNodeConfigSeeder(null, null, defaults);

    @Test
    void aFormerNameRow_isWiredUnderItsCurrentName() {
        Map<String, String> renamed = SeedManifest.readSeededFormerNames();
        assertThat(renamed).isNotEmpty();
        renamed.forEach((former, current) -> {
            for (NodeType node : NodeType.values()) {
                assertThat(defaults.isDefaultIn(former, node)).as("%s on %s", former, node).isFalse();
                List<String> wired = seeder.defaultToolNames(node, List.of(tool(former)));
                if (defaults.isDefaultIn(current, node)) {
                    assertThat(wired).as("%s on %s", former, node).containsExactly(current);
                } else {
                    assertThat(wired).as("%s on %s", former, node).isEmpty();
                }
            }
        });
    }

    private static Tool tool(String name) {
        return Tool.builder().toolName(name).build();
    }
}
