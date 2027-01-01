package com.daquv.quviagent.market;

import java.time.Instant;
import java.util.Locale;

import org.springframework.stereotype.Component;

import com.daquv.quviagent.relay.AuditEntry;
import com.daquv.quviagent.relay.AuditLog;

/**
 * 마켓의 감사 줄 — 대상은 {@code market:<app|skill>:<항목 id>}(거절은 {@code market:<항목 id>}, 올리기의 거절은 {@code market:<app|skill>}), 코드는 한 일 또는 거절
 * 이름. 이름·본문·번들·필요한 것의 글은 싣지 않는다.
 */
@Component
class MarketAudit {

    private final AuditLog audit;

    MarketAudit(AuditLog audit) {
        this.audit = audit;
    }

    void changed(String actor, MarketItem item, String what) {
        audit.record(new AuditEntry(Instant.now(), null, null, actor, AuditEntry.Action.MARKET_CHANGED,
                target(item.getKind(), item.getItemId()), null, what, null, null));
    }

    void refused(String actor, String target, String code) {
        audit.record(new AuditEntry(Instant.now(), null, null, actor, AuditEntry.Action.MARKET_REFUSED, target, null,
                code, null, null));
    }

    static String target(MarketKind kind, Long itemId) {
        String base = "market:" + kind.name().toLowerCase(Locale.ROOT);
        return itemId == null ? base : base + ":" + itemId;
    }
}
