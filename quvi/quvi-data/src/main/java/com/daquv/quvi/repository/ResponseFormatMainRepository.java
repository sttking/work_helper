package com.daquv.quvi.repository;

import com.daquv.quvi.entity.PromptStatus;
import com.daquv.quvi.entity.ResponseFormatMain;
import org.springframework.data.domain.Sort;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.Optional;

/** 조회 규약은 {@link PromptMainRepository} 와 같다 — versionId 가 모든 조회의 선두다. */
@Repository
public interface ResponseFormatMainRepository extends JpaRepository<ResponseFormatMain, Long> {

    List<ResponseFormatMain> findByVersionIdAndStatus(Long versionId, PromptStatus status);

    List<ResponseFormatMain> findByVersionIdAndStatus(Long versionId, PromptStatus status, Sort sort);

    List<ResponseFormatMain> findByVersionIdAndStatusOrderByFormatNameAsc(
            Long versionId, PromptStatus status);

    Optional<ResponseFormatMain> findByVersionIdAndFormatName(Long versionId, String formatName);

    Optional<ResponseFormatMain> findByVersionIdAndFormatNameAndStatus(
            Long versionId, String formatName, PromptStatus status);

    List<ResponseFormatMain> findByVersionId(Long versionId);

    void deleteByVersionId(Long versionId);
}
