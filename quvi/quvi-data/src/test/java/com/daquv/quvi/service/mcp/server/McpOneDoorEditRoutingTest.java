package com.daquv.quvi.service.mcp.server;

import com.daquv.quvi.config.security.QuviRole;
import org.junit.jupiter.api.Test;

import java.util.Map;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Purpose: invariant — on the one door an edit tool writes only for a role that carries it and
 * no suggestOnly; otherwise the same arguments go to its Suggest tool, which needs a reason, and the result says why.
 * A role that carries neither keeps the edit tool's name so its refusal speaks, and the Suggest tool's name still works.
 *
 * Rule: MSF-OD6
 */
class McpOneDoorEditRoutingTest {

    private static final Set<QuviRole> EDITOR = QuviRole.expand(Set.of(QuviRole.SL_EDITOR));
    private static final Set<QuviRole> AUDITOR = QuviRole.expand(Set.of(QuviRole.AUDITOR));
    private static final Set<QuviRole> NO_ROLE = Set.of();

    private static McpServerToolService.Routed route(String tool, Map<String, Object> args, Set<QuviRole> roles) {
        return McpServerToolService.routeOnOneDoor(tool, args, roles);
    }

    @Test
    void anEditor_writes_andTheSuggestionArgumentsDoNotReachTheEdit() {
        McpServerToolService.Routed r = route("EditColumn",
                Map.of("columnName", "amt", "description", "d", "reason", "r", "said", "s"), EDITOR);

        assertThat(r.name()).isEqualTo("EditColumn");
        assertThat(r.why()).isNull();
        assertThat(r.refusal()).isNull();
        assertThat(r.arguments()).containsOnlyKeys("columnName", "description");
    }

    @Test
    void aRoleThatCannotWrite_leavesASuggestionWithTheSameArguments() {
        McpServerToolService.Routed r = route("EditColumn",
                Map.of("columnName", "amt", "description", "d", "reason", "users call it revenue"), AUDITOR);

        assertThat(r.name()).isEqualTo("SuggestEditColumn");
        assertThat(r.why()).isEqualTo(McpServerToolService.WHY_ROLE);
        assertThat(r.arguments()).containsEntry("columnName", "amt").containsEntry("reason", "users call it revenue");
    }

    @Test
    void suggestOnly_leavesASuggestionEvenForAnEditor() {
        McpServerToolService.Routed asked = route("AddJoin",
                Map.of("name", "j", "suggestOnly", true, "reason", "r"), EDITOR);

        assertThat(asked.name()).isEqualTo("SuggestAddJoin");
        assertThat(asked.why()).isEqualTo(McpServerToolService.WHY_ASKED);
        assertThat(asked.arguments()).doesNotContainKey("suggestOnly");
    }

    @Test
    void aSuggestionWithoutReason_isRefusedBeforeAnythingRuns() {
        McpServerToolService.Routed r = route("EditColumn", Map.of("columnName", "amt"), AUDITOR);

        assertThat(r.refusal()).contains("reason").contains("EditColumn");
    }

    @Test
    void aRoleCarryingNeither_keepsTheEditName_soItsRefusalSpeaks() {
        McpServerToolService.Routed r = route("EditColumn", Map.of("columnName", "amt", "reason", "r"), NO_ROLE);

        assertThat(r.name()).isEqualTo("EditColumn");
        assertThat(r.why()).isNull();
        assertThat(r.refusal()).isNull();
    }

    @Test
    void theSuggestToolsNameAndToolsWithNoPairGoAsTheyCame() {
        assertThat(route("SuggestEditColumn", Map.of("columnName", "amt", "reason", "r"), AUDITOR).name())
                .isEqualTo("SuggestEditColumn");
        assertThat(route("GetLog", Map.of(), EDITOR).name()).isEqualTo("GetLog");
    }
}
