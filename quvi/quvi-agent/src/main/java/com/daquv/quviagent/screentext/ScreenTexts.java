package com.daquv.quviagent.screentext;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.daquv.quviagent.account.Account;
import com.daquv.quviagent.account.Accounts;
import com.daquv.quviagent.account.Role;
import com.daquv.quviagent.contract.ScreenTextApi;
import com.daquv.quviagent.group.Groups;
import com.daquv.quviagent.relay.AuditEntry;
import com.daquv.quviagent.relay.AuditLog;
import com.daquv.quviagent.words.Words;

/**
 * 채팅 화면의 세 자리(빈 화면 제목·입력 안내·꼬리말)에 Universe 가 정한 문구 — 읽는 문과 쓰는 문, 검증, 감사가 여기 한 곳에 있다.
 * 설정 화면의 컨트롤러와 대화의 설정 도구가 같은 이 서비스를 부른다.
 *
 * <p>불변식: 정하지 않은 자리는 줄이 없고 제품 문구가 선다 — 빈 글을 저장하면 줄을 지운다. 읽는 쪽은 자기가 닿는 Universe 의 문구만 읽고,
 * 쓰는 쪽은 System Admin(Group 이 닿는 Universe 어디든)이나 그 Universe 에 닿는 Universe Admin 이다.
 */
@Service
public class ScreenTexts {

    public static final List<String> LANGS = Words.LANGUAGES;

    // quvi-data 의 옛 칸(VARCHAR(500))과 같은 크기 — DBMS 에 따라 byte 로 센다.
    static final int MAX_BYTES = 500;

    private final Accounts accounts;
    private final Groups groups;
    private final UniverseScreenTextRepository rows;
    private final AuditLog audit;

    ScreenTexts(Accounts accounts, Groups groups, UniverseScreenTextRepository rows, AuditLog audit) {
        this.accounts = accounts;
        this.groups = groups;
        this.rows = rows;
        this.audit = audit;
    }

    /**
     * 그 Universe 의 문구 — {@code universeId} 가 null 이면 그 사람의 기본 Universe. 닿지 않는 Universe 는 읽는 사람이 쓸 수 있는
     * 사람일 때만 읽는다(설정 화면이 고치려 연다).
     *
     * @throws ScreenTextRejected 쓸 수 있는 계정이 아니거나 그 Universe 를 읽을 수 없다
     */
    @Transactional(readOnly = true)
    public ScreenTextApi.Texts read(String person, Long universeId) {
        Account me = usable(person);
        Long id = universeId != null ? universeId : me.universeId();
        if (id == null) {
            return new ScreenTextApi.Texts(null, Map.of());
        }
        if (!me.reaches(id) && !mayEdit(me, id)) {
            throw ScreenTextRejected.forbidden("the Universe is not yours");
        }
        return new ScreenTextApi.Texts(id, view(id));
    }

    /** 이 사람이 문구를 정할 수 있는 Universe — System Admin 은 Group 이 닿는 모두, Universe Admin 은 자기 것. */
    public ScreenTextApi.Editable editable(String person) {
        return accounts.usable(person).map(me -> new ScreenTextApi.Editable(editableIds(me)))
                .orElse(new ScreenTextApi.Editable(List.of()));
    }

    public boolean mayEdit(String person) {
        return !editable(person).universeIds().isEmpty();
    }

    /** 문구를 정하는 역할은 있는데 정할 Universe 가 없다. */
    public boolean adminWithoutUniverse(String person) {
        return accounts.usable(person).map(me -> (me.roles().contains(Role.SYSTEM_ADMIN)
                || me.roles().contains(Role.UNIVERSE_ADMIN)) && editableIds(me).isEmpty()).orElse(false);
    }

