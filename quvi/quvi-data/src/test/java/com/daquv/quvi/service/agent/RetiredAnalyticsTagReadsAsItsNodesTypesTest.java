package com.daquv.quvi.service.agent;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.junit.jupiter.api.Test;

import com.daquv.quvi.entity.AgentType;
import com.daquv.quvi.entity.TextStoreEntityType;
import com.daquv.quvi.repository.LayerVersionRepository;
import com.daquv.quvi.service.agentcustomcontext.AgentCustomContextService;
import com.daquv.quvi.service.TextStoreService;
import com.daquv.quvi.service.agentcustomcontext.CustomContextAgentTypes;
import com.daquv.quvi.service.agentcustomcontext.CustomContextScope;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Purpose: invariant — 은퇴한 ANALYTICS 로 저장된 태그는 그 node 가 옮겨 간 type(BOT·UTILITY)으로 읽히고, 버려져서 빈
 * 태그가 되지 않는다. custom context 항목은 그중 실을 수 있는 BOT 으로 읽힌다.
 *
 * <p>이 잠금이 없으면 깨지는 방식이 조용하다. 기동의 seed 는 이미 적힌 이름의 태그를 덮지 않아 기존 배포의 prospector
 * prompt 는 ANALYTICS 그대로 남는다. 모르는 이름을 버리는 읽기에 그대로 맡기면 태그가 비고, prompt·response format 의
 * 빈 태그는 universal 이라 그 prompt 가 모든 agent 의 선택지에 서고, custom context 의 빈 태그는 기본값 NL2SQL 이라
 * Prospector 에게 쓴 지시가 질의 agent 로 간다. 저장된 값은 그 이름을 다시 적을 때만 지금 이름으로 바뀐다 — 다른 이름의
 * 쓰기가 고쳐 적으면 손대지 않은 이름이 branch ↔ main diff 에 pipeline type 변경으로 선다.
 *
 * Rule: PL-I13, PL-I2b
 */
class RetiredAnalyticsTagReadsAsItsNodesTypesTest {

    @Test
    void promptTag_readsAsBotAndUtility_notUniversal() {
        TextStoreService textStore = mock(TextStoreService.class);
        when(textStore.read(eq(TextStoreEntityType.CONTEXT_SCOPE_VERSION), anyString(), eq("prompts")))
                .thenReturn("{\"prospector\":[\"ANALYTICS\"],\"utterance_rewrite\":[\"ANALYTICS\"]}");
        ContextScopeService scopes = new ContextScopeService(textStore, mock(LayerVersionRepository.class));

        assertThat(scopes.scopeOf(ContextScopeKind.PROMPT, 1L, "prospector"))
                .containsExactlyInAnyOrder(AgentType.BOT, AgentType.UTILITY);
        assertThat(scopes.scopeOf(ContextScopeKind.PROMPT, 1L, "utterance_rewrite"))
                .containsExactlyInAnyOrder(AgentType.BOT, AgentType.UTILITY);
    }

    @Test
    void writingOneName_leavesOtherNamesStoredValueAsIs() {
        Map<String, String> stored = new HashMap<>();
        stored.put("prompts", "{\"prospector\":[\"ANALYTICS\"],\"legacy\":[\"GONE\"],\"sql_gen\":[\"NL2SQL\"]}");
        TextStoreService textStore = mock(TextStoreService.class);
        when(textStore.read(eq(TextStoreEntityType.CONTEXT_SCOPE_VERSION), anyString(), anyString()))
                .thenAnswer(inv -> stored.get(inv.<String>getArgument(2)));
        when(textStore.readLocked(eq(TextStoreEntityType.CONTEXT_SCOPE_VERSION), anyString(), anyString()))
                .thenAnswer(inv -> stored.get(inv.<String>getArgument(2)));
        doAnswer(inv -> stored.put(inv.getArgument(2), inv.getArgument(3)))
                .when(textStore).write(eq(TextStoreEntityType.CONTEXT_SCOPE_VERSION), anyString(), anyString(), anyString());
        ContextScopeService scopes = new ContextScopeService(textStore, mock(LayerVersionRepository.class));

        scopes.set(ContextScopeKind.PROMPT, 1L, "sql_gen", List.of(AgentType.BOT));
        assertThat(scopes.seedIfAbsent(ContextScopeKind.PROMPT, 1L, "new_one", List.of(AgentType.NL2SQL))).isTrue();

        Map<String, Set<String>> raw = scopes.names(ContextScopeKind.PROMPT, 1L);
        assertThat(raw.get("prospector")).containsExactly("ANALYTICS");
        assertThat(raw.get("legacy")).containsExactly("GONE");
        assertThat(raw.get("sql_gen")).containsExactly("BOT");
        assertThat(raw.get("new_one")).containsExactly("NL2SQL");

        scopes.set(ContextScopeKind.PROMPT, 1L, "prospector", scopes.scopeOf(ContextScopeKind.PROMPT, 1L, "prospector"));
        assertThat(scopes.names(ContextScopeKind.PROMPT, 1L).get("prospector"))
                .as("그 이름의 다음 쓰기는 지금 이름을 적는다")
                .containsExactly("BOT", "UTILITY");
    }

    /** import 는 모르는 이름이 든 custom context 를 반영하지 않는다 — 읽기는 그 이름을 버리고 NL2SQL 로 채운다. */
    @Test
    void customContextImport_refusesAnUnknownName_butNotARetiredOrCurrentOne() {
        assertThat(AgentCustomContextService.unknownAgentTypeRefusal("GONE")).contains("GONE");
        assertThat(AgentCustomContextService.unknownAgentTypeRefusal("BOT, GONE")).contains("GONE");
        assertThat(AgentCustomContextService.unknownAgentTypeRefusal("ANALYTICS,BOT")).isNull();
        assertThat(AgentCustomContextService.unknownAgentTypeRefusal(" ")).isNull();
        assertThat(AgentCustomContextService.unknownAgentTypeRefusal(null)).isNull();
    }

    @Test
    void customContextTag_readsAsBot_notTheNl2sqlDefault() {
        Set<AgentType> read = CustomContextAgentTypes.parse("ANALYTICS");

        assertThat(new CustomContextScope(read, null).agentTypes()).containsExactly(AgentType.BOT);
    }

    @Test
    void utility_isNotAPlaceForCustomContext() {
        assertThat(CustomContextAgentTypes.loadable(AgentType.UTILITY))
                .as("UTILITY 에는 custom context 를 받는 node 가 없다 — 받게 되면 agent 가 된 것이라 UTILITY 를 떠난다")
                .isFalse();
        assertThat(CustomContextAgentTypes.loadable(AgentType.BOT)).isTrue();
        assertThat(new CustomContextScope(Set.of(AgentType.UTILITY), null).agentTypes())
                .as("UTILITY 만 든 항목은 어디에도 안 실린다 — 기본값 NL2SQL 로 떨어지면 질의 agent 에 실린다")
                .containsExactly(AgentType.UTILITY);
    }
}
