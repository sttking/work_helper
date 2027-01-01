package com.daquv.quvi.repository;

import com.daquv.quvi.entity.IssueEvent;
import com.daquv.quvi.entity.IssueEventType;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Collection;
import java.util.List;
import java.util.Optional;

public interface IssueEventRepository extends JpaRepository<IssueEvent, Long> {

    List<IssueEvent> findByIssueIdOrderByIssueEventIdAsc(Long issueId);

    Optional<IssueEvent> findFirstByTypeAndDetail(IssueEventType type, String detail);

    List<IssueEvent> findByTypeAndDetailOrderByIssueEventIdDesc(IssueEventType type, String detail);

    List<IssueEvent> findByIssueIdInAndType(Collection<Long> issueIds, IssueEventType type);

    void deleteByIssueIdIn(Collection<Long> issueIds);
}
