package com.daquv.quviagent.session;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;

/**
 * invariant — an empty conversation offers the person's Universe's Starter Questions from the prompts the attached
 * quvi lists to that person: the list is read with the token minted for that person, so the data side answers with that
 * person's Universe and permissions, and no tool is called for it. Only a prompt that takes no arguments is a first
 * question, worded by its title (else its name). Whether the list can be redrawn is what the server's list says. A quvi
 * that lists no prompts, whose prompt list fails or that answers with something it cannot read gives no Universe
 * lines — the empty conversation is never refused for it.
 *
 * Rule: SQ-I3
 */
class UniverseStarterQuestionsTest extends QuviDataSessionTestBase {

    // 부른 사람마다 다른 prompt — 토큰의 사람이 문장에 들어 누구로 읽혔는지 보인다. 인자를 받는 prompt 는 첫 질문이 아니다.
    private void universeListsPromptsForTheCaller() {
        QUVI_DATA.prompts = token -> {
            String who = token.substring(token.indexOf('|') + 1);
            return Map.of("prompts", List.of(
                    Map.of("name", "pinned", "title", "pinned for " + who),
                    Map.of("name", "shared line"),
                    Map.of("name", "drawn", "title", "drawn for " + who),
                    Map.of("name", "by-region", "title", "sales of a region",
                            "arguments", List.of(Map.of("name", "region", "required", true)))),
                    "_meta", Map.of("com.daquv.quvi/redrawable", true));
        };
    }

    private Reply offered(String auth) throws Exception {
        Reply reply = get("/api/starter-questions", auth);
        assertThat(reply.status()).as(String.valueOf(reply.body())).isEqualTo(200);
        return reply;
    }

    private static List<String> questions(Reply reply) {
        List<String> out = new ArrayList<>();
        reply.body().path("questions").forEach(q -> out.add(q.path("question").asText()));
        return out;
    }

    @Test
    void eachPersonReadsTheirOwnUniversesLinesWithTheirOwnToken() throws Exception {
        universeListsPromptsForTheCaller();

        Reply ada = offered(ADA);
        Reply bob = offered(BOB);

        assertThat(questions(ada)).containsExactly("pinned for ada", "shared line", "drawn for ada");
        assertThat(ada.body().path("redrawable").asBoolean()).isTrue();
        assertThat(questions(bob)).containsExactly("pinned for bob", "shared line", "drawn for bob");
        assertThat(questions(bob)).as("a prompt that takes arguments is no first question")
                .doesNotContain("sales of a region", "by-region");
        assertThat(QUVI_DATA.promptReads).containsExactly("minted|ada", "minted|bob");
        assertThat(QUVI_DATA.calls).as("no tool is called for the list").isEmpty();
    }

    @Test
    void aQuviThatListsNoPromptsGivesNoUniverseLines() throws Exception {
        Reply ada = offered(ADA);

        assertThat(questions(ada)).isEmpty();
        assertThat(ada.body().path("redrawable").asBoolean(true)).isFalse();
        assertThat(QUVI_DATA.calls).isEmpty();
    }

    @Test
    void aFailingPromptListGivesAnEmptyListNotAnError() throws Exception {
        QUVI_DATA.prompts = token -> Map.of("error", Map.of("code", -32603, "message", "closed by Tool Policy"));

        Reply ada = offered(ADA);

        assertThat(questions(ada)).isEmpty();
        assertThat(ada.body().path("redrawable").asBoolean(true)).isFalse();
        assertThat(QUVI_DATA.promptReads).containsExactly("minted|ada");
    }

    @Test
    void aListItCannotReadGivesAnEmptyListNotAnError() throws Exception {
        QUVI_DATA.prompts = token -> Map.of("prompts", "not a list");

        assertThat(questions(offered(ADA))).isEmpty();
    }
}
