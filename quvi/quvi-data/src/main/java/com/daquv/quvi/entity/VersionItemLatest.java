package com.daquv.quvi.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.IdClass;
import jakarta.persistence.Table;

import lombok.AccessLevel;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;

/**
 * Resources Version·Users Version 사슬에서 항목 하나의 마지막 건(이름이 가장 큰 건)을 가리키는 표시 — 사슬·항목마다 한 행. 건의
 * 본문은 text_store 에 있다. 사슬은 지우지 않으므로 이 행도 지우지 않는다. 쓰기는 {@code VersionItemLatestRepository} 의 문장이다.
 */
@Entity
@Table(name = "quvi_version_item_latest")
@IdClass(VersionItemLatestId.class)
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class VersionItemLatest {

    /** 사슬 이름 — {@code RESOURCES}·{@code USERS}. 저장된 값이라 바꾸지 않는다. */
    @Id
    @Column(name = "version_chain", length = 20, nullable = false)
    private String versionChain;

    /** 항목 key 의 sha256(hex). */
    @Id
    @Column(name = "item_hash", length = 64, nullable = false)
    private String itemHash;

    @Column(name = "entry_id", length = 100, nullable = false)
    private String entryId;

    @Builder
    public VersionItemLatest(String versionChain, String itemHash, String entryId) {
        this.versionChain = versionChain;
        this.itemHash = itemHash;
        this.entryId = entryId;
    }
}
