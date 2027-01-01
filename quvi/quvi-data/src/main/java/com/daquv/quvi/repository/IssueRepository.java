package com.daquv.quvi.repository;

import com.daquv.quvi.entity.Issue;
import com.daquv.quvi.entity.IssueEventType;
import com.daquv.quvi.entity.IssueKind;
import com.daquv.quvi.entity.IssueState;
import com.daquv.quvi.service.issue.IssueService;
import com.daquv.quvi.service.issue.QuFeedThreadService;
import com.daquv.quvi.util.LikePatterns;
import jakarta.persistence.LockModeType;
import lombok.Builder;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.LocalDate;
import java.util.List;
import java.util.Optional;

public interface IssueRepository extends JpaRepository<Issue, Long> {

    // CAST(:param AS string) — 안 걸린 절의 null 문자열 파라미터를 PostgreSQL 이 타입 추정하지 못하는 것을 막는다.
    // LOWER 를 파라미터가 아니라 칸에만 거는 것도 같은 이유다(LOWER(:null) 은 PostgreSQL 에서 lower(bytea) 로 터진다).
    //
    // 계약: allUniverses 가 아니면 universeId 는 비지 않는다 — Universe 없는 목록은 없다. titlePattern 은 LikePatterns.containsLower 가 만든 LIKE 패턴이다.
    // dueBefore 는 그 날짜 이하(포함)를 고르고, 기한이 없는 Issue 는 고르지 않는다.
    // 신고자 차례 — 운영자의 답 뒤에 신고자의 답글도, 운영자의 다시 열기도 없다. 차례는 타임라인 줄의 순서다(옛 신고 옮기기도 대화 순서대로 줄을 쓴다).
    // 다시 열기가 차례를 끊는 이유: 닫은 신고는 늘 운영자의 답 뒤라 신고자 차례이고, 사람이 다시 열어도 신고자의 답글은 없다 — 이대로면 다시 연 일이 담당자 목록에서 숨는다.
    // 함정: 같은 판정이 IssueService#reporterTurn 에 한 벌 더 있다 — WHERE 로 세야 해서 합칠 수 없다. 한쪽을 고치면 다른 쪽도 고친다.
    String REPORTER_TURN = "EXISTS (SELECT 1 FROM IssueEvent a WHERE a.issueId = i.issueId AND a.type = :vocAnswered "
            + "AND NOT EXISTS (SELECT 1 FROM IssueEvent r WHERE r.issueId = i.issueId AND r.type IN (:vocReplied, :reopened) "
            + "AND r.issueEventId > a.issueEventId))";

    // 보낸 알림만 쌓이고 받은 사람의 응답이 없는 QuFeed Issue — 종류를 고르지 않은 목록과 메뉴 점의 담당 수에서 빠진다. 받는 곳마다
    // 하나라 늘 열려 있지만, 응답이 오기 전에는 할 일이 아니다. 보낸 줄이 없는 것(배달 하나마다 연 앞 판의 Issue)은 응답이 연 것이라 남는다.
    String QUIET_FEED = "(i.kind = :quFeedKind "
            + "AND EXISTS (SELECT 1 FROM IssueEvent s WHERE s.issueId = i.issueId AND s.type = :commented "
            + "AND s.detail LIKE :sentMark) "
            + "AND NOT EXISTS (SELECT 1 FROM IssueEvent r WHERE r.issueId = i.issueId AND r.type = :commented "
            + "AND r.detail LIKE :responseMark))";

