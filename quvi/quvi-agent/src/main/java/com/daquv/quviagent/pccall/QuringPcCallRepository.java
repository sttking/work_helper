package com.daquv.quviagent.pccall;

import java.time.LocalDateTime;
import java.util.Collection;
import java.util.List;
import java.util.Optional;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.transaction.annotation.Transactional;

/** 상태가 바뀌는 길은 모두 조건부 갱신 한 번이다 — 바뀐 줄 수가 이긴 쪽을 가른다. */
interface QuringPcCallRepository extends JpaRepository<QuringPcCall, String> {

    List<QuringPcCall> findByUserIdAndStatusAndExpiresAtAfterOrderByCreatedAtAsc(String userId, String status, LocalDateTime now);

    List<QuringPcCall> findByStatusAndExpiresAtAfter(String status, LocalDateTime now);

    List<QuringPcCall> findBySessionId(String sessionId);

    /** 이 대화들 가운데 하나라도 그 종류의 호출을 실행하게 한 적이 있는가 — 결과를 모르는 것도 실행된 것으로 센다. */
    @Query("select count(c) from QuringPcCall c where c.sessionId in :sessions and c.callKind = :kind "
            + "and c.status in ('approved', 'done', 'failed')")
    long countRun(@Param("sessions") Collection<String> sessions, @Param("kind") String kind);

    /** 이 대화에 일을 맡긴 대화. 없으면 비어 있다. */
    @Query("select s.parentSessionId from QuringSession s where s.sessionId = :session and s.parentSessionId is not null")
    Optional<String> handedBy(@Param("session") String session);

    /**
     * 그 프로세스가 받아 아직 끝나지 않았거나, {@code kinds} 의 것으로 {@code endedAfter} 뒤에 끝났는데 그 결과를 아무도 거두지도 알리지도 않은 호출 수.
     */
    @Query("select count(c) from QuringPcCall c where c.ownerInstance = :instance and c.ownerBootId = :boot "
            + "and ((c.status in ('pending', 'approved') and c.expiresAt > :now) "
            + "or (c.callKind in :kinds and c.finishedAt > :endedAfter and c.collectedAt is null and c.toldAt is null))")
    long countOpen(@Param("instance") String instance, @Param("boot") String boot, @Param("now") LocalDateTime now,
                   @Param("kinds") Collection<String> kinds, @Param("endedAfter") LocalDateTime endedAfter);

    /** 그 프로세스가 받아 아직 끝나지 않은 이 사람의 호출 수. */
    @Query("select count(c) from QuringPcCall c where c.userId = :user and c.ownerInstance = :instance and c.ownerBootId = :boot "
            + "and c.status in ('pending', 'approved') and c.expiresAt > :now")
    long countOpenOf(@Param("user") String user, @Param("instance") String instance, @Param("boot") String boot,
                     @Param("now") LocalDateTime now);

    @Modifying
    @Query("update QuringPcCall c set c.status = 'approved', c.device = :device, c.decidedAt = :now, c.expiresAt = :resultBy "
            + "where c.callId = :id and c.userId = :user and c.status = 'pending' and c.expiresAt > :now")
    int approve(@Param("id") String id, @Param("user") String user, @Param("device") String device,
                @Param("now") LocalDateTime now, @Param("resultBy") LocalDateTime resultBy);

    @Modifying
    @Query("update QuringPcCall c set c.status = 'rejected', c.device = :device, c.decidedAt = :now, c.finishedAt = :now "
            + "where c.callId = :id and c.userId = :user and c.status = 'pending' and c.expiresAt > :now")
    int reject(@Param("id") String id, @Param("user") String user, @Param("device") String device,
               @Param("now") LocalDateTime now);

    /** quring 이 실행을 맡은 승인된 호출을 실행하기 시작한다 — 이긴 한 번만. */
    @Modifying
    @Query("update QuringPcCall c set c.startedAt = :now "
            + "where c.callId = :id and c.userId = :user and c.status = 'approved' and c.startedAt is null and c.expiresAt > :now")
    int claimRun(@Param("id") String id, @Param("user") String user, @Param("now") LocalDateTime now);

    /** 승인된 호출의 결과 — 이긴 한 번만 상태를 끝으로 바꾼다. */
    @Modifying
    @Query("update QuringPcCall c set c.status = :status, c.finishedAt = :now "
            + "where c.callId = :id and c.userId = :user and c.status = 'approved' and c.expiresAt > :now")
    int finish(@Param("id") String id, @Param("user") String user, @Param("status") String status,
               @Param("now") LocalDateTime now);

    /** 사람이 바로 실행된 호출을 "물어봤어야 해요" 로 표시한다 — 한 번만, 물은 호출이 아니라 바로 실행된 것만. */
    @Modifying
    @Query("update QuringPcCall c set c.flaggedAt = :now where c.callId = :id and c.userId = :user and c.runUnasked = true "
            + "and c.flaggedAt is null and c.status in ('approved', 'done', 'failed')")
    int flag(@Param("id") String id, @Param("user") String user, @Param("now") LocalDateTime now);

    /** 만든 서버가 거둔다 — 아직 끝나지 않은 자기 호출만. */
    @Modifying
    @Query("update QuringPcCall c set c.status = 'rejected', c.finishedAt = :now "
            + "where c.callId = :id and c.serverName = :server and c.sessionId = :session and c.status in ('pending', 'approved')")
    int cancel(@Param("id") String id, @Param("server") String server, @Param("session") String session,
               @Param("now") LocalDateTime now);

    @Query("select c.callId from QuringPcCall c where c.userId = :user and c.status = 'pending'")
    List<String> waitingOf(@Param("user") String user);

