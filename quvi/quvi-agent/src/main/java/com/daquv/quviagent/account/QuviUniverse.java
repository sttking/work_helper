package com.daquv.quviagent.account;

import org.hibernate.annotations.Immutable;

import com.daquv.quviagent.storedvalue.StoredCodes;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.AccessLevel;
import lombok.NoArgsConstructor;

/** quvi-data 의 Universe 한 줄 — quring 은 계정에 Universe 를 적을 때 해체 중인지만 읽고, 쓰지 않는다. */
@Entity
@Immutable
@Table(name = "quvi_universe")
@NoArgsConstructor(access = AccessLevel.PROTECTED)
class QuviUniverse {

    @Id
    @Column(name = "universe_id", nullable = false)
    private Long universeId;

    @Column(name = "status", length = 20)
    @StoredCodes(value = {},
            unread = "해체 중이 아닌 것으로 읽는다 — 값은 quvi-data 가 정하고 적는다")
    private String status;

    boolean isDeleting() {
        return "DELETING".equals(status);
    }
}
