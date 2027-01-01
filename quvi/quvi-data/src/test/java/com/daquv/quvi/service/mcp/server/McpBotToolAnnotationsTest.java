package com.daquv.quvi.service.mcp.server;

import com.daquv.quvi.agent.common.tool.NodeToolHandlers;
import com.daquv.quvi.agent.common.tool.ToolDispatcher;
import com.daquv.quvi.config.bootstrap.SeedManifest;
import com.daquv.quvi.entity.NodeType;
import com.daquv.quvi.fixture.OutputSchemaConformance;
import com.daquv.quvi.service.tool.ToolName;
import org.junit.jupiter.api.Test;

import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Purpose: invariant — every operator tool the agent can be given states its MCP annotations, so a host deciding whether to ask the
 *          person before each call never falls back to the protocol defaults: a tool advertised read-only is one the
 *          dispatcher treats as a read, a tool that writes only behind a person's approval is still not read-only, and
 *          a write states all four hints. Every operator tool declares an output schema, but the one that answers in
 *          text (Skill); a tool that declares one is an operator tool, its schema is an object schema a validator can
 *          load, and only a write may say its result can be a card a person decides.
 *
 * Rule: MSF-C10
 */
class McpBotToolAnnotationsTest {

    private static final Set<String> HINTS = Set.of("readOnlyHint", "destructiveHint", "idempotentHint", "openWorldHint");

    private final Map<String, Map<String, Boolean>> annotations = SeedManifest.readSeededToolAnnotations();

    @Test
    void everyOperatorToolStatesItsHints() {
        Set<String> operatorTools = NodeToolHandlers.of(NodeType.QUVI_BOT).stream().map(ToolName::wire)
                .collect(Collectors.toSet());

        assertThat(operatorTools).isNotEmpty().allSatisfy(tool -> {
            Map<String, Boolean> hints = annotations.get(tool);
            assertThat(hints).as("annotations of %s", tool).isNotNull().containsKey("readOnlyHint");
            assertThat(HINTS).as("hints of %s", tool).containsAll(hints.keySet());
            if (hints.get("readOnlyHint")) {
                assertThat(ToolDispatcher.isReadOnly(tool)).as("%s is advertised read-only", tool).isTrue();
            } else {
                assertThat(hints.keySet()).as("a write states all four hints: %s", tool).containsAll(HINTS);
            }
        });
    }

    @Test
    void aToolThatWritesBehindAnApprovalIsNotReadOnly() {
        assertThat(annotations.get("ExecuteSql")).containsEntry("readOnlyHint", false);
    }

    @Test
    void everyOperatorToolButTheOneAnsweringInTextDeclaresAnOutputSchema_andOnlyWritesAskAPerson() {
        Set<String> operatorTools = NodeToolHandlers.of(NodeType.QUVI_BOT).stream().map(ToolName::wire)
                .collect(Collectors.toSet());
        Map<String, String> schemas = SeedManifest.readSeededToolOutputSchemas();

        assertThat(operatorTools).filteredOn(tool -> !schemas.containsKey(tool)).containsExactly(ToolName.SKILL.wire());
        assertThat(SeedManifest.readSeededToolsAskingPerson()).isNotEmpty().allSatisfy(tool ->
                assertThat(annotations.get(tool)).as("%s asks a person", tool).containsEntry("readOnlyHint", false));
    }

    @Test
    void outputSchemasAreDeclaredOnOperatorToolsOnly_asObjectSchemas() {
        Set<String> operatorTools = NodeToolHandlers.of(NodeType.QUVI_BOT).stream().map(ToolName::wire)
                .collect(Collectors.toSet());
        Map<String, String> schemas = SeedManifest.readSeededToolOutputSchemas();

        assertThat(schemas).isNotEmpty();
        assertThat(schemas.keySet()).allSatisfy(tool -> {
            assertThat(operatorTools).contains(tool);
            OutputSchemaConformance.schemaOf(tool);
        });
        // 기동이 전부 풀어 본다 — 깨진 schema 는 배포 전에 멈춘다
        McpBotToolResults results = new McpBotToolResults();
        assertThat(schemas.keySet()).allSatisfy(tool ->
                assertThat(results.outputSchema(tool).path("type").asText()).isEqualTo("object"));
    }
}
