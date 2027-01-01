package com.daquv.quvi.service.savedsql;

import com.daquv.quvi.BaseIntegrationTest;
import com.daquv.quvi.dto.savedsql.SavedSqlResponse;
import com.daquv.quvi.dto.savedsql.SavedSqlSaveRequest;
import com.daquv.quvi.entity.User;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.entity.SavedSql;
import com.daquv.quvi.repository.UserRepository;
import com.daquv.quvi.repository.SavedSqlRepository;
import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Purpose: invariant — 저장 SQL 이 누구에게 보이는가는 Universe 가 답한다. 사용자가 Universe 를
 * 옮기면 그쪽에서 저장한 것만 목록에 뜬다.
 *
 * <p>id 로 짚는 경로는 함께 좁히지 않는다는 것도 같이 잠근다 — 옮겨간 뒤 옛 저장물이 지울 수 없는
 * 행으로 남으면 사용자가 치울 방법이 없어진다.
 */
class SavedSqlUniverseScopeIntegrationTest extends BaseIntegrationTest {

    @Autowired private SavedSqlService savedSqlService;
    @Autowired private SavedSqlRepository bookmarkRepository;
    @Autowired private UserRepository quviUserRepository;
    @PersistenceContext private EntityManager em;

    @Test
    void listShowsOnlyCurrentUniverse() {
        String userId = "u-universe-scope";
        standOn(userId, 101L);
        SavedSqlResponse inA = savedSqlService.save(new SavedSqlSaveRequest("A 것", "SELECT 1", null, null, false, null), userId);

        standOn(userId, 202L);
        SavedSqlResponse inB = savedSqlService.save(new SavedSqlSaveRequest("B 것", "SELECT 2", null, null, false, null), userId);
        em.flush();
        em.clear();

        assertThat(savedSqlService.list(userId))
                .as("지금 선 Universe 의 것만 뜬다")
                .extracting(SavedSqlResponse::id)
                .containsExactly(inB.id());

        standOn(userId, 101L);
        assertThat(savedSqlService.list(userId))
                .as("돌아오면 그쪽 것이 다시 뜬다")
                .extracting(SavedSqlResponse::id)
                .containsExactly(inA.id());
    }

    @Test
    void universelessUserCannotSaveAndSeesNothing() {
        String userId = "u-universe-none";
        standOn(userId, 303L);
        savedSqlService.save(new SavedSqlSaveRequest("축 있음", "SELECT 2", null, null, false, null), userId);
        em.flush();
        em.clear();

        standOn(userId, null);
        assertThatThrownBy(() -> savedSqlService.save(
                new SavedSqlSaveRequest("축 없음", "SELECT 1", null, null, false, null), userId))
                .as("Universe 를 고르지 않은 사람의 저장은 입구에서 거절된다")
                .isInstanceOf(BusinessException.class);
        assertThat(savedSqlService.list(userId))
                .as("Universe 를 고르지 않으면 다른 Universe 의 저장물도 뜨지 않는다")
                .isEmpty();
    }

    @Test
    void movingUniverseDoesNotStrandOldRows() {
        String userId = "u-universe-strand";
        standOn(userId, 404L);
        SavedSqlResponse old = savedSqlService.save(new SavedSqlSaveRequest("옛것", "SELECT 1", null, null, false, null), userId);

        standOn(userId, 505L);
        em.flush();

        assertThat(savedSqlService.list(userId)).as("목록에서는 사라진다").isEmpty();

        savedSqlService.delete(old.id(), userId);
        em.flush();
        em.clear();

        assertThat(bookmarkRepository.findById(old.id()))
                .as("옮겨간 뒤에도 옛 Universe 의 저장물을 지울 수 있다").isEmpty();
    }

    /** 이 사용자가 선 Universe 를 바꾼다 — {@code UniverseCrudService.assign} 이 하는 일과 같다. */
    private void standOn(String userId, Long universeId) {
        User user = quviUserRepository.findLive(userId)
                .orElseGet(() -> quviUserRepository.saveAndFlush(
                        User.builder().userId(userId).userNm(userId).build()));
        user.assignUniverse(universeId);
        quviUserRepository.saveAndFlush(user);
        em.flush();
    }
}
