package com.daquv.quvi.service.agentcustomcontext;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;

import org.junit.jupiter.api.Test;

import com.daquv.quvi.config.bootstrap.SeedPromptLanguage;
import com.daquv.quvi.entity.AgentType;
import com.daquv.quvi.service.agentcustomcontext.SkillCatalogs.Skill;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Purpose: invariant — 고를 수 있는 모든 언어에 모든 제품 skill 의 판이 있고, 판들은 같은 절·코드 블록을 갖고, 한국어가 아닌
 * 판에는 한국어가 섞이지 않는다. 판이 빠지면 그 언어를 고른 배포는 기동하지 못하고, 한국어로 메우면 한 배포의 표준 context 에 두 언어가 남는다.
 *
 * Rule: CTX-C9, CTX-C10
 */
class ProductSkillEditionsTest {

    private static final Pattern HANGUL = Pattern.compile("\\p{IsHangul}");
    private static final Pattern HEADING = Pattern.compile("(?m)^#+ ");
    private static final Pattern FENCE = Pattern.compile("(?m)^```");

    @Test
    void everyLanguageHasEverySkill_atTheSameAgentsAndNodes() {
        List<Skill> korean = ProductSkills.all(SeedPromptLanguage.KOREAN);
        for (String language : SeedPromptLanguage.SUPPORTED) {
            List<Skill> edition = ProductSkills.all(language);
            assertThat(edition).as("%s 판", language).hasSameSizeAs(korean);
            for (int i = 0; i < korean.size(); i++) {
                assertThat(edition.get(i).nodes()).as("%s 판의 %s", language, edition.get(i).name())
                        .isEqualTo(korean.get(i).nodes());
            }
            for (AgentType type : AgentType.values()) {
                assertThat(ProductSkills.forAgent(type, language)).as("%s 판의 %s", language, type)
                        .hasSameSizeAs(ProductSkills.forAgent(type, SeedPromptLanguage.KOREAN));
            }
        }
    }

    // 한국어 판만 고치고 다른 판을 두면 언어를 고른 배포만 옛 규칙으로 답한다 — 번역은 비교할 수 없으니 뼈대를 맞춘다.
    @Test
    void everyEditionHasTheSameSectionsAndCodeBlocks() {
        List<Skill> korean = ProductSkills.all(SeedPromptLanguage.KOREAN);
        List<String> violations = new ArrayList<>();
        for (String language : SeedPromptLanguage.SUPPORTED) {
            List<Skill> edition = ProductSkills.all(language);
            for (int i = 0; i < korean.size(); i++) {
                String ko = korean.get(i).body();
                String other = edition.get(i).body();
                if (count(HEADING, ko) != count(HEADING, other) || count(FENCE, ko) != count(FENCE, other)) {
                    violations.add(language + ": " + edition.get(i).name() + " 의 절·코드 블록 수가 한국어 판 "
                            + korean.get(i).name() + " 과 다르다");
                }
            }
        }
        assertThat(violations).isEmpty();
    }

    @Test
    void nonKoreanEditionsCarryNoKorean() {
        List<String> violations = new ArrayList<>();
        for (String language : SeedPromptLanguage.SUPPORTED) {
            if (SeedPromptLanguage.KOREAN.equals(language)) {
                continue;
            }
            for (Skill s : ProductSkills.all(language)) {
                if (s.when().isBlank() || s.body().isBlank()) {
                    violations.add(language + ": " + s.name() + " 의 적용 조건이나 본문이 비었다");
                }
                for (String text : List.of(s.name(), s.when(), s.body())) {
                    if (HANGUL.matcher(text).find()) {
                        violations.add(language + ": " + s.name() + " 에 한국어가 있다");
                        break;
                    }
                }
            }
        }
        assertThat(violations).isEmpty();
    }

    /** 이름이 Skill 의 인자라, 언어를 바꾼 뒤 그 이름의 custom skill 이 조용히 사라지지 않게 모든 판의 이름을 막는다. */
    @Test
    void ownsTheNamesOfEveryEdition() {
        for (String language : SeedPromptLanguage.SUPPORTED) {
            for (Skill s : ProductSkills.all(language)) {
                assertThat(ProductSkills.owns(s.name())).as("%s 판의 %s", language, s.name()).isTrue();
            }
        }
    }

    @Test
    void aLanguageWithoutAnEditionIsNamedAndRefused() {
        for (String language : SeedPromptLanguage.SUPPORTED) {
            ProductSkills.requireEdition(language);
        }
        assertThatThrownBy(() -> ProductSkills.requireEdition("xx"))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("xx")
                .hasMessageContaining("skills/");
    }

    @Test
    void anEntryLackingItsEdition_isNamedAndNotFilledFromKorean() {
        String manifest = """
                skills:
                  - name: 판 있는 절차
                    when: 언제나
                    en:
                      name: Procedure with edition
                      when: Always
                    agentTypes: [BOT]
                    file: skills/a.md
                  - name: 판 없는 절차
                    when: 언제나
                    en:
                      name: Procedure without condition
                    agentTypes: [BOT]
                    file: skills/b.md
                """;
        Map<String, String> bodies = Map.of("seed/skills/a.md", "본문 a", "seed/skills/b.md", "본문 b",
                "seed/skills/en/a.md", "body a", "seed/skills/en/b.md", "body b");

        assertThatThrownBy(() -> ProductSkillsTest.parse(manifest, "en", bodies))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("skills/b.md")
                .hasMessageContaining("en");

        String withCondition = manifest.replace("Procedure without condition\n",
                "Procedure without condition\n      when: Always\n");
        assertThatThrownBy(() -> ProductSkillsTest.parse(withCondition, "en",
                Map.of("seed/skills/en/a.md", "body a", "seed/skills/b.md", "본문 b")))
                .as("영어 본문이 없으면 한국어 본문으로 메우지 않는다")
                .hasMessageContaining("seed/skills/en/b.md");
    }

    private static long count(Pattern p, String text) {
        return p.matcher(text).results().count();
    }
}
