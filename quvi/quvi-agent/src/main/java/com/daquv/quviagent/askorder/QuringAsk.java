package com.daquv.quviagent.askorder;

import java.time.LocalDateTime;

import com.daquv.quviagent.storedvalue.StoredCodes;
import com.daquv.quviagent.support.InsertedRow;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;

/** Ask 한 줄 — 상태는 {@link QuringAskRepository} 의 조건을 건 문장만 옮긴다. */
@Entity
@Table(name = "quring_ask")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
class QuringAsk extends InsertedRow<Long> {

    static final String OPEN = "open";
    static final String DECIDING = "deciding";
    static final String ANSWERED = "answered";
    static final String UNSURE = "unsure";
    static final String WITHDRAWN = "withdrawn";
    static final String NOBODY = "nobody";

    @Id
    @Column(name = "ask_id", nullable = false)
    private Long askId;

    @Column(name = "order_id", nullable = false)
    private Long orderId;

    @Column(name = "session_id", length = 64, nullable = false)
    private String sessionId;

    @Column(name = "asker_id", length = 100, nullable = false)
    private String askerId;

    // Ask Order 가 한 Universe 의 것이면 그것 — 물을 사람은 거기 닿아야 한다.
    @Column(name = "universe_id")
    private Long universeId;

    @Column(name = "open_key", length = 64, nullable = false)
    private String openKey;

    @StoredCodes(value = {OPEN, DECIDING, ANSWERED, UNSURE, WITHDRAWN, NOBODY}, unread = "closed: nobody is asked further and no answer is taken")
    @Column(name = "ask_status", length = 16, nullable = false)
    private String status;

    @Column(name = "step_no", nullable = false)
    private int stepNo;

    // UTC 벽시계 — 접속의 jdbc time_zone 이 UTC 로 고정돼 JVM 시간대와 무관하다.
    @Column(name = "created_at", nullable = false)
    private LocalDateTime createdAt;

    @Column(name = "next_at")
    private LocalDateTime nextAt;

    // 마지막 단계의 시간이 지났거나 물은 사람이 모두 넘긴 때 — 그 뒤에도 답은 받는다.
    @Column(name = "unanswered_at")
    private LocalDateTime unansweredAt;

    @Column(name = "closed_at")
    private LocalDateTime closedAt;

    @Column(name = "answered_by", length = 100)
    private String answeredBy;

    @Column(name = "deciding_by", length = 100)
    private String decidingBy;

    @Column(name = "deciding_at")
    private LocalDateTime decidingAt;

    @Column(name = "work_days", length = 40)
    private String workDays;

    @Column(name = "work_from_min")
    private Integer workFrom;

    @Column(name = "work_to_min")
    private Integer workTo;

    @Column(name = "work_zone", length = 64)
    private String workZone;

    QuringAsk(Long askId, AskOrder order, Asks.Request request, String openKey, LocalDateTime now) {
        this.askId = askId;
        this.orderId = order.id();
        this.sessionId = request.sessionId();
        this.askerId = request.asker();
        this.universeId = order.definition().universeId();
        this.openKey = openKey;
        this.status = OPEN;
        this.createdAt = now;
        this.nextAt = now;
        AskOrder.WorkHours hours = order.definition().workHours();
        if (hours != null) {
            this.workDays = WorkDays.write(hours.days());
            this.workFrom = hours.from();
            this.workTo = hours.to();
            this.workZone = hours.zone();
        }
    }

    @Override
    public Long getId() {
        return askId;
    }

    AskOrder.WorkHours workHours() {
        return workDays == null ? null : new AskOrder.WorkHours(WorkDays.read(workDays), workFrom, workTo, workZone);
    }

    void stands(int step, LocalDateTime next) {
        stepNo = step;
        nextAt = next;
    }

    void unanswered(LocalDateTime at) {
        nextAt = null;
        unansweredAt = at;
    }

    void nobody(LocalDateTime at) {
        status = NOBODY;
        openKey = String.valueOf(askId);
        nextAt = null;
        closedAt = at;
    }
}
