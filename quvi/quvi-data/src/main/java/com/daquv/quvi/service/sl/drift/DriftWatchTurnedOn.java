package com.daquv.quvi.service.sl.drift;

/** Drift Watch 의 스위치가 켜졌다 — Universe 를 켰거나 뺀 DB Source 를 다시 넣었다. 커밋 뒤 첫 읽기가 선다. */
public record DriftWatchTurnedOn(Long universeId) {
}
