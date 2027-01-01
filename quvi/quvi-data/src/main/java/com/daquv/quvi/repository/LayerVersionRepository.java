package com.daquv.quvi.repository;

import com.daquv.quvi.entity.LayerVersion;
import com.daquv.quvi.entity.LayerVersionStatus;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.time.LocalDateTime;
import java.util.Collection;
import java.util.List;
import java.util.Optional;

@Repository
public interface LayerVersionRepository extends JpaRepository<LayerVersion, Long> {

    List<LayerVersion> findByUniverseIdOrderByVersionDesc(Long universeId);

    List<LayerVersion> findByUniverseIdAndStatusNotOrderByVersionDesc(Long universeId, LayerVersionStatus status);

    /**
     * 그 version 의 배선 값(agentTypes · custom context 가 실릴 node) 읽고-바꾸고-쓰기를 인스턴스를 넘어 직렬화하는
     * 비관적 쓰기 락. 다른 version 은 막지 않는다. 계약: 호출자 트랜잭션 안에서만 의미가 있고, 행이 없으면 아무것도
     * 잠그지 않는다(빈 Optional).
     */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT v FROM LayerVersion v WHERE v.versionId = :versionId")
    Optional<LayerVersion> lockForWiringWrite(@Param("versionId") Long versionId);

