package com.daquv.quviagent.screentext;

import java.io.Serializable;
import java.time.LocalDateTime;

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

/** The words a Universe set for one spot in one screen language. A spot not set has no row. */
@Entity
@Table(name = "quring_universe_screen_text")
@IdClass(UniverseScreenText.Key.class)
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
class UniverseScreenText {

    @Id
    @Column(name = "universe_id", nullable = false)
    private Long universeId;

    @Id
    @Column(name = "spot", length = 32, nullable = false)
    private String spot;

    @Id
    @Column(name = "lang", length = 8, nullable = false)
    private String lang;

    @Column(name = "text_value", length = 500, nullable = false)
    private String textValue;

    @Column(name = "updated_by", length = 100, nullable = false)
    private String updatedBy;

    // UTC 벽시계 — 접속의 jdbc time_zone 이 UTC 로 고정돼 JVM 시간대와 무관하다.
    @Column(name = "updated_at", nullable = false)
    private LocalDateTime updatedAt;

    UniverseScreenText(Long universeId, String spot, String lang, String textValue, String updatedBy,
                       LocalDateTime updatedAt) {
        this.universeId = universeId;
        this.spot = spot;
        this.lang = lang;
        this.textValue = textValue;
        this.updatedBy = updatedBy;
        this.updatedAt = updatedAt;
    }

    void change(String text, String by, LocalDateTime at) {
        this.textValue = text;
        this.updatedBy = by;
        this.updatedAt = at;
    }

    @NoArgsConstructor
    @AllArgsConstructor
    @EqualsAndHashCode
    static class Key implements Serializable {
        private Long universeId;
        private String spot;
        private String lang;
    }
}
