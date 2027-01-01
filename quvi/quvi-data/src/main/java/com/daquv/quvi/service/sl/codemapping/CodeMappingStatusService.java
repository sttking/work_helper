package com.daquv.quvi.service.sl.codemapping;

import com.daquv.quvi.entity.CodeCollection;
import com.daquv.quvi.repository.CodeCollectionRepository;
import com.daquv.quvi.service.universe.UniverseService;
import com.daquv.quvi.util.Utf8Text;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;

/**
 * 수집 한 벌의 행과 상태를 <b>독립 트랜잭션</b>으로 쓴다 — 수집이 실패해 호출 트랜잭션이 롤백돼도 그 사유는 남는다.
 *
 * <p>함정: 호출 트랜잭션이 같은 수집 행을 만들거나 고치면 안 된다. 행은 {@link #ensureCollection} 이 먼저 커밋해
 * 두고 호출 쪽은 값만 쓴다 — 둘이 같은 행을 쥐면 바깥이 커밋 전인 행을 안쪽이 기다리며 멈춘다.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class CodeMappingStatusService {

    // 수집 행의 마지막 상태와 수집 기록에 저장되고 화면이 읽는 값이다 — 이미 저장된 행이 있으니 철자·대소문자를 바꾸지 않는다.
    public static final String SUCCESS = "success";
    public static final String FAILED = "failed";

    private final CodeCollectionRepository codeCollectionRepository;
    private final UniverseService universeService;

    /** 계약: 행이 없는데 그 Universe 가 해체 중이거나 없으면 만들지 않고 던진다. */
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public Long ensureCollection(Long universeId, String fingerprint) {
        return codeCollectionRepository.findByUniverseIdAndQueryFingerprint(universeId, fingerprint)
                .orElseGet(() -> {
                    universeService.requireNotDissolving(universeId);
                    return codeCollectionRepository.saveAndFlush(CodeCollection.builder()
                            .universeId(universeId)
                            .queryFingerprint(fingerprint)
                            .build());
                })
                .getId();
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void updateCollectionStatus(Long collectionId, String status, String message) {
        codeCollectionRepository.findById(collectionId).ifPresent(collection -> {
            collection.setLastCollectedAt(LocalDateTime.now());
            collection.setLastCollectionStatus(status);
            // column 폭이 Oracle 에선 바이트다 — DB 오류문이 그 폭을 넘으면 상태 기록 자체가 실패한다.
            collection.setLastCollectionMessage(message == null ? null : Utf8Text.truncateToBytes(message, 4000));
            // 수집 행을 먼저, Universe 행을 나중에 잠근다 — 값 교체와 순서가 엇갈리면 겹친 두 수집이 교착한다.
            codeCollectionRepository.saveAndFlush(collection);
            universeService.requireNotDissolving(collection.getUniverseId());
        });
    }
}
