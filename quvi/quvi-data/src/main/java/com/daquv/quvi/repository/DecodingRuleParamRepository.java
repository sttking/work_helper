package com.daquv.quvi.repository;

import java.util.Collection;
import java.util.List;

import org.springframework.data.jpa.repository.JpaRepository;

import com.daquv.quvi.entity.DecodingRuleParam;

public interface DecodingRuleParamRepository extends JpaRepository<DecodingRuleParam, Long> {

    List<DecodingRuleParam> findByRuleId(Long ruleId);

    /** 계약: {@code ruleIds} 는 IN 리스트로 전개된다 — 호출자가 {@code InListChunks} 로 잘라 넘긴다(Oracle 1000개 제한). */
    List<DecodingRuleParam> findByRuleIdIn(Collection<Long> ruleIds);
}
