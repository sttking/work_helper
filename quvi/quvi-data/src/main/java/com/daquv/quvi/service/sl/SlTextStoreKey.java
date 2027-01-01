package com.daquv.quvi.service.sl;

/**
 * SL 본문(semantic column/expression description)의 text_store 키.
 *
 * <p><b>계약: {@code versionId} 를 반드시 포함한다.</b> 논리 id 는 version 안에서만 유일해서, id 만 키로
 * 쓰면 main 과 Branch 의 같은 semantic column 이 한 칸을 공유한다 — Branch 에서 설명을 고치면 main 이 함께
 * 바뀌고, Branch 를 지우면 main 의 설명이 사라진다.
 *
 * <p>포맷을 바꾸면 기존 배포의 본문이 통째로 안 보이게 된다. 바꿔야 한다면 키 재작성 마이그레이션이
 * 함께 가야 한다({@code SlTextStoreVersionKeyMigration} 이 그 선례다).
 */
public final class SlTextStoreKey {

    private SlTextStoreKey() {}

    public static String of(Long versionId, Long logicalId) {
        return prefix(versionId) + logicalId;
    }

    /** 한 version 의 키가 모두 이것으로 시작한다 — SQL 안에서 논리 id 를 붙여 키를 만들 때 쓴다. */
    public static String prefix(Long versionId) {
        return versionId + ":";
    }
}
