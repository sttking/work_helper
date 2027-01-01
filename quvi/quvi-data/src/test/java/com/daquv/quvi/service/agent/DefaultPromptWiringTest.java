package com.daquv.quvi.service.agent;

import com.daquv.quvi.entity.NodeConfig;
import com.daquv.quvi.entity.NodeType;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Purpose: invariant — node 행이 태어날 때의 프롬프트 배선은 표준 prompt 의 description 이름 관례로 정해진다:
 * system 은 {@code seed - system}, user 는 {@code seed - user} 없으면 {@code seed}. 같은 역할의 운영자 행
 * ({@code system} 등)은 고르지 않는다. node 가 이름을 따로 댄 경우 그 이름만 보고, 카탈로그에 없는 이름은 적지
 * 않는다. 한쪽이라도 적힌 행은 손대지 않는다.
 *
 * Rule: CTX-C8, PL-A4, PL-I6c
 */
class DefaultPromptWiringTest {

    @Test
    void systemAndUserAreChosenByTheirConventionalNames() {
        DefaultPromptWiring.Choice c = DefaultPromptWiring.choose(
                NodeType.CONTEXT_COMPACT, List.of("system", "seed - system", "seed - user"));
        assertThat(c.system()).isEqualTo("seed - system");
        assertThat(c.user()).isEqualTo("seed - user");
    }

    @Test
    void aLoneSingleServesAsTheUserPrompt() {
        DefaultPromptWiring.Choice c = DefaultPromptWiring.choose(
                NodeType.LABEL, List.of("seed"));
        assertThat(c.system()).isNull();
        assertThat(c.user()).isEqualTo("seed");
    }

    @Test
    void userWinsOverSingleWhenBothExist() {
        DefaultPromptWiring.Choice c = DefaultPromptWiring.choose(
                NodeType.LABEL, List.of("seed", "seed - user"));
        assertThat(c.user()).isEqualTo("seed - user");
    }

    /** 예약어 이전 이름은 운영자 행이다 — 새 node 가 그것을 고르면 표준값이 갱신돼도 그 node 는 모른다. */
    @Test
    void operatorRowsUnderTheOldConventionalNamesAreNotChosen() {
        DefaultPromptWiring.Choice c = DefaultPromptWiring.choose(
                NodeType.CONTEXT_COMPACT, List.of("system", "user", "default"));
        assertThat(c.isEmpty()).isTrue();
    }

    @Test
    void aNodeWithSeveralUserVariantsTakesOnlyTheOneItNames() {
        List<String> sqlAgent = List.of("seed - system", "seed - user.gettable", "seed - user.tableselector");
        DefaultPromptWiring.Choice c = DefaultPromptWiring.choose(NodeType.SQL_AGENT, sqlAgent);
        assertThat(c.system()).isEqualTo("seed - system");
        assertThat(c.user()).isEqualTo("seed - user.gettable");
    }

    @Test
    void aNamedVariantMissingFromTheCatalogIsNotInvented() {
        DefaultPromptWiring.Choice c = DefaultPromptWiring.choose(
                NodeType.SQL_AGENT, List.of("seed - system", "seed - user"));
        assertThat(c.system()).isEqualTo("seed - system");
        assertThat(c.user()).as("관례 이름 seed - user 가 있어도 sql_agent 는 seed - user.gettable 만 본다").isNull();
    }

    @Test
    void anEmptyCatalogLeavesTheRowUntouched() {
        NodeConfig nc = NodeConfig.builder().nodeType(NodeType.REWRITE_ADVERSARY).contextName("rewrite_adversary").build();
        boolean wrote = DefaultPromptWiring.apply(nc,
                DefaultPromptWiring.choose(NodeType.REWRITE_ADVERSARY, List.of()));
        assertThat(wrote).isFalse();
        assertThat(nc.getSystemPromptDescription()).isNull();
        assertThat(nc.getUserPromptDescription()).isNull();
    }

    @Test
    void aRowWithEitherSideSetIsTheOperatorsAndNotUnwired() {
        NodeConfig onlySystem = NodeConfig.builder().nodeType(NodeType.QUVI_BOT).build();
        onlySystem.setSystemPromptDescription("system");
        NodeConfig onlyUser = NodeConfig.builder().nodeType(NodeType.LABEL).build();
        onlyUser.setUserPromptDescription("default");
        NodeConfig neither = NodeConfig.builder().nodeType(NodeType.LABEL).build();

        assertThat(DefaultPromptWiring.isUnwired(onlySystem)).isFalse();
        assertThat(DefaultPromptWiring.isUnwired(onlyUser)).isFalse();
        assertThat(DefaultPromptWiring.isUnwired(neither)).isTrue();
    }
}
