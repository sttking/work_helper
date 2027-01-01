package com.daquv.quvi.repository;

import com.daquv.quvi.entity.PromptStatus;
import com.daquv.quvi.entity.ToolMain;
import org.springframework.data.domain.Sort;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.util.Collection;
import java.util.List;
import java.util.Optional;

/** 조회 규약은 {@link PromptMainRepository} 와 같다 — versionId 가 모든 조회의 선두다. */
@Repository
public interface ToolMainRepository extends JpaRepository<ToolMain, Long> {

    List<ToolMain> findByVersionIdAndStatus(Long versionId, PromptStatus status);

    List<ToolMain> findByVersionIdAndStatus(Long versionId, PromptStatus status, Sort sort);

    List<ToolMain> findByVersionIdAndStatusOrderByToolNameAsc(Long versionId, PromptStatus status);

    Optional<ToolMain> findByVersionIdAndToolName(Long versionId, String toolName);

    Optional<ToolMain> findByVersionIdAndToolNameAndStatus(
            Long versionId, String toolName, PromptStatus status);

    List<ToolMain> findByVersionId(Long versionId);

    /**
     * version 을 가로지르는 전수 조회 — <b>부팅 검증·코드 계약 도구 전용</b>. 묻는 것이 "이 배포에 이
     * 도구 행이 <i>어딘가</i> 있는가" 라서 version 이 답에 관여하지 않는 자리다.
     *
     * <p>⛔ 질의 경로에서 부르지 말 것 — 다른 Universe 의 행이 섞인다.
     */
    // 이름만 읽는다 — 행 전체면 version 마다의 사본이 description·parameters 본문까지 실려 온다.
    @Query("SELECT DISTINCT t.toolName FROM ToolMain t WHERE t.status = :status")
    List<String> findToolNamesAcrossVersionsByStatus(@Param("status") PromptStatus status);

    /** 호출자가 {@code versionIds} 를 {@code TextStoreService#IN_CHUNK} 이하로 나눠 부른다. */
    // (version_id, status, tool_name) index 만 훑고 끝난다 — 조건이나 읽는 column 에 그 밖의 것을 더하면 행마다 본문째 쌓인
    // table 을 다시 읽어, DB cache 가 식은 첫 조회가 수십 초가 된다.
    @Query("SELECT DISTINCT t.toolName FROM ToolMain t WHERE t.versionId IN :versionIds AND t.status = :status")
    List<String> findToolNamesByVersionIdInAndStatus(@Param("versionIds") Collection<Long> versionIds,
            @Param("status") PromptStatus status);

    void deleteByVersionId(Long versionId);
}