    String SEARCH_WHERE = "(:allUniverses = true OR i.universeId = :universeId) "
            + "AND (:state IS NULL OR i.state = :state) "
            + "AND (:kind IS NULL OR i.kind = :kind) "
            // withOpenVoc: 담당자가 없는 열린 신고 Issue 중 운영자 차례인 것은 운영자 모두의 차례라 담당자 조건에서도 함께 고른다.
            // 맡겨진 신고 Issue 는 신고자 차례여도 남긴다 — 빠지면 열린 내 담당이 사라진 것으로 읽힌다. 차례는 줄의 칩이 말하고,
            // 메뉴의 점(countOpenAssigned)만 운영자 차례를 센다.
            + "AND (CAST(:assigneeId AS string) IS NULL "
            + "OR i.assigneeId = :assigneeId "
            + "OR (:withOpenVoc = true AND i.assigneeId IS NULL AND i.kind = :vocKind AND i.state = :openState "
            + "AND NOT " + REPORTER_TURN + ")) "
            // 차례는 열린 신고 Issue 에만 있다.
            + "AND (:operatorTurn = false OR (i.kind = :vocKind AND i.state = :openState AND NOT " + REPORTER_TURN + ")) "
            + "AND (:reporterTurn = false OR (i.kind = :vocKind AND i.state = :openState AND " + REPORTER_TURN + ")) "
            + "AND (:unassigned = false OR i.assigneeId IS NULL) "
            + "AND (CAST(:createdBy AS string) IS NULL OR i.createdBy = :createdBy) "
            + "AND (:dueBefore IS NULL OR i.dueDate <= :dueBefore) "
            + "AND (:noDue = false OR i.dueDate IS NULL) "
            + "AND (CAST(:titlePattern AS string) IS NULL OR LOWER(i.title) LIKE :titlePattern" + LikePatterns.ESCAPE + ") "
            // 형태는 칸이 아니라 CREATED 줄의 detail 머리로 가른다 — 질문 Issue 만 그 머리를 남긴다.
            + "AND (:questionOnly = false OR EXISTS (SELECT 1 FROM IssueEvent e WHERE e.issueId = i.issueId "
            + "AND e.type = :created AND e.detail LIKE :questionMark)) "
            + "AND (:workOnly = false OR NOT EXISTS (SELECT 1 FROM IssueEvent e WHERE e.issueId = i.issueId "
            + "AND e.type = :created AND e.detail LIKE :questionMark)) "
            + "AND (:hideQuietFeeds = false OR NOT " + QUIET_FEED + ")";

    /**
     * 목록 조건 — 빈 칸은 거르지 않는다. 계약은 {@link #SEARCH_WHERE} 위의 것과 같다.
     * {@code withOpenVoc} 는 {@code assigneeId} 가 걸렸을 때만 뜻이 있다.
     */
    @Builder
    record Filter(boolean allUniverses, Long universeId, IssueState state, IssueKind kind, String assigneeId,
                  boolean withOpenVoc, Turn turn, boolean unassigned, String createdBy, LocalDate dueBefore,
                  boolean noDue, String titlePattern, Form form, boolean hideQuietFeeds) {
    }

    /** 그 차례인 열린 신고 Issue 만 고른다. */
    enum Turn { OPERATOR, REPORTER }

    /** 형태 — CREATED 줄의 detail 머리가 질문 표시인 것이 질문, 아닌 것이 작업이다. */
    enum Form { QUESTION, WORK }

    // 위치 인자로 부르면 뒤바뀐 boolean 이 조용히 컴파일된다 — 조건은 Filter 로 받고, JPQL 이 상수로 받는 값은 여기서만 채운다.
    default Page<Issue> search(Filter f, Pageable pageable) {
        return searchWhere(f.allUniverses(), f.universeId(), f.state(), f.kind(), f.assigneeId(),
                f.withOpenVoc(), IssueKind.VOC, IssueState.OPEN,
                f.turn() == Turn.OPERATOR, f.turn() == Turn.REPORTER,
                IssueEventType.VOC_ANSWERED, IssueEventType.VOC_REPLIED, IssueEventType.REOPENED,
                f.unassigned(), f.createdBy(), f.dueBefore(), f.noDue(), f.titlePattern(),
                f.form() == Form.QUESTION, f.form() == Form.WORK,
                IssueEventType.CREATED, IssueService.QUESTION_MARK + "%",
                f.hideQuietFeeds(), IssueKind.QUFEED, IssueEventType.COMMENTED, QuFeedThreadService.SENT_MARK + "%",
                QuFeedThreadService.RESPONSE_MARK + "%", pageable);
    }

