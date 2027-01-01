package com.daquv.quviagent.apps;

import java.time.Clock;
import java.time.LocalDateTime;
import java.util.Optional;

import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import com.daquv.quviagent.account.AccountDeletions;
import com.daquv.quviagent.identity.PersonKey;

/**
 * 별표 앱 — 사람이 로그인하면 열기로 고른 앱 하나. 별표는 앱의 위치·공개 범위·권한·주인을 바꾸지 않고, 앱이
 * 열 수 없게 돼도 지우지 않는다(다시 보이면 다시 열린다). 지우는 것은 사람이 떼는 것과 계정 삭제뿐이다.
 *
 * <p>불변식: 사람 한 명은 별표를 하나만 둔다 — 기본 키 {@code user_id} 가 동시에 다는 두 요청의 승자를 정한다.
 */
@Service
class AppStars implements AccountDeletions {

    private final QuringAppStarRepository stars;
    private final TransactionTemplate tx;

    AppStars(QuringAppStarRepository stars, PlatformTransactionManager transactionManager) {
        this.stars = stars;
        this.tx = new TransactionTemplate(transactionManager);
    }

    /** @return 별표를 단 앱의 id — 없으면 비어 있다 */
    Optional<String> of(PersonKey person) {
        return tx.execute(status -> stars.findByUserId(person.userId()).map(QuringAppStar::getAppId));
    }

    /**
     * 앱이 지금 보이는지는 달 때 묻지 않는다 — 제품이 싣는 앱은 이 서버가 모르고, 보이지 않는 앱의 별표도 남는 것이 규칙이라 열 때의
     * 판정(목록에 있는가)이 하나로 정한다. 단추는 목록에 있는 앱에만 선다.
     */
    void star(PersonKey person, String appId) {
        LocalDateTime now = LocalDateTime.now(Clock.systemUTC());
        // 같은 키의 줄을 두 요청이 함께 넣으면 하나가 키 위반으로 지고, 진 쪽은 이긴 줄을 옮기는 것으로 끝난다.
        for (int attempt = 0; attempt < 2; attempt++) {
            if (moved(person.userId(), appId, now)) {
                return;
            }
            try {
                tx.executeWithoutResult(status -> stars.saveAndFlush(QuringAppStar.builder().userId(person.userId())
                        .appId(appId).starredAt(now).build()));
                return;
            } catch (DataIntegrityViolationException lost) {
                // 다시 옮긴다.
            }
        }
        throw new IllegalStateException("the star of '" + person.userId() + "' kept changing");
    }

    /** 별표를 뗀다 — 없던 별표를 떼는 것도 같은 끝이다. 떼는 일은 앱이 열리는지와 상관없다. */
    void unstar(PersonKey person) {
        tx.executeWithoutResult(status -> stars.deleteByUser(person.userId()));
    }

    @Override
    public void accountDeleted(String userId) {
        tx.executeWithoutResult(status -> stars.deleteByUser(userId));
    }

    private boolean moved(String userId, String appId, LocalDateTime now) {
        return tx.execute(status -> stars.move(userId, appId, now)) > 0;
    }
}
