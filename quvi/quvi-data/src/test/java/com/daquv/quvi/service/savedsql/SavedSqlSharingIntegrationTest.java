package com.daquv.quvi.service.savedsql;

import com.daquv.quvi.fixture.UserFixtures;
import java.util.Set;
import com.daquv.quvi.config.security.QuviRole;
import com.daquv.quvi.repository.UserRoleRepository;
import com.daquv.quvi.BaseIntegrationTest;
import com.daquv.quvi.dto.savedsql.SavedSqlResponse;
import com.daquv.quvi.dto.savedsql.SavedSqlSaveRequest;
import com.daquv.quvi.entity.SavedSqlVisibility;
import com.daquv.quvi.entity.SavedSql;
import com.daquv.quvi.entity.User;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.repository.SavedSqlRepository;
import com.daquv.quvi.repository.UserRepository;
import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Purpose: invariant — 범위에 공유된 저장 SQL 은 그 범위에 선 사람 전부에게 보이지만, 고치고
 * 지우는 것은 여전히 소유자뿐이다. 그리고 공유를 여는 것은 운영자만 한다.
 *
 * <p>보이는 축과 쓰는 축을 함께 잠근다 — 목록만 넓히고 쓰기를 안 좁히면 남이 내 저장물을 말없이
 * 바꿀 수 있고, 쓰기만 좁히고 목록을 안 넓히면 공유가 아무 일도 하지 않는다.
 *
 * Rule: AR-C7, CR-I22
 */
class SavedSqlSharingIntegrationTest extends BaseIntegrationTest {

    private static final Long UNIVERSE = 910_501L;
    private static final Long OTHER_UNIVERSE = 910_502L;

    @Autowired private SavedSqlService savedSqlService;
    @Autowired private UserRoleRepository userRoleRepository;
    @Autowired private SavedSqlRepository bookmarkRepository;
    @Autowired private UserRepository quviUserRepository;
    @PersistenceContext private EntityManager em;

    @Test
    void sharedRowIsVisibleToEveryoneInThatUniverseOnly() {
        stand("share-admin", UserFixtures.OPERATOR_ROLES, UNIVERSE);
        stand("share-peer", Set.of(), UNIVERSE);
        stand("share-outsider", Set.of(), OTHER_UNIVERSE);

        SavedSqlResponse mine = savedSqlService.save(
                new SavedSqlSaveRequest("월별 매출", "SELECT 1", null, null, false, null), "share-admin");
        savedSqlService.share(mine.id(), "share-admin");
        em.flush();
        em.clear();

        assertThat(savedSqlService.list("share-peer"))
                .as("같은 범위에 선 사람에게는 보인다")
                .singleElement()
                .satisfies(item -> {
                    assertThat(item.id()).isEqualTo(mine.id());
                    assertThat(item.shared()).isTrue();
                    assertThat(item.mine()).as("남이 올린 것이다").isFalse();
                    assertThat(item.ownerName()).isEqualTo("share-admin");
                    // 셰이핑 전 본문이다 — 저장 시점의 권한이 문장에 얼어붙어 오지 않는다.
                    // 권한 모양은 여는 사람 기준으로 실행 직전에 걸린다(SharedSavedSqlAccessShapingTest).
                    assertThat(item.sql()).as("본문도 함께 온다 — 열면 그대로 돈다").isEqualTo("SELECT 1");
                });

        assertThat(savedSqlService.list("share-outsider"))
                .as("다른 범위에는 넘어가지 않는다").isEmpty();

        assertThat(savedSqlService.list("share-admin"))
                .as("올린 사람에게는 자기 것으로 보인다")
                .singleElement()
                .satisfies(item -> {
                    assertThat(item.shared()).isTrue();
                    assertThat(item.mine()).isTrue();
                    assertThat(item.ownerName()).as("내 것에 내 이름을 붙이지 않는다").isNull();
                });
    }

    @Test
    void sharingWidensReadingNotWriting() {
        stand("share-admin2", UserFixtures.OPERATOR_ROLES, UNIVERSE);
        stand("share-peer2", Set.of(), UNIVERSE);

        SavedSqlResponse shared = savedSqlService.save(
                new SavedSqlSaveRequest("공용 질의", "SELECT 1", null, null, false, null), "share-admin2");
        savedSqlService.share(shared.id(), "share-admin2");
        em.flush();

        assertThatThrownBy(() -> savedSqlService.update(shared.id(),
                new SavedSqlSaveRequest("바꿔치기", "SELECT 2", null, null, false, null), "share-peer2"))
                .as("남이 공유물의 본문을 갈아 끼울 수 없다")
                .isInstanceOf(BusinessException.class);
        assertThatThrownBy(() -> savedSqlService.delete(shared.id(), "share-peer2"))
                .as("남이 공유물을 지울 수 없다")
                .isInstanceOf(BusinessException.class);

        em.clear();
        assertThat(bookmarkRepository.findById(shared.id())).isPresent();
    }