    /** 계약: {@link #search(Filter, Pageable)} 로 부른다. */
    @Query(value = "SELECT i FROM Issue i WHERE " + SEARCH_WHERE,
            countQuery = "SELECT COUNT(i) FROM Issue i WHERE " + SEARCH_WHERE)
    Page<Issue> searchWhere(@Param("allUniverses") boolean allUniverses,
                            @Param("universeId") Long universeId,
                            @Param("state") IssueState state,
                            @Param("kind") IssueKind kind,
                            @Param("assigneeId") String assigneeId,
                            @Param("withOpenVoc") boolean withOpenVoc,
                            @Param("vocKind") IssueKind vocKind,
                            @Param("openState") IssueState openState,
                            @Param("operatorTurn") boolean operatorTurn,
                            @Param("reporterTurn") boolean reporterTurn,
                            @Param("vocAnswered") IssueEventType vocAnswered,
                            @Param("vocReplied") IssueEventType vocReplied,
                            @Param("reopened") IssueEventType reopened,
                            @Param("unassigned") boolean unassigned,
                            @Param("createdBy") String createdBy,
                            @Param("dueBefore") LocalDate dueBefore,
                            @Param("noDue") boolean noDue,
                            @Param("titlePattern") String titlePattern,
                            @Param("questionOnly") boolean questionOnly,
                            @Param("workOnly") boolean workOnly,
                            @Param("created") IssueEventType created,
                            @Param("questionMark") String questionMark,
                            @Param("hideQuietFeeds") boolean hideQuietFeeds,
                            @Param("quFeedKind") IssueKind quFeedKind,
                            @Param("commented") IssueEventType commented,
                            @Param("sentMark") String sentMark,
                            @Param("responseMark") String responseMark,
                            Pageable pageable);

    // 메뉴 점의 담당 수 — 신고자 차례인 신고 Issue 는 담당자가 있어도 세지 않는다(운영자가 할 일이 없는데 점이 켜진다).
    // 범위와 조용한 QuFeed Issue 는 목록과 같다(SEARCH_WHERE 의 allUniverses·QUIET_FEED) — 다르면 점이 센 Issue 가
    // "나에게 맡겨진 것" 에 없다.
    default long countOpenAssigned(boolean allUniverses, Long universeId, String assigneeId) {
        return countOpenAssignedWhere(allUniverses, universeId, assigneeId, IssueState.OPEN, IssueKind.VOC,
                IssueEventType.VOC_ANSWERED, IssueEventType.VOC_REPLIED, IssueEventType.REOPENED,
                IssueKind.QUFEED, IssueEventType.COMMENTED, QuFeedThreadService.SENT_MARK + "%",
                QuFeedThreadService.RESPONSE_MARK + "%");
    }

    /** 계약: {@link #countOpenAssigned(boolean, Long, String)} 로 부른다. */
    @Query("SELECT COUNT(i) FROM Issue i WHERE (:allUniverses = true OR i.universeId = :universeId) "
            + "AND i.assigneeId = :assigneeId "
            + "AND i.state = :openState AND (i.kind <> :vocKind OR NOT " + REPORTER_TURN + ") "
            + "AND NOT " + QUIET_FEED)
    long countOpenAssignedWhere(@Param("allUniverses") boolean allUniverses,
                                @Param("universeId") Long universeId,
                                @Param("assigneeId") String assigneeId,
                                @Param("openState") IssueState openState,
                                @Param("vocKind") IssueKind vocKind,
                                @Param("vocAnswered") IssueEventType vocAnswered,
                                @Param("vocReplied") IssueEventType vocReplied,
                                @Param("reopened") IssueEventType reopened,
                                @Param("quFeedKind") IssueKind quFeedKind,
                                @Param("commented") IssueEventType commented,
                                @Param("sentMark") String sentMark,
                                @Param("responseMark") String responseMark);

    // 범위는 목록과 같다(SEARCH_WHERE 의 allUniverses) — 고른 사람의 Issue 가 그 목록에 선다.
    @Query("SELECT DISTINCT i.createdBy FROM Issue i WHERE (:allUniverses = true OR i.universeId = :universeId) "
            + "AND i.createdBy IS NOT NULL")
    List<String> findOpeners(@Param("allUniverses") boolean allUniverses, @Param("universeId") Long universeId);

    List<Issue> findByUniverseId(Long universeId);

    List<Issue> findByUniverseIdAndKind(Long universeId, IssueKind kind);

    long countByUniverseId(Long universeId);

    /**
     * 신고 Issue 의 차례 판정과 그 판정에 따른 닫기·다시 열기를 줄 세우는 비관적 쓰기 락 — 닫기·답·신고자의 답글이 이 행을 잡는다.
     * 벤더중립 — JPA 비관락은 {@code SELECT ... FOR UPDATE} 로 매핑된다.
     *
     * <p>계약: 트랜잭션의 첫 조회로만 쓴다 — 영속성 컨텍스트에 이미 있으면 잠금만 걸리고 상태는 옛 값 그대로 돌아온다.
     */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT i FROM Issue i WHERE i.issueId = :issueId")
    Optional<Issue> lockById(@Param("issueId") Long issueId);
}
