package com.daquv.quvi.repository;

import java.util.Collection;
import java.util.List;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import com.daquv.quvi.entity.DecisionHeadParam;

public interface DecisionHeadParamRepository extends JpaRepository<DecisionHeadParam, Long> {

    List<DecisionHeadParam> findByTrainingRunId(Long trainingRunId);

    boolean existsByTrainingRunId(Long trainingRunId);

    // 한 run 에 만 단위 행이라 entity 마다 지우지 않는다
    @Modifying
    @Query("delete from DecisionHeadParam p where p.trainingRunId in :runIds")
    int deleteByTrainingRunIds(@Param("runIds") Collection<Long> runIds);
}
