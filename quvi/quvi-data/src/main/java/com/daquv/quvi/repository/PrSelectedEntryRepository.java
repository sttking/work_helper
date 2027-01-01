package com.daquv.quvi.repository;

import com.daquv.quvi.entity.PrSelectedEntry;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.stereotype.Repository;

import java.util.List;

@Repository
public interface PrSelectedEntryRepository extends JpaRepository<PrSelectedEntry, Long> {

    List<PrSelectedEntry> findByVersionId(Long versionId);

    @Modifying
    void deleteByVersionId(Long versionId);
}
