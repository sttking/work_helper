package com.daquv.quviagent.screentext;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.List;

import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import com.daquv.quviagent.relay.AuditEntry;
import com.daquv.quviagent.relay.AuditLog;
import com.daquv.quviagent.settings.EarlierSettingStep;

import lombok.extern.slf4j.Slf4j;

/**
 * 옛 quvi 의 Universe 별 채팅 화면 문구를 quring 의 자리({@code quring_universe_screen_text})로 옮긴다(LLM-I27).
 *
 * <p>불변식: 그 Universe 의 그 자리·언어에 이미 줄이 있으면 — 사람이 정했거나 앞서 옮겼다 — 덮지 않는다. 문구는 로그·감사에 싣지 않고 개수만
 * 남긴다. 칸에 들어가지 않는 글(500바이트 초과)은 옮기지 않고 센다.
 */
@Slf4j
@Component
@Order(40)
class ScreenTextImport implements EarlierSettingStep {

    static final String ACTOR = "first-start";

    private final QuviScreenTexts old;
    private final UniverseScreenTextRepository rows;
    private final AuditLog audit;

    ScreenTextImport(QuviScreenTexts old, UniverseScreenTextRepository rows, AuditLog audit) {
        this.old = old;
        this.rows = rows;
        this.audit = audit;
    }

    @Override
    public String key() {
        return "screenText";
    }

    @Override
    @Transactional
    public boolean run() {
        List<QuviScreenTexts.Entry> entries = old.read();
        LocalDateTime now = LocalDateTime.now(ZoneOffset.UTC);
        int carried = 0;
        int there = 0;
        int tooLong = 0;
        for (QuviScreenTexts.Entry e : entries) {
            if (e.text().getBytes(StandardCharsets.UTF_8).length > ScreenTexts.MAX_BYTES) {
                tooLong++;
                continue;
            }
            if (rows.findById(new UniverseScreenText.Key(e.universeId(), e.spot().wire(), e.lang())).isPresent()) {
                there++;
                continue;
            }
            rows.save(new UniverseScreenText(e.universeId(), e.spot().wire(), e.lang(), e.text(), ACTOR, now));
            carried++;
        }
        log.info("[screen-text-import] carried {} screen word(s), {} already there, {} too long to carry", carried,
                there, tooLong);
        if (carried > 0) {
            audit.record(new AuditEntry(Instant.now(), null, null, ACTOR, AuditEntry.Action.SETTING_CHANGED,
                    "setting:screen-text:first-start:" + carried, null, "FIRST_START", null, null));
        }
        return true;
    }
}
