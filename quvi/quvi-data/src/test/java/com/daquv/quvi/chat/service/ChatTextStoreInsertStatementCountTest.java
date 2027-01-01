package com.daquv.quvi.chat.service;

import com.daquv.quvi.BaseIntegrationTest;
import com.daquv.quvi.chat.entity.ChatTextStoreEntityType;
import jakarta.persistence.EntityManager;
import org.hibernate.SessionFactory;
import org.hibernate.stat.Statistics;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Purpose: property — 브라우저 채널 text store 에 새 본문을 넣는 데 드는 DB 문장 수는 조각 수와 무관하다. 키를 직접 지정하는
 *          조각이 merge 로 가면 조각마다 SELECT 가 붙는다.
 */
class ChatTextStoreInsertStatementCountTest extends BaseIntegrationTest {

    private static final ChatTextStoreEntityType MESSAGE = ChatTextStoreEntityType.MESSAGE;

    @Autowired
    private ChatTextStoreService chatTextStoreService;

    @Autowired
    private EntityManager entityManager;

    @Test
    void insertingALongBodyDoesNotAddStatementsPerPiece() {
        long onePiece = countStatements(() -> chatTextStoreService.insert(MESSAGE, "count-short", "message", "짧다"));
        long manyPieces = countStatements(() ->
                chatTextStoreService.insert(MESSAGE, "count-long", "message", "가".repeat(4000 * 5)));

        assertThat(manyPieces).isEqualTo(onePiece);
        assertThat(chatTextStoreService.read(MESSAGE, "count-long", "message")).hasSize(4000 * 5);
    }

    private long countStatements(Runnable work) {
        entityManager.flush();
        entityManager.clear();
        Statistics stats = entityManager.getEntityManagerFactory().unwrap(SessionFactory.class).getStatistics();
        stats.setStatisticsEnabled(true);
        stats.clear();
        work.run();
        long count = stats.getPrepareStatementCount();
        stats.setStatisticsEnabled(false);
        return count;
    }
}
