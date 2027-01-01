package com.daquv.quviagent.store;

import org.springframework.stereotype.Component;

/**
 * 사람이 메시지 카드에서 고친 본문 — 결정을 받은 프로세스가 두고, 확인을 낸 프로세스가 꺼내며 지운다.
 *
 * <p>계약: 트랜잭션은 부르는 쪽이 연다. 결정과 같은 트랜잭션에 두어야 기다리는 쪽이 결정만 보고 글을 놓치지 않는다.
 */
@Component
public class ConfirmationTexts {

    private static final String CONFIRMATION = "confirmation";

    private final QuringTextStoreRepository repository;
    private final QuringTexts texts;

    ConfirmationTexts(QuringTextStoreRepository repository) {
        this.repository = repository;
        this.texts = new QuringTexts(repository);
    }

    public void put(String confirmationId, String text) {
        texts.write(CONFIRMATION, confirmationId, QuringTexts.BODY, text);
    }

    /** @return 둔 글이 없으면 null */
    public String take(String confirmationId) {
        String text = texts.read(CONFIRMATION, confirmationId, QuringTexts.BODY);
        if (text != null) {
            texts.delete(CONFIRMATION, confirmationId);
        }
        return text;
    }

    /** 기다리던 프로세스가 꺼내기 전에 사라져 남은 글 — 확인 줄이 지워진 것만 지운다. */
    public int deleteOrphans() {
        return repository.deleteOrphanedConfirmations(CONFIRMATION);
    }
}
