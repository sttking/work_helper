package com.daquv.quvi.repository;

import com.daquv.quvi.entity.RemoteMcpServer;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.Optional;

@Repository
public interface RemoteMcpServerRepository extends JpaRepository<RemoteMcpServer, Long> {

    List<RemoteMcpServer> findByEnabledTrue();

    // findById 는 영속성 컨텍스트의 사본을 돌려줄 수 있다 — 지금 저장된 행을 묻는 곳은 이 쿼리를 쓴다.
    boolean existsByIdAndEnabledTrue(Long id);

    Optional<RemoteMcpServer> findByAlias(String alias);
}
