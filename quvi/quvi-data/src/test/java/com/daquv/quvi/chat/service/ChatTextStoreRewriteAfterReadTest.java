package com.daquv.quvi.chat.service;

import com.daquv.quvi.BaseIntegrationTest;
import com.daquv.quvi.chat.entity.ChatTextStoreEntityType;
import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Purpose: incident — 2026-09-12 프리뷰: 운영자가 같은 신고에 두 번째 답변을 보내자 500
 *          (StaleStateException, text store UPDATE 0건). 대화에 덧붙이려고 먼저 읽은 조각이 영속성
 *          컨텍스트에 남아, 벌크 DELETE 뒤의 새 조각 저장이 이미 지워진 행에 UPDATE 를 날렸다. 한
 *          트랜잭션 안에서 읽은 뒤 덮어써도, 두 번 연달아 덮어써도 마지막 값만 남아야 한다.
 */
class ChatTextStoreRewriteAfterReadTest extends BaseIntegrationTest {

    private static final ChatTextStoreEntityType VOC = ChatTextStoreEntityType.VOC;

    @Autowired
    private ChatTextStoreService chatTextStoreService;

    @Autowired
    private EntityManager entityManager;

    @Test
    void rewriteAfterReadingTheSameKey_replacesIt() {
        chatTextStoreService.write(VOC, "rewrite-after-read", "thread", "첫 답변");
        entityManager.flush();
        entityManager.clear(); // 두 번째 요청 — 앞 요청이 남긴 것 없이 시작한다

        assertThat(chatTextStoreService.read(VOC, "rewrite-after-read", "thread")).isEqualTo("첫 답변");
        chatTextStoreService.write(VOC, "rewrite-after-read", "thread", "첫 답변 + 둘째 답변");
        entityManager.flush();

        assertThat(chatTextStoreService.read(VOC, "rewrite-after-read", "thread"))
                .isEqualTo("첫 답변 + 둘째 답변");
    }

    @Test
    void twoRewritesInOneTransaction_keepTheLast() {
        chatTextStoreService.write(VOC, "rewrite-twice", "answer", "하나");
        chatTextStoreService.write(VOC, "rewrite-twice", "answer", "둘");
        entityManager.flush();

        assertThat(chatTextStoreService.read(VOC, "rewrite-twice", "answer")).isEqualTo("둘");
    }
}
