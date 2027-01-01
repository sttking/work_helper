package com.daquv.quvi.service.issue;

import com.daquv.quvi.entity.Issue;
import com.daquv.quvi.entity.IssueEvent;
import com.daquv.quvi.entity.IssueEventType;
import com.daquv.quvi.entity.IssueKind;
import com.daquv.quvi.repository.IssueEventRepository;
import com.daquv.quvi.repository.IssueLinkRepository;
import com.daquv.quvi.repository.IssueRepository;
import com.daquv.quvi.repository.UniverseRepository;
import com.daquv.quvi.repository.WorkflowRepository;
import com.daquv.quvi.service.TextStoreService;
import com.daquv.quvi.service.workflow.TurnAccess;
import com.daquv.quvi.util.InListChunks;
import org.junit.jupiter.api.Test;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.test.util.ReflectionTestUtils;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.stream.LongStream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Purpose: property — 한 Universe 의 QuFeed Issue 가 1000개를 넘어도 보낸 알림 줄 읽기와 묶음 닫기의 IN 인자가
 * {@link InListChunks#SIZE} 를 넘지 않고, 모든 Issue 의 줄을 읽는다. Oracle 은 1000개를 넘는 IN 에서 실패해 QuFeed 찾기와
 * 받는 곳·Trigger 삭제 뒤의 묶음 닫기가 매번 실패한다.
 */
class QuFeedThreadChunksTest {

    private static final int COUNT = 1_100;

    @Test
    void QuFeed_Issue_가_1000개를_넘어도_IN_한도_안에서_줄을_다_읽고_닫는다() {
        List<Issue> issues = LongStream.rangeClosed(1, COUNT).mapToObj(id -> {
            Issue issue = Issue.builder().universeId(1L).title("t").kind(IssueKind.QUFEED).build();
            ReflectionTestUtils.setField(issue, "issueId", id);
            return issue;
        }).toList();
        IssueRepository issueRepository = mock(IssueRepository.class);
        when(issueRepository.findByUniverseIdAndKind(anyLong(), eq(IssueKind.QUFEED))).thenReturn(issues);
        IssueEventRepository eventRepository = mock(IssueEventRepository.class);
        List<Integer> sizes = new ArrayList<>();
        when(eventRepository.findByIssueIdInAndType(any(), any(IssueEventType.class))).thenAnswer(call -> {
            Collection<Long> ids = call.getArgument(0);
            IssueEventType type = call.getArgument(1);
            sizes.add(ids.size());
            return ids.stream().map(id -> type == IssueEventType.CREATED
                    ? event(id, id, type, QuFeedThreadService.threadMark("ops", null))
                    : event(id, COUNT + id, type, QuFeedThreadService.SENT_MARK + "k" + id)).toList();
        });
        QuFeedThreadService service = new QuFeedThreadService(issueRepository, eventRepository,
                mock(IssueLinkRepository.class), mock(TextStoreService.class), mock(UniverseRepository.class),
                mock(ApplicationEventPublisher.class), mock(WorkflowRepository.class), mock(TurnAccess.class));

        List<QuFeedThreadService.SentLine> lines = service.sentLines(1L, null);
        assertThat(lines).hasSize(COUNT).allSatisfy(l -> assertThat(l.recipient()).isEqualTo("ops"));
        assertThat(service.endNotificationThreads(1L, "admin1", "ops", null)).isEqualTo(COUNT);
        assertThat(sizes).isNotEmpty().allSatisfy(size -> assertThat(size).isLessThanOrEqualTo(InListChunks.SIZE));
    }

    private static IssueEvent event(Long issueId, Long eventId, IssueEventType type, String detail) {
        IssueEvent e = IssueEvent.builder().issueId(issueId).type(type).detail(detail)
                .createdAt(LocalDateTime.of(2026, 1, 1, 9, 0)).build();
        ReflectionTestUtils.setField(e, "issueEventId", eventId);
        return e;
    }
}
