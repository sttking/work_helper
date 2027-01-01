package com.daquv.quvi.service.mcp.server;

import com.daquv.quvi.entity.AgentCustomContextOwnerType;
import com.daquv.quvi.service.agentcustomcontext.SkillCatalogs.Skill;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Purpose: invariant — custom skill 의 이름은 사람이 쓴 제목이 어떻든 Agent Skills 의 이름 규칙(영문 소문자·숫자·{@code -},
 * 64자 이하)을 지킨다. 같은 이름으로 줄어든 두 번째 skill 이 해시 꼬리를 받아도 마찬가지다.
 *
 * Rule: MSF-IC3
 */
class McpSkillNameTest {

    private static final String NAME_RULE = "[a-z0-9]+(-[a-z0-9]+)*";

    private static Skill skill(String title) {
        return new Skill(title, null, "body", AgentCustomContextOwnerType.UNIVERSE);
    }

    @Test
    void aSecondLongTitleThatReducesToTheSameNameStaysWithinTheLimit() {
        String base = "monthly closing report for the finance team ".repeat(3);
        List<McpCustomContext.SkillFile> files = McpCustomContext.skillFiles(List.of(
                skill(base + "A"), skill(base + "B"), skill(base + "C")));

        assertThat(files).hasSize(3);
        assertThat(files).extracting(McpCustomContext.SkillFile::name).doesNotHaveDuplicates()
                .allSatisfy(name -> assertThat(name).hasSizeLessThanOrEqualTo(64).matches(NAME_RULE));
        for (McpCustomContext.SkillFile file : files) {
            assertThat(file.uri()).isEqualTo("skill://" + file.name() + "/SKILL.md");
            assertThat(file.content()).startsWith("---\nname: " + file.name() + "\n");
        }
    }

    @Test
    void aTitleWithNoAsciiLeftIsNamedByItsHashAndKeptAtTheHeadOfTheBody() {
        List<McpCustomContext.SkillFile> files = McpCustomContext.skillFiles(List.of(skill("월말 결산"),
                skill("월말 결산")));

        assertThat(files).extracting(McpCustomContext.SkillFile::name).doesNotHaveDuplicates()
                .allSatisfy(name -> assertThat(name).hasSizeLessThanOrEqualTo(64).matches(NAME_RULE));
        assertThat(files.get(0).content()).contains("\n# 월말 결산\n");
    }
}
