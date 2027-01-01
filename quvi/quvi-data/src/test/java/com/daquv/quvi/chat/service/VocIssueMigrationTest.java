package com.daquv.quvi.chat.service;

import com.daquv.quvi.BaseIntegrationTest;
import com.daquv.quvi.chat.entity.ChatTextStoreEntityType;
import com.daquv.quvi.chat.entity.ChatVoc;
import com.daquv.quvi.chat.repository.ChatVocRepository;
import com.daquv.quvi.dto.issue.IssueDto;
import com.daquv.quvi.dto.issue.IssueEventDto;
import com.daquv.quvi.service.issue.IssueService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.util.ReflectionTestUtils;

import java.time.LocalDateTime;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Purpose: invariant — Issue 가 생기기 전에 들어온 신고는 신고 Issue 로 옮겨진다. 대화는 쓴 시각 그대로 옮겨지고(옮긴 때로 찍히면
 *          누가 먼저 말했는지가 사라진다), 답변된 신고는 닫힌 Issue, 신고자가 마지막에 말한 신고는 열린 Issue 가 된다. 같은 신고를
 *          두 번 옮기지 않는다.
 *
 * Rule: VOC-I18
 */
class VocIssueMigrationTest extends BaseIntegrationTest {

    private static final Long UNIVERSE = 930_101L;
    private static final String REPORTER = "voc-migration-reporter";
    private static final LocalDateTime T0 = LocalDateTime.of(2026, 9, 1, 10, 0, 0);

    @Autowired private ChatVocService chatVocService;
    @Autowired private ChatVocRepository chatVocRepository;
    @Autowired private ChatTextStoreService chatTextStoreService;
    @Autowired private IssueService issueService;

    @Test
    void 답변된_옛_신고는_대화와_시각째_닫힌_Issue_로_옮겨진다() {
        ChatVoc voc = legacy(T0, T0.plusHours(1), null);
        thread(voc, "[{\"role\":\"OPERATOR\",\"userId\":\"op\",\"body\":\"확인했습니다\",\"at\":\"2026-09-01T11:00:00\"}]");

        assertThat(chatVocService.migrate(voc.getVocId())).isTrue();

        IssueDto issue = issueService.get(UNIVERSE, chatVocRepository.findById(voc.getVocId()).orElseThrow().getIssueId());
        assertThat(issue.kind()).isEqualTo("VOC");
        assertThat(issue.state()).isEqualTo("CLOSED");
        assertThat(issue.createdAt()).isEqualTo(T0);
        assertThat(issue.body()).isEqualTo("[틀린 숫자] 합계");
        IssueEventDto answer = issue.events().stream().filter(e -> "VOC_ANSWERED".equals(e.type())).findFirst().orElseThrow();
        assertThat(answer.body()).isEqualTo("확인했습니다");
        assertThat(answer.createdAt()).isEqualTo(T0.plusHours(1));
    }

    @Test
    void 신고자가_마지막에_말한_옛_신고는_열린_Issue_가_된다() {
        ChatVoc voc = legacy(T0, T0.plusHours(1), T0.plusHours(2));
        thread(voc, "[{\"role\":\"OPERATOR\",\"userId\":\"op\",\"body\":\"확인했습니다\",\"at\":\"2026-09-01T11:00:00\"},"
                + "{\"role\":\"REPORTER\",\"userId\":\"" + REPORTER + "\",\"body\":\"아직 다릅니다\",\"at\":\"2026-09-01T12:00:00\"}]");

        chatVocService.migrate(voc.getVocId());

        IssueDto issue = issueService.get(UNIVERSE, chatVocRepository.findById(voc.getVocId()).orElseThrow().getIssueId());
        assertThat(issue.state()).isEqualTo("OPEN");
        assertThat(issue.events()).extracting(IssueEventDto::type)
                .containsSubsequence("CREATED", "VOC_ANSWERED", "VOC_REPLIED");
    }

    @Test
    void 같은_신고를_두_번_옮기지_않는다() {
        ChatVoc voc = legacy(T0, null, null);

        assertThat(chatVocService.migrate(voc.getVocId())).isTrue();
        assertThat(chatVocService.migrate(voc.getVocId())).isFalse();

        assertThat(chatVocRepository.findIdsWithoutIssue()).doesNotContain(voc.getVocId());
        assertThat(issueService.search(UNIVERSE, new IssueService.Search(null, "VOC", null, REPORTER, null, null, null),
                0, 50).total()).isEqualTo(1L);
    }

    private ChatVoc legacy(LocalDateTime registeredAt, LocalDateTime answeredAt, LocalDateTime repliedAt) {
        ChatVoc voc = ChatVoc.builder().userId(REPORTER).universeId(UNIVERSE).workflowId("wf-legacy")
                .sessionId("sess-legacy").registeredAt(registeredAt).build();
        ReflectionTestUtils.setField(voc, "answeredAt", answeredAt);
        ReflectionTestUtils.setField(voc, "repliedAt", repliedAt);
        voc = chatVocRepository.saveAndFlush(voc);
        chatTextStoreService.write(ChatTextStoreEntityType.VOC, String.valueOf(voc.getVocId()), "content", "[틀린 숫자] 합계");
        return voc;
    }

    private void thread(ChatVoc voc, String json) {
        chatTextStoreService.write(ChatTextStoreEntityType.VOC, String.valueOf(voc.getVocId()), "thread", json);
    }
}
