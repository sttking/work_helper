package com.daquv.quvi.agent.tool;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;

import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import com.daquv.quvi.agent.common.AgentState;
import com.daquv.quvi.config.bootstrap.SeedOwnership;
import com.daquv.quvi.entity.AgentCustomContext;
import com.daquv.quvi.entity.AgentCustomContextKind;
import com.daquv.quvi.entity.AgentCustomContextOwnerType;
import com.daquv.quvi.entity.AgentCustomContextStatus;
import com.daquv.quvi.repository.PromptMainRepository;
import com.daquv.quvi.repository.ResponseFormatMainRepository;
import com.daquv.quvi.repository.ToolMainRepository;
import com.daquv.quvi.service.agent.ContextScopeService;
import com.daquv.quvi.service.agentcustomcontext.AgentCustomContextService;
import com.daquv.quvi.service.context.ContextVersionResolver;
import com.daquv.quvi.service.prompt.PromptContentHelper;
import com.daquv.quvi.service.prompt.PromptManagementService;
import com.daquv.quvi.service.responseformat.ResponseFormatManagementService;
import com.daquv.quvi.service.tool.NativeToolCoverage;
import com.daquv.quvi.service.tool.ToolManagementService;
import com.daquv.quvi.util.JsonMappers;
import com.fasterxml.jackson.databind.JsonNode;

/**
 * Purpose: invariant — an off Memory or Skill is reached by every call the same way, whoever calls: listed with whether
 * it is on, read, edited and deleted.
 *
 * Rule: ACC-C4
 */
@ExtendWith(MockitoExtension.class)
class OffCustomContextIsListedAndEditableForEveryCallTest {

    private static final Long BRANCH = 100L;

    @Mock private AgentCustomContextService service;

    private ListContextHandler list;
    private GetContextHandler get;
    private EditContextHandler edit;
    private DeleteContextHandler delete;
    private AgentState state;

    @BeforeEach
    void setUp() {
        ContextVersionResolver versions = mock(ContextVersionResolver.class);
        lenient().when(versions.resolve(any())).thenReturn(BRANCH);
        ContextScopeService scopes = mock(ContextScopeService.class);
        SeedOwnership seed = new SeedOwnership();
        list = new ListContextHandler(mock(PromptMainRepository.class), mock(ToolMainRepository.class),
                mock(ResponseFormatMainRepository.class), service, versions, new NativeToolCoverage(), scopes);
        get = new GetContextHandler(mock(PromptMainRepository.class), mock(ToolMainRepository.class),
                mock(ResponseFormatMainRepository.class), mock(PromptContentHelper.class), service, versions, seed);
        edit = new EditContextHandler(mock(PromptMainRepository.class), mock(PromptManagementService.class),
                mock(PromptContentHelper.class), mock(ToolMainRepository.class), mock(ToolManagementService.class),
                mock(ResponseFormatMainRepository.class), mock(ResponseFormatManagementService.class), service, seed);
        delete = new DeleteContextHandler(mock(PromptMainRepository.class), mock(PromptManagementService.class),
                service, seed);
        state = new AgentState();
        state.setActingUserId("user1");
        state.setVersionId(BRANCH);
        lenient().when(service.list(BRANCH)).thenReturn(List.of(
                item(1L, AgentCustomContextOwnerType.UNIVERSE, AgentCustomContextOwnerType.UNIVERSE_OWNER_KEY,
                        "join rule", true),
                item(2L, AgentCustomContextOwnerType.UNIVERSE, AgentCustomContextOwnerType.UNIVERSE_OWNER_KEY,
                        "retired rule", false)));
    }

    @Test
    void aListHasOffItemsToo_eachSayingWhetherItIsOn() throws Exception {
        JsonNode items = run(list, "ListContexts", Map.of("type", "memory")).path("data").path("items");

        assertThat(items).extracting(i -> i.path("name").asText() + "=" + i.path("active").asBoolean())
                .containsExactly("join rule=true", "retired rule=false");
    }

    @Test
    void anOffUniverseOwnedItemIsReadEditedAndDeleted() throws Exception {
        JsonNode read = run(get, "GetContext", Map.of("type", "memory", "name", "retired rule"));
        JsonNode edited = run(edit, "EditContext",
                Map.of("type", "memory", "name", "retired rule", "content", "new body"));
        JsonNode deleted = run(delete, "DeleteContext", Map.of("type", "memory", "name", "retired rule"));

        assertThat(read.path("data").path("content").asText()).isEqualTo("body of retired rule");
        assertThat(read.path("data").path("active").asBoolean(true)).isFalse();
        assertThat(edited.path("success").asBoolean()).isTrue();
        assertThat(deleted.path("success").asBoolean()).isTrue();
        verify(service).updateContentTrusted(2L, "new body", null);
        verify(service).deleteTrusted(2L);
    }

    private JsonNode run(Object handler, String tool, Map<String, Object> args) throws Exception {
        String out;
        if (handler instanceof ListContextHandler h) {
            out = h.execute(state, tool, args);
        } else if (handler instanceof GetContextHandler h) {
            out = h.execute(state, tool, args);
        } else if (handler instanceof EditContextHandler h) {
            out = h.execute(state, tool, args);
        } else {
            out = ((DeleteContextHandler) handler).execute(state, tool, args);
        }
        return JsonMappers.DEFAULT.readTree(out);
    }

    private static AgentCustomContext item(Long id, AgentCustomContextOwnerType ownerType, String ownerKey,
                                           String title, boolean on) {
        AgentCustomContext item = AgentCustomContext.builder().id(id).ownerType(ownerType).ownerKey(ownerKey)
                .kind(AgentCustomContextKind.MEMORY).title(title)
                .status(on ? AgentCustomContextStatus.ACTIVE : AgentCustomContextStatus.DEACTIVE).priority(0).build();
        item.setBody("body of " + title);
        return item;
    }
}
