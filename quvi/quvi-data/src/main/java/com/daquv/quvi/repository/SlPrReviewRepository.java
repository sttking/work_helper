package com.daquv.quvi.repository;

import com.daquv.quvi.entity.SlPrReview;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;

public interface SlPrReviewRepository extends JpaRepository<SlPrReview, Long> {

    List<SlPrReview> findByVersionIdOrderBySlPrReviewIdAsc(Long versionId);

    void deleteByVersionId(Long versionId);
}
