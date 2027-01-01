package com.daquv.quvi.repository;

import com.daquv.quvi.entity.SlTableOwner;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;

public interface SlTableOwnerRepository extends JpaRepository<SlTableOwner, Long> {

    List<SlTableOwner> findByUniverseIdOrderByTableNameAscUserIdAsc(Long universeId);

    long countByUniverseId(Long universeId);

    /** 계약: database·schema 를 가리지 않는다 — 한 테이블의 오너만 원하면 {@code SemanticTablePhysicalTables} 좌표로 거른다. */
    List<SlTableOwner> findByUniverseIdAndUniverseSourceIdAndTableNameIgnoreCase(Long universeId, Long universeSourceId,
                                                                                String tableName);

    void deleteByUniverseId(Long universeId);

    void deleteByUserId(String userId);

    List<SlTableOwner> findByUserId(String userId);
}
