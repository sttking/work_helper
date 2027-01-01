package com.daquv.quviagent.askorder;

import java.io.Serializable;
import java.time.LocalDateTime;

import com.daquv.quviagent.storedvalue.StoredCodes;
import com.daquv.quviagent.support.InsertedRow;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.IdClass;
import jakarta.persistence.Table;
import lombok.AccessLevel;
import lombok.AllArgsConstructor;
import lombok.EqualsAndHashCode;
import lombok.Getter;
import lombok.NoArgsConstructor;

/** 한 Ask 에서 한 사람 — 어느 단계에서든 많아야 한 번 묻는다. */
@Entity
@Table(name = "quring_ask_person")
@IdClass(QuringAskPerson.Key.class)
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
class QuringAskPerson extends InsertedRow<QuringAskPerson.Key> {

    /** 아직 차례가 아니다. */
    static final String NAMED = "named";
    static final String ASKED = "asked";
    /** 자기가 정할 일이 아니라고 했다. */
    static final String PASSED = "passed";
    static final String SKIPPED = "skipped";

    @Id
    @Column(name = "ask_id", nullable = false)
    private Long askId;

    @Id
    @Column(name = "user_id", length = 100, nullable = false)
    private String userId;

    @Column(name = "step_no", nullable = false)
    private int stepNo;

    @StoredCodes(value = {NAMED, ASKED, PASSED, SKIPPED}, unread = "not asked: no answer is taken from this person")
    @Column(name = "person_status", length = 16, nullable = false)
    private String status;

    @Column(name = "asked_at")
    private LocalDateTime askedAt;

    @Column(name = "card_session_id", length = 64)
    private String cardSessionId;

    @Column(name = "card_at")
    private LocalDateTime cardAt;

    // 서버가 이 사람은 정할 수 없다고 한 때 — 카드는 남고 더 기다리지 않는다.
    @Column(name = "turned_away_at")
    private LocalDateTime turnedAwayAt;

    QuringAskPerson(Long askId, String userId, int stepNo) {
        this.askId = askId;
        this.userId = userId;
        this.stepNo = stepNo;
        this.status = NAMED;
    }

    @Override
    public Key getId() {
        return new Key(askId, userId);
    }

    void asked(int step, LocalDateTime at) {
        stepNo = step;
        status = ASKED;
        askedAt = at;
    }

    /** 아직 그 답을 기다린다. */
    boolean waitedFor() {
        return status.equals(ASKED) && turnedAwayAt == null;
    }

    // 단계는 그대로 둔다 — 앞 단계의 Group 에서 건너뛴 사람도 이름을 올린 단계에서 다시 가린다.
    void skipped() {
        status = SKIPPED;
    }

    /** 이 Ask 에서 아직 묻지 않았다 — 앞 단계에서 건너뛴 사람도 그렇다. */
    boolean unasked() {
        return status.equals(NAMED) || status.equals(SKIPPED);
    }

    @NoArgsConstructor
    @AllArgsConstructor
    @EqualsAndHashCode
    static class Key implements Serializable {
        private Long askId;
        private String userId;
    }
}
