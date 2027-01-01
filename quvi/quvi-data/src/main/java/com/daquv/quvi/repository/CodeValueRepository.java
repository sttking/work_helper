package com.daquv.quvi.repository;

import com.daquv.quvi.entity.CodeValue;
import com.daquv.quvi.util.InListChunks;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.util.Collection;
import java.util.List;

/**
 * mapping 의 수기 값 — version 마다 mapping 행을 따라 산다. 수집 값은 여기 없다({@code CodeAutoValueRepository}).
 * {@code source} column 은 version 축 이동 전의 옛 행만 {@code auto} 를 든다.
 */
@Repository
public interface CodeValueRepository extends JpaRepository<CodeValue, Long> {

    /**
     * 계약: {@code codeMappingIds} 는 IN 리스트로 전개되므로 호출자가 {@link InListChunks}
     * 로 잘라 넘긴다 — Oracle 의 IN expression 1000개 제한(ORA-01795) 때문.
     */
    List<CodeValue> findByCodeMappingIdIn(List<Long> codeMappingIds);

    /**
     * 계약: {@code names} 는 IN 리스트로 전개되므로 호출자가 청크(≤500)로 잘라 넘긴다 —
     * Oracle 의 IN expression 1000개 제한 때문.
     */
    List<CodeValue> findByCodeMappingIdAndNameIn(Long codeMappingId, Collection<String> names);

    /**
     * 계약: {@code ids} 는 IN 리스트로 전개되므로 호출자가 청크(≤500)로 잘라 넘긴다.
     * {@code findAllById} 대신 이걸 쓰는 이유는 청크 외에 하나 더 있다 — 삭제 대상을
     * codeMappingId 로 한정해야 다른 매핑의 값이 섞여 들어와도 걸러진다.
     */
    List<CodeValue> findByCodeMappingIdAndIdIn(Long codeMappingId, Collection<Long> ids);

    void deleteByCodeMappingId(Long codeMappingId);

    List<CodeValue> findByCodeMappingIdOrderByName(Long codeMappingId);

    long countByCodeMappingId(Long codeMappingId);
}
