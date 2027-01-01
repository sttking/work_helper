package com.daquv.quviagent.areas.settings;

import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.Supplier;

import org.springframework.stereotype.Component;

import com.daquv.quviagent.areas.SettingEdit;
import com.daquv.quviagent.areas.SettingField;
import com.daquv.quviagent.areas.SettingPlan;
import com.daquv.quviagent.areas.SettingRefusal;
import com.daquv.quviagent.relay.AuditEntry;
import com.daquv.quviagent.relay.AuditLog;
import com.daquv.quviagent.relay.CardSecrets;
import com.daquv.quviagent.relay.CardValue;
import com.daquv.quviagent.settings.SystemAdmins;
import com.daquv.quviagent.storedtime.StoredTimeMove;
import com.daquv.quviagent.storedtime.StoredTimeRefused;
import com.daquv.quviagent.words.Words;

/** 저장된 시각을 UTC 로 옮기는 한 번의 운영 작업 — 화면이 없고 대화에서만 한다. */
@Component
class StoredTimesArea extends SystemAdminArea {

    private static final String LIMIT = "limitSeconds";
    private static final String ZONE = "jvm:";

    private final StoredTimeMove move;
    private final AuditLog audit;

    StoredTimesArea(SystemAdmins admins, StoredTimeMove move, AuditLog audit) {
        super(admins);
        this.move = move;
        this.audit = audit;
    }

    @Override
    public String name() {
        return "stored-times";
    }

    // 배포의 모든 시각을 한 번에 바꾸고 그동안 모두를 세운다 — 나눠 줄 권한이 아니다.
    @Override
    Optional<String> delegatedTo() {
        return Optional.empty();
    }

    @Override
    public String summary() {
        return "How this server's database writes times ('utc', or 'jvm:<zone>' as an earlier version did): op 'run' moves every "
                + "stored time to UTC once, op 'restore' moves them back. Everybody's requests wait while it runs";
    }

    @Override
    public String screen() {
        return "Stored times (no screen; only in a conversation)";
    }

    @Override
    public Set<String> ops() {
        return Set.of("run", "restore");
    }

    @Override
    public List<SettingField> fields() {
        return List.of(SettingField.of(LIMIT, "integer", "The longest everybody may wait, in seconds; past it everything is put back "
                + "as it was. Default " + StoredTimeMove.DEFAULT_LIMIT_SECONDS + ", at most " + StoredTimeMove.MAX_LIMIT_SECONDS));
    }

    @Override
    public Object read(String person) {
        StoredTimeMove.State state = move.state();
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("writtenAs", state.basis());
        out.put("movedFrom", state.movedFrom());
        return out;
    }

    @Override
    public SettingPlan plan(String person, SettingEdit edit) {
        int limit = limit(edit);
        StoredTimeMove.Preview p = refusing(() -> move.preview(back(edit)));
        return new SettingPlan(null, List.of(change("storedTimes", basis(p.from()), basis(p.to()))),
                Words.say("card.effect.stored-times", "columns", p.columns(), "tables", p.tables(), "rows", p.rows()),
                Words.say("card.warning.stored-times", "seconds", limit));
    }

    @Override
    public Object apply(String person, SettingEdit edit, CardSecrets secrets) {
        int limit = limit(edit);
        StoredTimeMove.Moved moved = refusing(() -> move.move(back(edit), limit));
        audit.record(new AuditEntry(Instant.now(), null, null, person, AuditEntry.Action.SETTING_CHANGED, "setting:stored-times",
                null, moved.to(), null, null));
        return moved;
    }

    private static CardValue basis(String basis) {
        return basis != null && basis.startsWith(ZONE) ? CardValue.coded(basis,
                Words.say("card.value.zoneTime", "zone", basis.substring(ZONE.length())))
                : CardValue.code("storedTimes", basis);
    }

    private static boolean back(SettingEdit edit) {
        return "restore".equals(edit.op());
    }

    private static int limit(SettingEdit edit) {
        Integer given = integer(LIMIT, edit.value(LIMIT));
        if (given == null) {
            return StoredTimeMove.DEFAULT_LIMIT_SECONDS;
        }
        if (given < 1 || given > StoredTimeMove.MAX_LIMIT_SECONDS) {
            throw SettingRefusal.invalid("'" + LIMIT + "' must be 1 to " + StoredTimeMove.MAX_LIMIT_SECONDS);
        }
        return given;
    }

    private static <T> T refusing(Supplier<T> work) {
        try {
            return work.get();
        } catch (StoredTimeRefused e) {
            throw SettingRefusal.precondition(e.getMessage());
        }
    }
}
