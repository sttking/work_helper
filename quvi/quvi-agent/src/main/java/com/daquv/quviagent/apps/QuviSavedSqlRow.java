package com.daquv.quviagent.apps;

import java.time.LocalDateTime;

import org.hibernate.annotations.DynamicInsert;

import com.daquv.quviagent.storedvalue.StoredCodes;
import com.daquv.quviagent.support.QuviDataWallClock;

import jakarta.persistence.Column;
import jakarta.persistence.Convert;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.SequenceGenerator;
import jakarta.persistence.Table;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;

/**
 * quvi-data 의 Saved SQL 행 가운데 Data Endpoint 로 서는 칸만 — 이관({@link QuviDataEndpoints})이 새 행을 넣는 데만 쓴다. 넣지 않은 칸은
 * 비어 있다(quvi-data 가 endpoint 를 만들 때와 같다). id 는 quvi-data 의 sequence 에서 받는다.
 */
@Entity
@Table(name = "quvi_sql_bookmark")
@DynamicInsert
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
class QuviSavedSqlRow {

    @Id
    @Column(name = "bookmark_id")
    @GeneratedValue(strategy = GenerationType.SEQUENCE, generator = "seq_quvi_sql_bookmark")
    @SequenceGenerator(name = "seq_quvi_sql_bookmark", sequenceName = "seq_quvi_sql_bookmark", allocationSize = 1)
    private Long bookmarkId;

    @Column(name = "user_id", nullable = false)
    private String userId;

    @Column(name = "universe_id", nullable = false)
    private Long universeId;

    @Column(name = "universe_source_id")
    private Long universeSourceId;

    @Column(name = "created_at", nullable = false, updatable = false)
    @Convert(converter = QuviDataWallClock.class)
    private LocalDateTime createdAt;

    @Column(name = "title", length = 255)
    private String title;

    @Column(name = "source", length = 20)
    @StoredCodes(value = {"ENDPOINT"},
            unread = "quvi-data 의 표다 — quring-agent 는 읽지 않는다")
    private String source;

    @Column(name = "endpoint_id", length = 64)
    private String endpointId;

    QuviSavedSqlRow(String userId, Long universeId, Long universeSourceId, LocalDateTime createdAt, String title,
                    String endpointId) {
        this.userId = userId;
        this.universeId = universeId;
        this.universeSourceId = universeSourceId;
        this.createdAt = createdAt;
        this.title = title;
        this.source = "ENDPOINT";
        this.endpointId = endpointId;
    }
}