    @Test
    void onlyManagersOpenTheSharedList() {
        stand("share-plain", Set.of(), UNIVERSE);
        SavedSqlResponse mine = savedSqlService.save(
                new SavedSqlSaveRequest("내 것", "SELECT 1", null, null, false, null), "share-plain");
        em.flush();

        assertThatThrownBy(() -> savedSqlService.share(mine.id(), "share-plain"))
                .as("등급이 없는 사람은 공용 목록에 밀어 올릴 수 없다")
                .isInstanceOf(BusinessException.class);

        em.clear();
        assertThat(bookmarkRepository.findById(mine.id()))
                .get()
                .extracting(SavedSql::resolveVisibility)
                .isEqualTo(SavedSqlVisibility.PERSONAL);
    }

    @Test
    void sharingOpensOnlyARowOfTheUniverseTheCallerStandsIn() {
        stand("share-mover", UserFixtures.OPERATOR_ROLES, UNIVERSE);
        SavedSqlResponse written = savedSqlService.save(
                new SavedSqlSaveRequest("옛 범위 것", "SELECT 1", null, null, false, null), "share-mover");
        em.flush();
        stand("share-mover", UserFixtures.OPERATOR_ROLES, OTHER_UNIVERSE);

        assertThatThrownBy(() -> savedSqlService.share(written.id(), "share-mover"))
                .as("옮겨간 뒤에는 옛 Universe 의 저장물을 그 공용 목록에 올릴 수 없다")
                .isInstanceOf(BusinessException.class);

        em.clear();
        assertThat(bookmarkRepository.findById(written.id()))
                .get()
                .extracting(SavedSql::resolveVisibility)
                .isEqualTo(SavedSqlVisibility.PERSONAL);
    }

    @Test
    void ownerTakesDownItsOwnSharedRowFromAnotherUniverse() {
        stand("share-mover2", UserFixtures.OPERATOR_ROLES, UNIVERSE);
        SavedSqlResponse shared = savedSqlService.save(
                new SavedSqlSaveRequest("올려둔 옛 것", "SELECT 1", null, null, false, null), "share-mover2");
        savedSqlService.share(shared.id(), "share-mover2");
        em.flush();
        stand("share-mover2", UserFixtures.OPERATOR_ROLES, OTHER_UNIVERSE);

        savedSqlService.unshare(shared.id(), "share-mover2");
        em.flush();
        em.clear();

        assertThat(bookmarkRepository.findById(shared.id()))
                .as("소유자가 자기 것을 내리는 데는 지금 선 Universe 를 묻지 않는다")
                .get()
                .extracting(SavedSql::resolveVisibility)
                .isEqualTo(SavedSqlVisibility.PERSONAL);
    }

    @Test
    void managerCanTakeDownSomeoneElsesSharedRowButNotDeleteIt() {
        stand("share-owner", UserFixtures.OPERATOR_ROLES, UNIVERSE);
        stand("share-boss", UserFixtures.DEPLOYMENT_ADMIN_ROLES, UNIVERSE);

        SavedSqlResponse shared = savedSqlService.save(
                new SavedSqlSaveRequest("올려둔 것", "SELECT 1", null, null, false, null), "share-owner");
        savedSqlService.share(shared.id(), "share-owner");
        em.flush();

        savedSqlService.unshare(shared.id(), "share-boss");
        em.flush();
        em.clear();

        assertThat(savedSqlService.list("share-boss"))
                .as("내려가면 공용 목록에서 사라진다").isEmpty();
        assertThat(savedSqlService.list("share-owner"))
                .as("행은 소유자의 개인 저장물로 남는다")
                .singleElement()
                .satisfies(item -> assertThat(item.shared()).isFalse());

        assertThatThrownBy(() -> savedSqlService.delete(shared.id(), "share-boss"))
                .as("내릴 수는 있어도 지울 수는 없다")
                .isInstanceOf(BusinessException.class);
    }

    @Test
    void othersPrivateRowIsNotFoundEvenToAManager() {
        stand("share-hidden", Set.of(), UNIVERSE);
        stand("share-boss2", UserFixtures.DEPLOYMENT_ADMIN_ROLES, UNIVERSE);

        SavedSqlResponse personal = savedSqlService.save(
                new SavedSqlSaveRequest("혼자 것", "SELECT 1", null, null, false, null), "share-hidden");
        em.flush();

        assertThatThrownBy(() -> savedSqlService.unshare(personal.id(), "share-boss2"))
                .as("남의 개인 저장물은 운영자에게도 없는 것이다")
                .isInstanceOf(BusinessException.class);
    }

    private void stand(String userId, Set<QuviRole> roles, Long universeId) {
        User user = quviUserRepository.findLive(userId)
                .orElseGet(() -> {
                    User created = quviUserRepository.saveAndFlush(User.builder()
                            .userId(userId).userPwd("pw").userNm(userId).build());
                    UserFixtures.grant(userRoleRepository, userId, roles);
                    return created;
                });
        user.assignUniverse(universeId);
        quviUserRepository.saveAndFlush(user);
        em.flush();
    }
}