    /** 기다리는 호출을 앱의 결정 없이 거절한다 — [지금 모두 중지], 또는 그 서버를 더는 쓸 수 없다. */
    @Modifying
    @Query("update QuringPcCall c set c.status = 'rejected', c.finishedAt = :now where c.callId = :id and c.status = 'pending'")
    int refuseWaiting(@Param("id") String id, @Param("now") LocalDateTime now);

    /** 기한이 지난 것을 끝낸다. */
    @Query("select c.callId from QuringPcCall c where c.status in ('pending', 'approved') and c.expiresAt <= :now")
    List<String> dueBy(@Param("now") LocalDateTime now);

    /** 결정을 기다리다 지난 것 — 실행되지 않았다. */
    @Modifying
    @Query("update QuringPcCall c set c.status = 'expired', c.finishedAt = :now "
            + "where c.callId = :id and c.status = 'pending' and c.expiresAt <= :now")
    int expire(@Param("id") String id, @Param("now") LocalDateTime now);

    /** 승인된 뒤 결과를 기다리다 지난 것 — 실행됐는지 모른다. 결과와 이것 가운데 하나만 이긴다. */
    @Modifying
    @Query("update QuringPcCall c set c.status = 'failed', c.finishedAt = :now "
            + "where c.callId = :id and c.status = 'approved' and c.expiresAt <= :now")
    int closeUnanswered(@Param("id") String id, @Param("now") LocalDateTime now);

    // 기한이 지났는데 아직 쓸어 내지 못한 호출도 명령에는 끝난 것으로 보이므로(visibleStatus) 읽은 것을 거둔 것으로 센다.
    /** 샌드박스의 명령이 끝난 결과를 읽었다 — 대화에 아직 알리지 않은 것만, 한 번. */
    @Modifying
    @Query("update QuringPcCall c set c.collectedAt = :now where c.callId = :id and c.collectedAt is null and c.toldAt is null "
            + "and (c.status in ('done', 'failed', 'rejected', 'expired') or c.expiresAt <= :now)")
    int collect(@Param("id") String id, @Param("now") LocalDateTime now);

    /** 결과를 대화에 알리는 쪽이 이겼다 — 거둔 것이든 아니든, 한 번. 거절은 명령에 돌려주면서도 대화에 알린다. */
    @Modifying
    @Query("update QuringPcCall c set c.toldAt = :now where c.callId = :id and c.toldAt is null")
    int tell(@Param("id") String id, @Param("now") LocalDateTime now);

    /** 끝난 지 {@code endedBy} 를 넘도록 아무도 거두지 않고 알리지도 않은 quring 자신의 호출. */
    @Query("select c.callId from QuringPcCall c where c.toldAt is null and c.collectedAt is null and c.finishedAt <= :endedBy "
            + "and c.callKind in :kinds and c.status in ('done', 'failed', 'rejected', 'expired')")
    List<String> untold(@Param("endedBy") LocalDateTime endedBy, @Param("kinds") Collection<String> kinds);

    /** 아무도 거두지 않은 결과를 알리는 쪽이 이겼다 — 그사이 명령이 거뒀으면 지고, 두 인스턴스 가운데 하나만 이긴다. */
    @Modifying
    @Query("update QuringPcCall c set c.toldAt = :now where c.callId = :id and c.toldAt is null and c.collectedAt is null")
    int tellUncollected(@Param("id") String id, @Param("now") LocalDateTime now);

    /** 알리지 못했다 — 표시를 걷어 정리가 다시 집게 한다. 부르는 쪽에 트랜잭션이 없다. */
    @Transactional
    @Modifying
    @Query("update QuringPcCall c set c.toldAt = null where c.callId = :id")
    int untell(@Param("id") String id);

    /**
     * 반입의 한 단계 — 승인된 적이 있는 그 사람의 {@code ship_send} 에만, 끝 단계({@code DONE}·{@code FAILED})가 서기 전까지. 호출이 결과를 기다리다
     * 닫힌 뒤에도 받는다: 받아 둔 패키지를 나중에 보낸 보고는 늦게 닿는다.
     */
    @Modifying
    @Query("update QuringPcCall c set c.shipStage = :stage, c.shipDevice = :device, c.shipReportedAt = :now "
            + "where c.callId = :id and c.userId = :user and c.callKind = 'ship_send' and c.decidedAt is not null "
            + "and c.status in ('approved', 'done', 'failed') and (c.shipStage is null or c.shipStage not in ('DONE', 'FAILED'))")
    int report(@Param("id") String id, @Param("user") String user, @Param("stage") String stage, @Param("device") String device,
               @Param("now") LocalDateTime now);

    @Modifying
    @Query("update QuringPcCall c set c.shipRemoteVerified = :verified where c.callId = :id")
    int verified(@Param("id") String id, @Param("verified") boolean verified);

    /** 업로드가 어디까지 갔고 어디서 시작했는가 — 새 업로드는 아무것도 보내지 않은 데서 센다. */
    @Modifying
    @Query("update QuringPcCall c set c.shipSentBytes = :sent, c.shipResumedFrom = :resumedFrom where c.callId = :id")
    int uploaded(@Param("id") String id, @Param("sent") Long sent, @Param("resumedFrom") Long resumedFrom);

    /** quring 이 올리는 업로드가 보낸 바이트 — 올리는 단계에서만. */
    @Modifying
    @Query("update QuringPcCall c set c.shipSentBytes = :sent where c.callId = :id and c.shipStage = 'UPLOADING'")
    int progress(@Param("id") String id, @Param("sent") long sent);
}
