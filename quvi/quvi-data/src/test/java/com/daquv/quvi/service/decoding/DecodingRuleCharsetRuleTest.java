package com.daquv.quvi.service.decoding;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import com.daquv.quvi.dto.decoding.DecodingRuleDto;
import com.daquv.quvi.dto.decoding.DecodingRuleTargetDto;
import com.daquv.quvi.entity.DecodingCharset;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.fixture.UserFixtures;
import com.daquv.quvi.repository.UserRepository;
import com.daquv.quvi.service.sl.BaseSlIntegrationTest;
import com.daquv.quvi.service.sl.SlVersionService;

/**
 * Purpose: invariant — 답변 본문 규칙(CHARSET_PENALTY)은 어휘 안의 조합으로만 저장된다: Orchestrator node 와 ANSWER_TEXT site 에,
 * column 없이 {@code *} 하나로, 강도와 문자 집합이 있고 집합 이름이 모두 어휘에 있을 때. 값 규칙의 {@code *} 와 같은 target 을 쓰지만
 * 서로의 자연키를 막지 않고, 값 규칙의 기본 강도가 되지 않는다.
 *
 * Rule: DR-I10, DR-I12
 */
@DisplayName("답변 본문 규칙 — 어휘 안의 node·site·설정만 저장된다")
class DecodingRuleCharsetRuleTest extends BaseSlIntegrationTest {

    private static final Integer DB_CONN_ID = 1;
    private static final String WRITER = "charset-writer";

    @Autowired private SlVersionService versionService;
    @Autowired private DecodingRuleService ruleService;
    @Autowired private DecodingRulePayloadSource payloadSource;
    @Autowired private UserRepository userRepository;

    private Long branch;

    @BeforeEach
    void setUp() {
        userRepository.save(UserFixtures.createUser(WRITER));
        Long universeId = universeIdFor(DB_CONN_ID);
        versionService.createVersionForUniverse(universeId, "initial main");
        branch = versionService.createBranchForUniverse(universeId,
                "cs-" + UUID.randomUUID().toString().substring(0, 8), "charset rule", "tester").getVersionId();
    }

    private static DecodingRuleDto charset(Map<String, String> params) {
        return DecodingRuleDto.builder().kind("CHARSET_PENALTY").params(params).build();
    }

    @Test
    @DisplayName("node·site 를 비우면 kind 의 것이 되고, 집합은 어휘 순으로 한 번씩만 저장된다")
    void identityComesFromTheKind_andSetsAreNormalized() {
        DecodingRuleDto saved = ruleService.create(WRITER,
                charset(Map.of("strength", "10", "sets", " shinjitai, han ,HAN")), branch);

        assertThat(saved.getNodeType()).isEqualTo("ORCHESTRATOR");
        assertThat(saved.getSite()).isEqualTo("ANSWER_TEXT");
        assertThat(saved.getTargetKey()).isEqualTo("*");
        assertThat(saved.getParams()).containsEntry("strength", "10").containsEntry("sets", "HAN,SHINJITAI")
                .doesNotContainKeys("operator", "schedule");
        assertThat(payloadSource.selectCharset(branch).sets())
                .containsExactly(DecodingCharset.HAN, DecodingCharset.SHINJITAI);
    }

    @Test
    @DisplayName("어휘 밖의 node·site·집합, 빈 집합, 강도 없음, column 은 거절되고 아무것도 쓰이지 않는다")
    void outsideTheVocabularyIsRejected() {
        assertThatThrownBy(() -> ruleService.create(WRITER, DecodingRuleDto.builder().kind("CHARSET_PENALTY")
                .nodeType("SQL_AGENT").params(Map.of("strength", "5", "sets", "HAN")).build(), branch))
                .isInstanceOf(BusinessException.class).hasMessageContaining("ORCHESTRATOR");
        assertThatThrownBy(() -> ruleService.create(WRITER, DecodingRuleDto.builder().kind("CHARSET_PENALTY")
                .site("VALUE").params(Map.of("strength", "5", "sets", "HAN")).build(), branch))
                .isInstanceOf(BusinessException.class).hasMessageContaining("ANSWER_TEXT");
        assertThatThrownBy(() -> ruleService.create(WRITER, charset(Map.of("strength", "5", "sets", "KLINGON")), branch))
                .isInstanceOf(BusinessException.class).hasMessageContaining("KLINGON");
        assertThatThrownBy(() -> ruleService.create(WRITER, charset(Map.of("strength", "5", "sets", " , ")), branch))
                .isInstanceOf(BusinessException.class).hasMessageContaining("sets");
        assertThatThrownBy(() -> ruleService.create(WRITER, charset(Map.of("strength", "5")), branch))
                .isInstanceOf(BusinessException.class).hasMessageContaining("sets");
        assertThatThrownBy(() -> ruleService.create(WRITER, charset(Map.of("sets", "HAN")), branch))
                .isInstanceOf(BusinessException.class).hasMessageContaining("strength");
        assertThatThrownBy(() -> ruleService.create(WRITER, charset(Map.of("strength", "11", "sets", "HAN")), branch))
                .isInstanceOf(BusinessException.class).hasMessageContaining("strength");
        assertThatThrownBy(() -> ruleService.create(WRITER,
                charset(Map.of("strength", "5", "sets", "HAN", "operator", WRITER)), branch))
                .isInstanceOf(BusinessException.class).hasMessageContaining("operator");
        assertThatThrownBy(() -> ruleService.create(WRITER, DecodingRuleDto.builder().kind("CHARSET_PENALTY")
                .target(new DecodingRuleTargetDto(1L, null, null, "bank", "bank_cd"))
                .params(Map.of("strength", "5", "sets", "HAN")).build(), branch))
                .isInstanceOf(BusinessException.class).hasMessageContaining("column");
        assertThatThrownBy(() -> ruleService.create(WRITER,
                DecodingRuleDto.builder().kind("SOMETHING_NEW").params(Map.of("strength", "5")).build(), branch))
                .isInstanceOf(BusinessException.class).hasMessageContaining("CHARSET_PENALTY");

        assertThat(ruleService.list(branch)).isEmpty();
    }

