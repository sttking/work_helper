package com.daquv.quviagent.askorder;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import com.daquv.quviagent.relay.AuditEntry;
import com.daquv.quviagent.relay.AuditLog;
import com.daquv.quviagent.settings.SystemAdmins;

/** 회사가 쉬는 날 — 처음에는 비어 있고, 근무 시간만 세는 단계는 이 날들을 세지 않는다. 어느 Ask Order 에나 같다. */
@Service
public class Holidays {

    private static final String REFUSED = "Holidays need the permission " + AskOrderPermissions.ASK_ORDER_MANAGE;

    private final QuringHolidayRepository rows;
    private final SystemAdmins admins;
    private final AuditLog audit;
    private final TransactionTemplate tx;

    Holidays(QuringHolidayRepository rows, SystemAdmins admins, AuditLog audit, PlatformTransactionManager transactions) {
        this.rows = rows;
        this.admins = admins;
        this.audit = audit;
        this.tx = new TransactionTemplate(transactions);
    }

    Set<LocalDate> days() {
        return tx.execute(s -> rows.findAllByDay().stream().map(h -> LocalDate.parse(h.getDay()))
                .collect(Collectors.toUnmodifiableSet()));
    }

    /**
     * 날짜 순, 이름과 함께. 이름이 없으면 빈 글.
     *
     * @throws SystemAdmins.Refused 읽을 수 없는 사람
     */
    public Map<LocalDate, String> list(String actor) {
        admins.require(actor, AskOrderPermissions.ASK_ORDER_MANAGE, REFUSED);
        Map<LocalDate, String> out = new LinkedHashMap<>();
        tx.executeWithoutResult(s -> rows.findAllByDay()
                .forEach(h -> out.put(LocalDate.parse(h.getDay()), h.getName() == null ? "" : h.getName())));
        return out;
    }

    /** 이미 있는 날은 이름만 바뀐다. */
    public void add(String actor, Map<LocalDate, String> days) {
        change(actor, "add", () -> days.forEach((day, name) -> {
            rows.deleteByDay(day.toString());
            rows.saveAndFlush(new QuringHoliday(day, name == null || name.isBlank() ? null : name, actor,
                    LocalDateTime.now(Clock.systemUTC())));
        }));
    }

    public void delete(String actor, Collection<LocalDate> days) {
        change(actor, "delete", () -> days.forEach(day -> rows.deleteByDay(day.toString())));
    }

    private void change(String actor, String kind, Runnable work) {
        admins.require(actor, AskOrderPermissions.ASK_ORDER_MANAGE, REFUSED);
        try {
            tx.executeWithoutResult(s -> work.run());
        } catch (DataIntegrityViolationException e) {
            // 같은 날을 다른 인스턴스가 먼저 적었다 — 이제 그 줄이 있으니 한 번 더 하면 된다.
            tx.executeWithoutResult(s -> work.run());
        }
        audit.record(new AuditEntry(Instant.now(), null, null, actor, AuditEntry.Action.SETTING_CHANGED,
                "setting:holidays", null, kind, null, null));
    }
}
