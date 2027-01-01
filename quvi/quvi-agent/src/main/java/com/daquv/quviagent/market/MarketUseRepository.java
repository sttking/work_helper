package com.daquv.quviagent.market;

import java.time.LocalDateTime;
import java.util.List;

import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;

interface MarketUseRepository extends Repository<MarketUse, Long> {

    MarketUse saveAndFlush(MarketUse use);

    boolean existsByItemIdAndUserIdAndUseKey(Long itemId, String userId, String useKey);

    /** 항목·사람마다 몇 번, 마지막은 언제. */
    interface ByPerson {
        Long getItemId();

        String getUserId();

        Long getUses();

        LocalDateTime getLastUsedAt();
    }

    @Query("SELECT u.itemId AS itemId, u.userId AS userId, COUNT(u) AS uses, MAX(u.usedAt) AS lastUsedAt"
            + " FROM MarketUse u GROUP BY u.itemId, u.userId")
    List<ByPerson> byPerson();
}
