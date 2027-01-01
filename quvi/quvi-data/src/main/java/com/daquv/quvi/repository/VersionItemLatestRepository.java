package com.daquv.quvi.repository;

import java.util.Collection;
import java.util.List;
import java.util.Optional;

import jakarta.persistence.LockModeType;

import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.query.Param;

import com.daquv.quvi.entity.VersionItemLatest;
import com.daquv.quvi.entity.VersionItemLatestId;

// 읽기는 값만 돌려준다 — 엔티티로 읽어 두면 같은 트랜잭션의 잠그는 읽기가 DB 의 최신 커밋 대신 그 낡은 사본을 돌려준다.
// 쓰기는 운영자의 저장 트랜잭션 안에서 불리므로 영속 문맥을 비우지 않는다 — 비우면 호출자가 들고 있는 엔티티의 뒤 변경이 사라진다.
public interface VersionItemLatestRepository extends Repository<VersionItemLatest, VersionItemLatestId> {

    interface Pointer {
        String getItemHash();

        String getEntryId();
    }

    @Query("SELECT v.entryId FROM VersionItemLatest v WHERE v.versionChain = :chain AND v.itemHash = :hash")
    Optional<String> entryIdOf(@Param("chain") String chain, @Param("hash") String hash);

    /** 계약: {@code hashes} 는 Oracle 의 IN 목록 한도 아래여야 한다 — 부르는 쪽이 {@code InListChunks} 로 나눈다. */
    @Query("SELECT v.itemHash AS itemHash, v.entryId AS entryId FROM VersionItemLatest v"
            + " WHERE v.versionChain = :chain AND v.itemHash IN :hashes")
    List<Pointer> pointersOf(@Param("chain") String chain, @Param("hashes") Collection<String> hashes);

    @Query("SELECT v.itemHash AS itemHash, v.entryId AS entryId FROM VersionItemLatest v WHERE v.versionChain = :chain")
    List<Pointer> pointersOf(@Param("chain") String chain);

    boolean existsByVersionChainAndItemHash(String versionChain, String itemHash);

    /** 최신 커밋을 읽고 그 행을 호출 트랜잭션 끝까지 잠근다. */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT v FROM VersionItemLatest v WHERE v.versionChain = :chain AND v.itemHash = :hash")
    Optional<VersionItemLatest> lock(@Param("chain") String chain, @Param("hash") String hash);

    /** 이름이 더 큰 건으로만 옮긴다. @return 옮겼으면 1 — 행이 없거나 이미 같거나 더 큰 건을 가리키면 0 */
    @Modifying(flushAutomatically = true)
    @Query("UPDATE VersionItemLatest v SET v.entryId = :entryId"
            + " WHERE v.versionChain = :chain AND v.itemHash = :hash AND v.entryId < :entryId")
    int advance(@Param("chain") String chain, @Param("hash") String hash, @Param("entryId") String entryId);

    /** 이미 있으면 기본키 충돌로 실패한다. */
    @Modifying(flushAutomatically = true)
    @Query("INSERT INTO VersionItemLatest (versionChain, itemHash, entryId) VALUES (:chain, :hash, :entryId)")
    int insert(@Param("chain") String chain, @Param("hash") String hash, @Param("entryId") String entryId);
}
