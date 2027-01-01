package com.daquv.quvi.service.checkpoint;

/**
 * 사슬의 항목 하나. {@code key} 가 신원이고(같은 key 의 건들이 그 항목의 이력이다), {@code label} 은 표시용이다.
 *
 * @param universeId 그 항목이 한 Universe 에 속하면 그 id — 배포 전체를 보지 않는 사람에게는 자기 Universe 의 것만 보인다
 */
public record VersionItem(VersionItemKind kind, String key, String label, Long universeId) {

    public static VersionItem of(VersionItemKind kind, String key, String label) {
        return new VersionItem(kind, key, label, null);
    }

    public static VersionItem of(VersionItemKind kind, String key, String label, Long universeId) {
        return new VersionItem(kind, key, label, universeId);
    }
}