    /**
     * 받은 자리·언어만 쓴다 — 빈 글은 그 줄을 지운다. 바꾼 자리·언어마다 감사 한 줄이고, 바꾼 것이 없으면 감사도 없다.
     *
     * @throws ScreenTextRejected 쓸 수 없는 사람, 모르는 자리·언어, 칸보다 긴 문구
     */
    @Transactional
    public ScreenTextApi.Texts write(String person, Long universeId, Map<String, Map<String, String>> edit) {
        Account me = usable(person);
        if (universeId == null || !mayEdit(me, universeId)) {
            audit.record(new AuditEntry(Instant.now(), null, null, person, AuditEntry.Action.PERMISSION_REFUSED,
                    "setting:screen-text", null, "NOT_HELD", null, null));
            throw ScreenTextRejected.forbidden("only a System Admin, or a Universe Admin of the Universe, sets its screen words");
        }
        Map<String, Map<String, String>> asked = edit == null ? Map.of() : edit;
        List<String> changed = new ArrayList<>();
        // 먼저 모두 살펴 거절하면 아무것도 쓰지 않는다.
        List<Pending> pending = new ArrayList<>();
        for (Map.Entry<String, Map<String, String>> spotEntry : asked.entrySet()) {
            ScreenSpot spot = ScreenSpot.parse(spotEntry.getKey()).orElseThrow(
                    () -> ScreenTextRejected.invalid("'" + spotEntry.getKey() + "' is not a spot of the chat screen"));
            Map<String, String> byLang = spotEntry.getValue() == null ? Map.of() : spotEntry.getValue();
            for (Map.Entry<String, String> langEntry : byLang.entrySet()) {
                String lang = langEntry.getKey();
                if (!LANGS.contains(lang)) {
                    throw ScreenTextRejected.invalid("'" + lang + "' is not a screen language");
                }
                String text = langEntry.getValue() == null ? "" : langEntry.getValue().strip();
                if (text.getBytes(StandardCharsets.UTF_8).length > MAX_BYTES) {
                    throw ScreenTextRejected.invalid("the words of '" + spot.wire() + "' (" + lang + ") are too long");
                }
                pending.add(new Pending(spot, lang, text));
            }
        }
        LocalDateTime now = LocalDateTime.now(ZoneOffset.UTC);
        for (Pending p : pending) {
            UniverseScreenText.Key key = new UniverseScreenText.Key(universeId, p.spot().wire(), p.lang());
            UniverseScreenText row = rows.findById(key).orElse(null);
            if (p.text().isEmpty()) {
                if (row != null) {
                    rows.delete(row);
                    changed.add(p.spot().wire() + "." + p.lang());
                }
            } else if (row == null) {
                rows.save(new UniverseScreenText(universeId, p.spot().wire(), p.lang(), p.text(), person, now));
                changed.add(p.spot().wire() + "." + p.lang());
            } else if (!row.getTextValue().equals(p.text())) {
                row.change(p.text(), person, now);
                rows.save(row);
                changed.add(p.spot().wire() + "." + p.lang());
            }
        }
        // 문구는 싣지 않는다 — 바꾼 자리·언어마다 한 줄, 그것만 남는다.
        changed.forEach(what -> audit.record(new AuditEntry(Instant.now(), null, null, person,
                AuditEntry.Action.SETTING_CHANGED, "setting:screen-text:" + universeId, null, what, null, null)));
        return new ScreenTextApi.Texts(universeId, view(universeId));
    }

    private record Pending(ScreenSpot spot, String lang, String text) {
    }

    private Map<String, Map<String, String>> view(Long universeId) {
        List<UniverseScreenText> found = rows.findByUniverseId(universeId);
        Map<String, Map<String, String>> out = new LinkedHashMap<>();
        for (ScreenSpot spot : ScreenSpot.values()) {
            for (String lang : LANGS) {
                found.stream().filter(r -> r.getSpot().equals(spot.wire()) && r.getLang().equals(lang)).findFirst()
                        .ifPresent(r -> out.computeIfAbsent(spot.wire(), k -> new LinkedHashMap<>())
                                .put(lang, r.getTextValue()));
            }
        }
        return out;
    }

    private boolean mayEdit(Account me, Long universeId) {
        return editableIds(me).contains(universeId);
    }

    private List<Long> editableIds(Account me) {
        if (me.roles().contains(Role.SYSTEM_ADMIN)) {
            return groups.linkedUniverses();
        }
        return me.roles().contains(Role.UNIVERSE_ADMIN) ? me.universeIds() : List.of();
    }

    private Account usable(String person) {
        return accounts.usable(person).orElseThrow(() -> ScreenTextRejected.forbidden("the account is not usable"));
    }
}