    @Test
    @DisplayName("TEMPLATE_GRAMMAR 는 강도만 받고 column·sets 는 거절한다")
    void templateGrammarTakesStrengthOnly() {
        DecodingRuleDto saved = ruleService.create(WRITER, DecodingRuleDto.builder().kind("TEMPLATE_GRAMMAR")
                .params(Map.of("strength", "10")).build(), branch);
        assertThat(saved.getNodeType()).isEqualTo("ORCHESTRATOR");
        assertThat(saved.getSite()).isEqualTo("TEMPLATE");
        assertThat(saved.getParams()).containsOnlyKeys("strength");
        assertThat(payloadSource.selectTemplateStrength(branch)).contains(10);
        assertThatThrownBy(() -> ruleService.create(WRITER, DecodingRuleDto.builder().kind("TEMPLATE_GRAMMAR")
                .params(Map.of("strength", "1", "sets", "HAN")).build(), branch))
                .isInstanceOf(BusinessException.class).hasMessageContaining("sets");
        assertThatThrownBy(() -> ruleService.create(WRITER, DecodingRuleDto.builder().kind("TEMPLATE_GRAMMAR")
                .params(Map.of()).build(), branch))
                .isInstanceOf(BusinessException.class).hasMessageContaining("strength");
    }

    @Test
    @DisplayName("Version 에 하나뿐이고, 값 규칙의 * 와 서로의 자연키·기본 강도를 침범하지 않는다")
    void oneRuleAndNoClashWithTheValueRuleDefault() {
        ruleService.create(WRITER, DecodingRuleDto.builder().params(Map.of("strength", "3")).build(), branch);
        DecodingRuleDto saved = ruleService.create(WRITER, charset(Map.of("strength", "10", "sets", "CYRILLIC")), branch);

        assertThatThrownBy(() -> ruleService.create(WRITER, charset(Map.of("strength", "1", "sets", "HAN")), branch))
                .isInstanceOf(BusinessException.class).hasMessageContaining("이미");
        assertThat(ruleService.list(branch)).extracting(DecodingRuleDto::getKind)
                .containsExactlyInAnyOrder("VALUE_PENALTY", "CHARSET_PENALTY");
        assertThat(payloadSource.select(branch).defaultStrength()).as("the charset rule is not the default strength")
                .isEqualTo(3);

        DecodingRuleDto edited = ruleService.update(WRITER, saved.getId(), DecodingRuleDto.builder()
                .kind("CHARSET_PENALTY").params(Map.of("strength", "0", "sets", "HAN,KATAKANA")).enabled(false).build());
        assertThat(edited.getParams()).containsEntry("sets", "HAN,KATAKANA");
        assertThat(payloadSource.selectCharset(branch)).as("a rule turned off is not selected").isNull();
        assertThat(ruleService.list(branch).stream().filter(r -> "CHARSET_PENALTY".equals(r.getKind())).toList())
                .hasSize(1);
        assertThatThrownBy(() -> ruleService.update(WRITER, saved.getId(),
                DecodingRuleDto.builder().params(Map.of("strength", "3")).build()))
                .as("a kind cannot be changed by leaving it out")
                .isInstanceOf(BusinessException.class);
        assertThat(List.of(DecodingCharset.values())).extracting(Enum::name)
                .containsExactly("HAN", "TRADITIONAL", "SIMPLIFIED", "SHINJITAI", "HIRAGANA", "KATAKANA", "CYRILLIC");
    }
}
