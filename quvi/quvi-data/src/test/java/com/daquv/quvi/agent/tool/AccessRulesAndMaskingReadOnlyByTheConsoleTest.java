package com.daquv.quvi.agent.tool;

import com.daquv.quvi.agent.common.AgentDomainState;
import com.daquv.quvi.agent.nl2sql.tool.GetTableSchemaHandler;
import com.daquv.quvi.agent.common.AgentState;
import com.daquv.quvi.config.QuviRuntimeConfiguration;
import com.daquv.quvi.service.mcp.server.McpDataAgentState;
import com.daquv.quvi.service.sl.manifest.SemanticService;
import com.daquv.quvi.service.sql.SqlServiceFactory;
import com.daquv.quvi.util.JsonMappers;
import com.fasterxml.jackson.databind.JsonNode;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Purpose: invariant — the editing consumer reads the current value of what it edits: the console's agent sees a
 * table's Access Rules and each column's Masking and key names in GetTableSchema, the values its cards change. The
 * reader asking for data (the MCP data surface, whose results go to an outside client) gets no rule expression and no
 * Masking, and the unattended Prospector gets neither.
 *
 * Rule: SL-C6
 */
class AccessRulesAndMaskingReadOnlyByTheConsoleTest {

    private static final Long VERSION = 7L;
    private static final String MANIFEST = "{\"semantic_tables\":[{\"name\":\"orders\",\"columns\":["
            + "{\"name\":\"card_no\",\"type\":\"varchar\",\"mask_level\":\"HIDE_FROM_USERS\",\"mask_format\":\"CARD\","
            + "\"mask_policy\":\"P_CARD\",\"enc_key\":\"K_ENC\"},"
            + "{\"name\":\"amount\",\"type\":\"number\",\"mask_level\":\"NONE\"}],"
            + "\"access_rules\":[{\"type\":\"where\",\"enforcement\":\"mandatory\",\"expression\":\"region = {{region}}\"}]"
            + "}],\"expressions\":[],\"join_graph\":{\"edges\":[]}}";

    private final SemanticService semanticService = mock(SemanticService.class);
    private final QuviRuntimeConfiguration config = QuviRuntimeConfiguration.builder().userId("editor-1").build();

    @Test
    void theConsoleReadsTheRulesAndMaskingItsCardsChange() throws Exception {
        AgentState state = new AgentState();
        state.setVersionId(VERSION);

        JsonNode table = read(new EditingSemanticReadContext(semanticService, mock(SqlServiceFactory.class), config,
                true), state);

        assertThat(table.path("accessRules").get(0).path("expression").asText()).isEqualTo("region = {{region}}");
        JsonNode card = table.path("columns").get(0);
        assertThat(card.path("maskLevel").asText()).isEqualTo("HIDE_FROM_USERS");
        assertThat(card.path("maskFormat").asText()).isEqualTo("CARD");
        assertThat(card.path("maskPolicy").asText()).isEqualTo("P_CARD");
        assertThat(card.path("encryptionKeyName").asText()).isEqualTo("K_ENC");
        assertThat(table.path("columns").get(1).has("maskLevel")).isFalse();
    }

    @Test
    void aDataReaderAndAnUnattendedAgentGetNoExpressionAndNoMasking() throws Exception {
        McpDataAgentState dataState = new McpDataAgentState();
        dataState.setVersionId(VERSION);
        AgentState unattended = new AgentState();
        unattended.setVersionId(VERSION);

        for (JsonNode table : new JsonNode[]{
                read(new QueryReadContext(semanticService, mock(SqlServiceFactory.class), config), dataState),
                read(new EditingSemanticReadContext(semanticService, mock(SqlServiceFactory.class), config),
                        unattended)}) {
            assertThat(table.toString()).doesNotContain("region").doesNotContain("HIDE_FROM_USERS").doesNotContain("P_CARD")
                    .doesNotContain("K_ENC");
        }
    }

    private JsonNode read(EditingSemanticReadContext context, AgentDomainState state) throws Exception {
        when(semanticService.findSemanticLayerJsonByVersionId(VERSION)).thenReturn(MANIFEST);
        String out = new GetTableSchemaHandler(context).execute(state, "GetTableSchema",
                Map.of("tables", List.of("orders")));
        JsonNode root = JsonMappers.DEFAULT.readTree(out);
        JsonNode tables = root.has("groups") ? root.at("/groups/0/tables") : root.path("tables");
        return tables.get(0);
    }
}
