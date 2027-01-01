package com.daquv.quvi.repository;

import com.daquv.quvi.entity.IssueLink;
import com.daquv.quvi.entity.IssueLinkType;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Collection;
import java.util.List;
import java.util.Optional;

public interface IssueLinkRepository extends JpaRepository<IssueLink, Long> {

    List<IssueLink> findByIssueIdOrderByIssueLinkIdAsc(Long issueId);

    List<IssueLink> findByIssueIdIn(Collection<Long> issueIds);

    List<IssueLink> findByTypeInAndRefId(Collection<IssueLinkType> types, String refId);

    Optional<IssueLink> findByIssueIdAndTypeAndRefId(Long issueId, IssueLinkType type, String refId);

    void deleteByIssueIdIn(Collection<Long> issueIds);
}
