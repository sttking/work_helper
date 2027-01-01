package com.daquv.quviagent.areas;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import com.daquv.quviagent.relay.AuditEntry;
import com.daquv.quviagent.relay.AuditLog;
import com.daquv.quviagent.remotedir.SealedAccounts;

/** 이 배포의 영역 전부 — 묶음별로 걸러 도구가 쓴다. */
@Component
public class SettingAreas {

    private final List<SettingArea> all;

    private final SealedAccounts sealed;

    private final AuditLog audit;

    @Autowired
    public SettingAreas(List<SettingArea> all, SealedAccounts sealed, AuditLog audit) {
        this.all = List.copyOf(all);
        this.sealed = sealed;
        this.audit = audit;
    }

    /** 역할의 거절을 감사에 남기지 않는 영역들. */
    public SettingAreas(List<SettingArea> all, SealedAccounts sealed) {
        this(all, sealed, AuditLog.none());
    }

    /** 암호화된 비밀값을 받지 않는 영역들. */
    public SettingAreas(List<SettingArea> all) {
        this(all, null);
    }

    /** 비밀 칸의 값을 원격 서버의 명령이 암호화해 낸 것으로 받는 곳 — 없으면 null. */
    SealedAccounts sealed() {
        return sealed;
    }

    public List<SettingArea> all() {
        return all;
    }

    public List<SettingArea> in(SettingBundle bundle) {
        return all.stream().filter(a -> a.bundle() == bundle).toList();
    }

    public Optional<SettingArea> find(SettingBundle bundle, String name) {
        return in(bundle).stream().filter(a -> a.name().equals(name)).findFirst();
    }

    /** 읽기가 닫힌 영역의 거절 — {@link #editClosed} 와 같다. */
    SettingRefusal readClosed(SettingArea area, String person, String byRole) {
        return closed(area, person, area.readGate(), byRole);
    }

    /** 쓰기가 닫힌 영역의 거절 — 까닭이 역할이 아니면 그 까닭을, 역할이면 {@code byRole} 을 말하고 그 문의 거절을 감사에 남긴다. */
    SettingRefusal editClosed(SettingArea area, String person, String byRole) {
        return closed(area, person, area.editGate(), byRole);
    }

    private SettingRefusal closed(SettingArea area, String person, Optional<String> gate, String byRole) {
        return area.closedBecause(person).map(SettingRefusal::precondition).orElseGet(() -> {
            gate.ifPresent(name -> audit.record(new AuditEntry(Instant.now(), null, null, person,
                    AuditEntry.Action.PERMISSION_REFUSED, name, null, "NOT_HELD", null, null)));
            return SettingRefusal.forbidden(byRole);
        });
    }

    /** 이 사람이 읽을 수 있는 영역이 하나라도 있는 묶음 — 도구를 세울지 정한다. */
    public boolean offers(SettingBundle bundle, String person) {
        return person != null && in(bundle).stream().anyMatch(a -> a.mayRead(person) || a.mayEdit(person));
    }
}
