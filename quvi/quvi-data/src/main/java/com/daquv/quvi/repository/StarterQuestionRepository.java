package com.daquv.quvi.repository;

import com.daquv.quvi.entity.StarterQuestion;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;

public interface StarterQuestionRepository extends JpaRepository<StarterQuestion, Long> {

    /**
     * 계약: 정렬 키가 둘이다. {@code sortOrder} 만으로 정렬하면 순서를 손대지 않은 배포에서 값이
     * 전부 0 이라 목록이 조회마다 뒤바뀐다.
     */
    List<StarterQuestion> findByUniverseIdOrderBySortOrderAscStarterQuestionIdAsc(Long universeId);

    List<StarterQuestion> findByUniverseIdAndActiveOrderBySortOrderAscStarterQuestionIdAsc(
            Long universeId, Boolean active);

    long countByUniverseId(Long universeId);

    void deleteByUniverseId(Long universeId);
}
