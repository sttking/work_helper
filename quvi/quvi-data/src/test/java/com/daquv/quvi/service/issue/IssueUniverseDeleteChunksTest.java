package com.daquv.quvi.service.issue;

import com.daquv.quvi.entity.Issue;
import com.daquv.quvi.entity.IssueEventType;
import com.daquv.quvi.repository.IssueEventRepository;
import com.daquv.quvi.repository.IssueLinkRepository;
import com.daquv.quvi.repository.IssueRepository;
import com.daquv.quvi.service.TextStoreService;
import com.daquv.quvi.util.InListChunks;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;

import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.stream.LongStream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Purpose: property — Universe 해체가 지우는 Issue 가 1000개를 넘어도 어느 쿼리의 IN 인자도 {@link InListChunks#SIZE} 를
 * 넘지 않고, 모든 Issue 가 지워진다. Oracle 은 1000개를 넘는 IN 에서 실패해 해체가 DELETING 에 머문다.
 */
class IssueUniverseDeleteChunksTest {

    @Test
    void Issue_가_1000개를_넘는_Universe_도_IN_한도_안에서_다_지운다() {
        int count = 1_100;
        List<Issue> issues = LongStream.rangeClosed(1, count).mapToObj(id -> {
            Issue issue = mock(Issue.class);
            when(issue.getIssueId()).thenReturn(id);
            return issue;
        }).toList();
        IssueRepository issueRepository = mock(IssueRepository.class);
        when(issueRepository.findByUniverseId(anyLong())).thenReturn(issues);
        IssueEventRepository eventRepository = mock(IssueEventRepository.class);
        IssueLinkRepository linkRepository = mock(IssueLinkRepository.class);

        List<Integer> sizes = new ArrayList<>();
        List<Long> deleted = new ArrayList<>();
        when(eventRepository.findByIssueIdInAndType(any(), any(IssueEventType.class))).thenAnswer(call -> {
            sizes.add(((Collection<?>) call.getArgument(0)).size());
            return List.of();
        });
        Mockito.doAnswer(call -> sizes.add(((Collection<?>) call.getArgument(0)).size()))
                .when(eventRepository).deleteByIssueIdIn(any());
        Mockito.doAnswer(call -> sizes.add(((Collection<?>) call.getArgument(0)).size()))
                .when(linkRepository).deleteByIssueIdIn(any());
        Mockito.doAnswer(call -> {
            Collection<Long> ids = call.getArgument(0);
            sizes.add(ids.size());
            deleted.addAll(ids);
            return null;
        }).when(issueRepository).deleteAllById(any());

        // 해체 경로가 쓰지 않는 협력자는 null 로 둔다.
        IssueService service = new IssueService(issueRepository, eventRepository, linkRepository,
                mock(TextStoreService.class), null, null, null, null, null, null, null, null, null);

        service.deleteUniverse(1L);

        assertThat(deleted).hasSize(count).doesNotHaveDuplicates();
        assertThat(sizes).isNotEmpty().allSatisfy(size -> assertThat(size).isLessThanOrEqualTo(InListChunks.SIZE));
    }
}
