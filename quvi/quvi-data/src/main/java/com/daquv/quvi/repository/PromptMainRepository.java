package com.daquv.quvi.repository;

import com.daquv.quvi.entity.PromptMain;
import com.daquv.quvi.entity.PromptStatus;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.Optional;

/**
 * 모든 조회가 versionId 로 시작한다 — prompt 는 version 마다 자기 행을 갖는다. version 없이
 * 이름으로만 찾는 메서드를 되살리면 그 순간 어느 Universe 것인지 모르는 채로 답이 나간다.
 */
@Repository
public interface PromptMainRepository extends JpaRepository<PromptMain, Long> {

    List<PromptMain> findByVersionIdAndStatus(Long versionId, PromptStatus status);

    List<PromptMain> findByVersionIdAndStatusOrderByPromptNameAsc(Long versionId, PromptStatus status);

    Optional<PromptMain> findByVersionIdAndPromptNameAndDescriptionAndStatus(
            Long versionId, String promptName, String description, PromptStatus status);

    Optional<PromptMain> findByVersionIdAndPromptNameAndDescription(
            Long versionId, String promptName, String description);

    List<PromptMain> findByVersionIdAndPromptNameAndStatus(
            Long versionId, String promptName, PromptStatus status);

    Page<PromptMain> findByVersionIdAndStatus(Long versionId, PromptStatus status, Pageable pageable);

    Page<PromptMain> findByVersionIdAndPromptNameContainingIgnoreCaseAndStatus(
            Long versionId, String promptName, PromptStatus status, Pageable pageable);

    /** version 복사·삭제용 — 그 version 의 행 전부. */
    List<PromptMain> findByVersionId(Long versionId);

    void deleteByVersionId(Long versionId);
}