    /**
     * 편집할 수 있는 branch 의 행을 쥔다 — 이 트랜잭션이 끝날 때까지 PR 열기({@link #openPullRequestIfActive})와 닫기가
     * 기다린다. 그사이 PR 이 열렸거나 닫혔으면 빈 Optional.
     *
     * <p>계약: 쓰는 트랜잭션 안에서 부르고, 판정은 행이 있는지로만 한다 — 이미 읽어 둔 사본이 있으면 돌려받는 엔티티의 칸은
     * 잠그기 전의 값이다.
     */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT v FROM LayerVersion v WHERE v.versionId = :versionId "
            + "AND v.status = com.daquv.quvi.entity.LayerVersionStatus.ACTIVE")
    Optional<LayerVersion> lockIfActive(@Param("versionId") Long versionId);

    /** 그 version 의 설정 JSON 그대로. 정한 것이 없거나 version 이 없으면 null. */
    @Query("SELECT v.settings FROM LayerVersion v WHERE v.versionId = :versionId")
    String settingsOf(@Param("versionId") Long versionId);

    /** @return 고친 행 수 — version 이 없으면 0 */
    @Modifying(flushAutomatically = true)
    @Query("UPDATE LayerVersion v SET v.settings = :settings WHERE v.versionId = :versionId")
    int writeSettings(@Param("versionId") Long versionId, @Param("settings") String settings);

    @Query("SELECT COALESCE(MAX(v.version), 0) FROM LayerVersion v " +
            "WHERE v.universeId = :universeId AND v.branchName = :branchName")
    Integer findMaxVersionByUniverseIdAndBranchName(
            @Param("universeId") Long universeId,
            @Param("branchName") String branchName);

    /**
     * ACTIVE 인 main 커밋을 MERGED 로 내린다. 이미 내려가 있으면 0 을 반환한다.
     *
     * <p>읽고-쓰기가 아니라 조건을 DB 에 맡기는 이유는 동시 merge 다. 두 요청이 같은 main 을 읽고
     * 각자 새 main(ACTIVE)을 만들면 ACTIVE 행이 둘이 되는데, 그러면
     * {@link #findByUniverseIdAndBranchNameAndStatus} 의 단건 계약이 깨져 그 Universe 의
     * main 조회가 통째로 실패한다(= 그 Universe 의 SL 사망). 이 UPDATE 가 한 쪽만 통과시킨다.</p>
     *
     * <p><b>계약</b>: 호출 시점에 이 커밋의 managed 사본이 영속성 컨텍스트에 없어야 한다. bulk
     * UPDATE 는 컨텍스트를 우회하므로 남아 있으면 ACTIVE 인 채로 stale 해진다.</p>
     */
    @Modifying(flushAutomatically = true)
    @Query("UPDATE LayerVersion v SET v.status = com.daquv.quvi.entity.LayerVersionStatus.MERGED "
            + "WHERE v.versionId = :versionId "
            + "AND v.status = com.daquv.quvi.entity.LayerVersionStatus.ACTIVE")
    int retireActiveMain(@Param("versionId") Long versionId);

    /** 출처가 빈 main commit 을 이어 붙인다. 이미 출처가 있으면 0 — 기동 이관이 재실행돼도 덮어쓰지 않는다. */
    @Modifying(flushAutomatically = true)
    @Query("UPDATE LayerVersion v SET v.sourceVersionId = :sourceVersionId "
            + "WHERE v.versionId = :versionId AND v.sourceVersionId IS NULL")
    int linkSourceIfEmpty(@Param("versionId") Long versionId, @Param("sourceVersionId") Long sourceVersionId);

    List<LayerVersion> findByBranchNameAndSourceVersionIdIsNull(String branchName);

    // --- Branch 관련 ---

    List<LayerVersion> findBySourceVersionIdAndBranchNameNotAndStatusIn(
            Long sourceVersionId, String branchName, Collection<LayerVersionStatus> statuses);

    Optional<LayerVersion> findByUniverseIdAndBranchNameAndStatus(
            Long universeId, String branchName, LayerVersionStatus status);

    /** 모든 Universe 의 것 — Universe 마다 묻는 N+1 을 한 질의로 끝내려는 자리다. */
    List<LayerVersion> findByBranchNameAndStatus(String branchName, LayerVersionStatus status);

    List<LayerVersion> findByUniverseIdAndBranchNameAndStatusIn(
            Long universeId, String branchName, Collection<LayerVersionStatus> statuses);

    @Query("SELECT v.versionId FROM LayerVersion v WHERE v.status IN :statuses ORDER BY v.versionId")
    List<Long> findVersionIdsByStatusIn(@Param("statuses") Collection<LayerVersionStatus> statuses);

    List<LayerVersion> findByUniverseIdAndBranchNameNotAndStatusOrderByCreatedAtDesc(
            Long universeId, String branchName, LayerVersionStatus status);

    List<LayerVersion> findByUniverseIdAndBranchNameNotAndStatusInOrderByCreatedAtDesc(
            Long universeId, String branchName, Collection<LayerVersionStatus> statuses);

    /** Branch 목록용 — run 의 설정 스냅샷({@link LayerVersionStatus#SNAPSHOT})은 Branch 가 아니라 목록에 빼고 센다. */
    List<LayerVersion> findByUniverseIdAndBranchNameNotAndStatusNotOrderByCreatedAtDesc(
            Long universeId, String branchName, LayerVersionStatus status);

    List<LayerVersion> findByUniverseIdAndStatus(Long universeId, LayerVersionStatus status);

    /** 그 Branch 가 merge 되어 만든 main commit — 새 main commit 은 {@code sourceVersionId} 로 그 Branch 를 가리킨다. */
    Optional<LayerVersion> findFirstByBranchNameAndSourceVersionIdOrderByVersionAsc(
            String branchName, Long sourceVersionId);

    Optional<LayerVersion> findFirstBySourceVersionIdAndStatusOrderByCreatedAtDesc(
            Long sourceVersionId, LayerVersionStatus status);

    // main history
    List<LayerVersion> findByUniverseIdAndBranchNameOrderByVersionDesc(
            Long universeId, String branchName);

    // PR list
    List<LayerVersion> findByUniverseIdAndStatusOrderByPrCreatedAtDesc(
            Long universeId, LayerVersionStatus status);

    /**
     * BranchNameGenerator 용 — 특정 Universe 안에서 prefix 로 시작하는 branchName 모두.
     * v counter sequence 계산에 사용. pattern 은 caller 가 LIKE wildcard 포함하여 전달.
     * 대소문자는 가리지 않는다 — id 가 대소문자만 다른 두 사람이 같은 번호를 받으면 뒤에 온 쪽의 Branch 가 이름 충돌로 거절된다.
     */
    @Query("SELECT v.branchName FROM LayerVersion v " +
            "WHERE v.universeId = :universeId AND LOWER(v.branchName) LIKE LOWER(:pattern)")
    List<String> findBranchNamesByUniverseIdAndBranchNameLike(
            @Param("universeId") Long universeId,
            @Param("pattern") String pattern);

    /**
     * 살아 있는 branch 의 마지막으로 쓴 시각을 {@code now} 로 민다. 이미 {@code staleBefore} 이후에 찍혀 있으면 0 —
     * 쓰기마다 한 행을 고치지 않게 분 단위로 솎는 자리다. 닫히거나 PR 이 열린 branch 는 건드리지 않는다.
     */
    @Modifying(flushAutomatically = true)
    @Query("UPDATE LayerVersion v SET v.lastModifiedAt = :now "
            + "WHERE v.versionId = :versionId "
            + "AND v.status = com.daquv.quvi.entity.LayerVersionStatus.ACTIVE "
            + "AND (v.lastModifiedAt IS NULL OR v.lastModifiedAt < :staleBefore)")
    int touchLastModified(@Param("versionId") Long versionId, @Param("now") LocalDateTime now,
                          @Param("staleBefore") LocalDateTime staleBefore);

    /** {@code cutoff} 이후로 아무도 쓰지 않은 살아 있는 branch. 쓴 시각이 없으면 만든 시각으로 잰다. */
    @Query("SELECT v FROM LayerVersion v WHERE v.universeId = :universeId "
            + "AND v.branchName <> :mainName "
            + "AND v.status = com.daquv.quvi.entity.LayerVersionStatus.ACTIVE "
            + "AND COALESCE(v.lastModifiedAt, v.createdAt) < :cutoff")
    List<LayerVersion> findIdleActiveBranches(@Param("universeId") Long universeId,
                                              @Param("mainName") String mainName,
                                              @Param("cutoff") LocalDateTime cutoff);

    /**
     * 방치된 branch 를 닫는다. 판정을 읽은 뒤 그 사이 누가 썼으면 0 — 조건을 읽고-쓰기로 나누지 않고 DB 에 맡겨,
     * 방금 쓰인 branch 가 닫히는 창을 없앤다.
     *
     * <p><b>계약</b>: 호출 시점에 이 행의 managed 사본이 영속성 컨텍스트에 없어야 한다({@link #retireActiveMain}과 같다).
     */
    @Modifying(flushAutomatically = true)
    @Query("UPDATE LayerVersion v SET v.status = com.daquv.quvi.entity.LayerVersionStatus.CLOSED, "
            + "v.closedAt = :now, v.closedBy = :closedBy, v.closedIdleDays = :idleDays "
            + "WHERE v.versionId = :versionId AND v.branchName <> :mainName "
            + "AND v.status = com.daquv.quvi.entity.LayerVersionStatus.ACTIVE "
            + "AND COALESCE(v.lastModifiedAt, v.createdAt) < :cutoff")
    int closeIfIdle(@Param("versionId") Long versionId, @Param("mainName") String mainName,
                    @Param("cutoff") LocalDateTime cutoff, @Param("now") LocalDateTime now,
                    @Param("closedBy") String closedBy, @Param("idleDays") Integer idleDays);

    /**
     * 열린 PR 을 Maintainer 의 닫기로 끝낸다. 그사이 PR 이 열린 상태를 떠났으면(merge 가 시작됐거나 먼저 닫히거나 취소됨) 0.
     * 상태를 읽고 저장하면 동시 merge 가 MERGED 로 만든 행을 CLOSED 로 덮어, merge 된 branch 를 다시 열 수 있게 된다.
     *
     * <p>⚠️ 영속성 컨텍스트를 비운다 — 호출자가 든 엔티티는 detached 가 되니 이후 값은 다시 읽는다.
     */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("UPDATE LayerVersion v SET v.status = com.daquv.quvi.entity.LayerVersionStatus.CLOSED, "
            + "v.closedAt = :now, v.closedBy = :closedBy, v.closedIdleDays = NULL "
            + "WHERE v.versionId = :versionId "
            + "AND v.status = com.daquv.quvi.entity.LayerVersionStatus.PR_OPEN")
    int declineIfPrOpen(@Param("versionId") Long versionId, @Param("now") LocalDateTime now,
                        @Param("closedBy") String closedBy);

    /**
     * 제안자의 취소로 PR 을 끝내고 branch 를 다시 편집할 수 있게 한다. 그사이 PR 이 열린 상태를 떠났으면(merge 가
     * 시작됐거나 닫힘·먼저 취소됨) 0 — 상태를 읽고 저장하면 merge 된 branch 나 닫힌 PR 이 편집할 수 있는 branch 로 덮인다.
     * 쓴 시각을 지금으로 미는 이유: PR 이 열린 동안 멈춰 있던 쓴 시각 그대로면 풀리자마자 방치로 판정돼 닫힌다.
     *
     * <p>⚠️ 영속성 컨텍스트를 비운다 — 호출자가 든 엔티티는 detached 가 되니 이후 값은 다시 읽는다.
     */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("UPDATE LayerVersion v SET v.status = com.daquv.quvi.entity.LayerVersionStatus.ACTIVE, "
            + "v.lastModifiedAt = :now, "
            + "v.prTitle = NULL, v.prDescription = NULL, v.prCreatedAt = NULL, v.prOpenedBy = NULL "
            + "WHERE v.versionId = :versionId "
            + "AND v.status = com.daquv.quvi.entity.LayerVersionStatus.PR_OPEN")
    int cancelIfPrOpen(@Param("versionId") Long versionId, @Param("now") LocalDateTime now);

    /**
     * PR 을 열어 branch 를 얼린다. 그사이 branch 가 편집할 수 있는 상태를 떠났으면(다른 PR 이 먼저 열렸거나 닫힘·merge) 0.
     * 이름·설명은 건드리지 않는다 — 읽고 저장하면 그사이 커밋된 이름 편집을 옛 이름으로 덮는다.
     *
     * <p>⚠️ 영속성 컨텍스트를 비운다 — 호출자가 든 엔티티는 detached 가 되니 이후 값은 다시 읽는다.
     */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("UPDATE LayerVersion v SET v.status = com.daquv.quvi.entity.LayerVersionStatus.PR_OPEN, "
            + "v.prTitle = :title, v.prDescription = :description, v.prCreatedAt = :openedAt, v.prOpenedBy = :openedBy "
            + "WHERE v.versionId = :versionId "
            + "AND v.status = com.daquv.quvi.entity.LayerVersionStatus.ACTIVE")
    int openPullRequestIfActive(@Param("versionId") Long versionId, @Param("title") String title,
                                @Param("description") String description, @Param("openedBy") String openedBy,
                                @Param("openedAt") LocalDateTime openedAt);

    /**
     * branch 의 이름·설명을 바꾼다. 그사이 PR 이 열려 얼었거나 닫혔으면 0 — 읽고 저장하면 얼린 branch 가 PR 칸이 빈
     * 편집할 수 있는 branch 로 덮여, PR 취소 없이 freeze 가 풀린다.
     *
     * <p>번호(version)는 (Universe, 이름) 별로 센다 — 이름을 바꾸면 새 이름에서 비어 있는 번호를 같이 넘겨야 한다.
     * 닫히거나 병합된 같은 이름의 행이 같은 번호를 들고 있으면 유일 제약이 깨진다.
     *
     * <p>⚠️ 영속성 컨텍스트를 비운다 — 호출자가 든 엔티티는 detached 가 되니 이후 값은 다시 읽는다.
     */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("UPDATE LayerVersion v SET v.branchName = :branchName, v.version = :version, v.message = :message "
            + "WHERE v.versionId = :versionId "
            + "AND v.status = com.daquv.quvi.entity.LayerVersionStatus.ACTIVE")
    int editBranchInfoIfActive(@Param("versionId") Long versionId, @Param("branchName") String branchName,
                               @Param("version") Integer version, @Param("message") String message);

    /**
     * 승인된 PR 을 merge 경로에 넘긴다 — merge 는 ACTIVE branch 만 받는다. 취소와 달리 PR 기록은 남긴다: merge 된 branch 가
     * 그 PR 기록을 든다. 그사이 PR 이 열린 상태를 떠났으면(닫힘·취소·다른 merge) 0 — 닫힌 PR 이 merge 되지 않게 한다.
     * 같은 트랜잭션에서 merge 하고, 실패하면 롤백돼 PR 이 열린 상태로 돌아간다.
     *
     * <p>⚠️ 영속성 컨텍스트를 비운다 — 호출자가 든 엔티티는 detached 가 되니 이후 값은 다시 읽는다.
     */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("UPDATE LayerVersion v SET v.status = com.daquv.quvi.entity.LayerVersionStatus.ACTIVE "
            + "WHERE v.versionId = :versionId "
            + "AND v.status = com.daquv.quvi.entity.LayerVersionStatus.PR_OPEN")
    int beginMergeIfPrOpen(@Param("versionId") Long versionId);

    /**
     * 사람이 branch 를 닫는다. 그사이 PR 이 열려 얼었거나 이미 닫혔으면 0 — 읽고 저장하면 열린 PR 이 PR 칸이 빈 닫힌
     * branch 로 덮여, Maintainer 의 decline 도 판정 기록도 없이 PR 이 끝난다.
     *
     * <p>⚠️ 영속성 컨텍스트를 비운다 — 호출자가 든 엔티티는 detached 가 되니 이후 값은 다시 읽는다.
     */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("UPDATE LayerVersion v SET v.status = com.daquv.quvi.entity.LayerVersionStatus.CLOSED, "
            + "v.closedAt = :now, v.closedBy = :closedBy, v.closedIdleDays = NULL "
            + "WHERE v.versionId = :versionId "
            + "AND v.status = com.daquv.quvi.entity.LayerVersionStatus.ACTIVE")
    int closeIfActive(@Param("versionId") Long versionId, @Param("now") LocalDateTime now,
                      @Param("closedBy") String closedBy);

    /**
     * 지우기 전에 행을 쥔다. 그사이 PR 이 열렸으면 0 — 읽고 지우면 열린 PR 이 판정 기록과 함께 아무 말 없이 사라진다.
     * 갱신이 행 잠금을 트랜잭션 끝까지 쥐므로 이 뒤의 PR 열기는 0 행으로 거절된다. 쓴 시각을 찍는 것은 잠금을 얻기
     * 위한 것이고 행은 곧 지워진다.
     *
     * <p>⚠️ 영속성 컨텍스트를 비운다 — 호출자가 든 엔티티는 detached 가 되니 이후 값은 다시 읽는다.
     */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("UPDATE LayerVersion v SET v.lastModifiedAt = :now "
            + "WHERE v.versionId = :versionId "
            + "AND v.status <> com.daquv.quvi.entity.LayerVersionStatus.PR_OPEN")
    int claimForDeleteUnlessPrOpen(@Param("versionId") Long versionId, @Param("now") LocalDateTime now);

    /**
     * rebase 로 branch 의 기준 version 을 옮긴다. 그사이 PR 이 열려 얼었거나 닫혔으면 0 — 읽고 저장하면 열린 PR 이 편집할
     * 수 있는 branch 로 덮인다. 쓴 시각도 지금으로 민다: rebase 도 branch 에 쓰는 일이다(충돌의 어느 쪽을 남길지 사람이
     * 정한다) — 쓰기 게이트를 타지 않으니 여기서 찍는다.
     *
     * <p>⚠️ 영속성 컨텍스트를 비운다 — 호출자가 든 엔티티는 detached 가 되니 이후 값은 다시 읽는다.
     */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("UPDATE LayerVersion v SET v.sourceVersionId = :newSourceVersionId, v.lastModifiedAt = :now "
            + "WHERE v.versionId = :versionId "
            + "AND v.status = com.daquv.quvi.entity.LayerVersionStatus.ACTIVE")
    int rebaseIfActive(@Param("versionId") Long versionId, @Param("newSourceVersionId") Long newSourceVersionId,
                       @Param("now") LocalDateTime now);

    /**
     * 닫힌 branch 를 다시 연다. 닫힌 상태가 아니면(그사이 다시 열렸거나 PR 이 열림) 0. Maintainer 가 닫은 PR 이었으면
     * 취소한 것처럼 PR 칸을 비운다 — 남기면 편집할 수 있는 branch 가 옛 PR 의 제목·연 사람을 든다.
     */
    @Modifying(flushAutomatically = true)
    @Query("UPDATE LayerVersion v SET v.status = com.daquv.quvi.entity.LayerVersionStatus.ACTIVE, v.version = :version, "
            + "v.lastModifiedAt = :now, v.closedAt = NULL, v.closedBy = NULL, v.closedIdleDays = NULL, "
            + "v.prTitle = NULL, v.prDescription = NULL, v.prCreatedAt = NULL, v.prOpenedBy = NULL "
            + "WHERE v.versionId = :versionId "
            + "AND v.status = com.daquv.quvi.entity.LayerVersionStatus.CLOSED")
    int reopenClosed(@Param("versionId") Long versionId, @Param("version") Integer version,
                     @Param("now") LocalDateTime now);
}
