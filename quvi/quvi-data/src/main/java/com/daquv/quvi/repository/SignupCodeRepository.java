package com.daquv.quvi.repository;

import com.daquv.quvi.entity.SignupCode;
import org.springframework.data.jpa.repository.JpaRepository;

/** Universe 를 해체할 때 그 Universe 의 코드를 세고 지우는 데만 쓴다 — 발행·폐기·가입은 quring 의 일이다. */
public interface SignupCodeRepository extends JpaRepository<SignupCode, Long> {

    long countByUniverseId(Long universeId);

    void deleteByUniverseId(Long universeId);
}
