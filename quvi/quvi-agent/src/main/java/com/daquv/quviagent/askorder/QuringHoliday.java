package com.daquv.quviagent.askorder;

import java.time.LocalDate;
import java.time.LocalDateTime;

import com.daquv.quviagent.support.InsertedRow;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;

/** 회사가 쉬는 날 하루. */
@Entity
@Table(name = "quring_holiday")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
class QuringHoliday extends InsertedRow<String> {

    // 날짜를 글로 둔다 — DATE 는 접속의 시간대에 따라 하루가 밀릴 수 있다.
    @Id
    @Column(name = "holiday_day", length = 10, nullable = false)
    private String day;

    @Column(name = "holiday_nm", length = 100)
    private String name;

    @Column(name = "updated_by", length = 100, nullable = false)
    private String updatedBy;

    // UTC 벽시계 — 접속의 jdbc time_zone 이 UTC 로 고정돼 JVM 시간대와 무관하다.
    @Column(name = "updated_at", nullable = false)
    private LocalDateTime updatedAt;

    QuringHoliday(LocalDate day, String name, String updatedBy, LocalDateTime updatedAt) {
        this.day = day.toString();
        this.name = name;
        this.updatedBy = updatedBy;
        this.updatedAt = updatedAt;
    }

    @Override
    public String getId() {
        return day;
    }
}
