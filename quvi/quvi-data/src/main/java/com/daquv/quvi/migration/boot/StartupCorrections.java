package com.daquv.quvi.migration.boot;

import java.time.LocalDateTime;

import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import com.daquv.quvi.entity.StartupCorrection;
import com.daquv.quvi.entity.TextStoreEntityType;
import com.daquv.quvi.repository.StartupCorrectionRepository;
import com.daquv.quvi.service.TextStoreService;

import lombok.RequiredArgsConstructor;

/**
 * 기동 보정이 끝났다는 표시 — {@code quvi_startup_correction} 의 행. 옛 배포가 text_store(MIGRATION)에 남긴 칸도 끝난 것으로
 * 읽는다: 옮기는 보정을 따로 두면 그보다 먼저 도는 보정이 표시를 못 보고 다시 돈다.
 */
@Component
@RequiredArgsConstructor
public class StartupCorrections {

    /**
     * 옮기지 못한 값의 새 자리에 세우는 글 — 읽는 쪽이 "못 읽는 값" 으로 받는다. 비워 두면 저장한 적 없는 값으로 읽혀 열리는 쪽(잠금이
     * 풀린다, 모름이 꺼짐이 된다)으로 가는 자리에만 쓴다. 다시 저장하면 풀린다.
     */
    public static final String UNMOVED = "unmoved: longer than its column; save it again";

    private static final String LEGACY_FIELD = "done";

    private final StartupCorrectionRepository repository;
    private final TextStoreService textStoreService;

    public boolean done(String name) {
        return done(name, LEGACY_FIELD);
    }

    /** {@code legacyField} — 그 보정이 옛 text_store 에 "done" 이 아닌 칸으로 표시를 남겼을 때 그 칸. */
    public boolean done(String name, String legacyField) {
        return repository.existsById(name)
                || textStoreService.exists(TextStoreEntityType.MIGRATION, name, legacyField);
    }

    /**
     * 호출자 트랜잭션에 든다 — 보정의 쓰기와 함께 커밋되고 함께 물러야, 표시만 서고 값은 안 옮겨진 배포가 생기지 않는다.
     * 같은 보정을 동시에 끝낸 다른 instance 가 먼저 세웠으면 기본키 충돌로 이 트랜잭션이 물러난다 — 옮길 값은 그쪽이 옮겼다.
     */
    @Transactional
    public void markDone(String name) {
        if (!repository.existsById(name)) {
            repository.save(StartupCorrection.builder().correctionName(name).doneAt(LocalDateTime.now()).build());
        }
    }

    /** 대상이 사라진 보정의 표시를 걷는다 — 대상마다 이름을 따로 세운 보정만 쓴다. */
    @Transactional
    public void forget(String name) {
        if (repository.existsById(name)) {
            repository.deleteById(name);
        }
    }
}
