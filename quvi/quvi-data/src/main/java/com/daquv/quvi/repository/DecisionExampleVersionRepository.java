package com.daquv.quvi.repository;

import java.util.Collection;
import java.util.List;
import java.util.Optional;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import com.daquv.quvi.entity.DecisionExampleVersion;

public interface DecisionExampleVersionRepository extends JpaRepository<DecisionExampleVersion, Long> {

    List<DecisionExampleVersion> findByVersionId(Long versionId);

    Optional<DecisionExampleVersion> findByVersionIdAndExampleId(Long versionId, Long exampleId);

    Optional<DecisionExampleVersion> findByVersionIdAndIdentity(Long versionId, String identity);

    long countByExampleId(Long exampleId);

    /** 계약: {@code exampleIds} 는 호출자가 1000 개 이하로 나눠 준다(Oracle IN 상한). */
    List<DecisionExampleVersion> findByExampleIdIn(Collection<Long> exampleIds);

    @Modifying
    @Query("delete from DecisionExampleVersion l where l.versionId = :versionId")
    void deleteByVersionId(@Param("versionId") Long versionId);
}
