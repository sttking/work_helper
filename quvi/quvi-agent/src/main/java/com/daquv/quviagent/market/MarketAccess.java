package com.daquv.quviagent.market;

import java.util.function.Function;

import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;

import com.daquv.quviagent.account.Accounts;
import com.daquv.quviagent.group.GroupFeature;
import com.daquv.quviagent.group.Memberships;

/**
 * 마켓 문이 쓰는 판정과 감사 — 마켓 화면의 컨트롤러와 대화의 마켓 도구가 같은 이 서비스를 지난다. 쓸 수 있는 계정이고 마켓이 꺼지지 않았는지, 거절을 그 대상으로 감사에
 * 남기는 것, 유일 키가 가른 것(같은 이름·별칭을 동시에)을 서버 오류가 아니라 거절로 바꾸는 것이 여기 한 곳에 있다.
 *
 * <p>계약: 던지는 것은 {@link MarketRefused} 뿐이고, 던지기 전에 거절을 감사에 남겼다.
 */
@Service
public class MarketAccess {

    private final Accounts accounts;
    private final MarketAudit audit;
    private final Memberships memberships;

    MarketAccess(Accounts accounts, MarketAudit audit, Memberships memberships) {
        this.accounts = accounts;
        this.audit = audit;
        this.memberships = memberships;
    }

    /** 쓸 수 있는 계정이고 그 사람의 Group 이 마켓을 끄지 않았다. */
    public boolean usable(String actor) {
        return accounts.usable(actor).isPresent() && !memberships.isOff(GroupFeature.MARKET, actor);
    }

    /** @param target 거절을 남길 감사의 대상 — {@code market:<항목 id>}, 올리기는 {@code market:<app|skill>} */
    public <T> T as(String actor, String target, Function<String, T> work) {
        try {
            if (accounts.usable(actor).isEmpty()) {
                throw MarketRefused.forbidden("the account is not usable");
            }
            if (memberships.isOff(GroupFeature.MARKET, actor)) {
                throw MarketRefused.forbidden("the market is turned off for this account");
            }
            return work.apply(actor);
        } catch (MarketRefused e) {
            audit.refused(actor, target, e.code());
            throw e;
        } catch (DataIntegrityViolationException e) {
            audit.refused(actor, target, "market.conflict");
            throw MarketRefused.conflict("market.conflict",
                    "someone else claimed the same name or revision at the same moment — look again");
        }
    }

    public static String target(String itemId) {
        return "market:" + itemId;
    }

    public static String putUpTarget(MarketKind kind) {
        return MarketAudit.target(kind, null);
    }

    public static long itemId(String id) {
        try {
            return Long.parseLong(id);
        } catch (NumberFormatException e) {
            throw MarketRefused.notFound();
        }
    }

    public static int number(String number) {
        try {
            return Integer.parseInt(number);
        } catch (NumberFormatException e) {
            throw MarketRefused.notFound();
        }
    }
}
