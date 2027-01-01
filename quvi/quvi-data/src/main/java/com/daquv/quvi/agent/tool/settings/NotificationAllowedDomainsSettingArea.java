package com.daquv.quvi.agent.tool.settings;

import com.daquv.quvi.agent.tool.dto.ConfirmRequiredData;
import com.daquv.quvi.config.security.QuviRole;
import com.daquv.quvi.dto.notification.NotificationSettingsView;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.i18n.Said;
import com.daquv.quvi.service.notification.NotificationMailSettings;
import com.daquv.quvi.service.notification.NotificationSettingsService;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Notifications 화면 메일 통로의 허용 도메인 — 배포 전체 한 벌이라 System Admin 이 누른다. SMTP 칸은 건드리지 않는다: 메일 통로
 * 영역(notificationMail)의 저장과 따로 써, env 에 선 통로가 화면 저장값으로 굳지 않는다.
 */
@Component
@RequiredArgsConstructor
public class NotificationAllowedDomainsSettingArea implements SettingArea {

    static final String NAME = "notificationAllowedDomains";
    static final String DOMAINS = "allowedDomains";

    private final NotificationSettingsService service;

    @Override
    public String name() {
        return NAME;
    }

    @Override
    public SettingBundle bundle() {
        return SettingBundle.QU_FEED;
    }

    @Override
    public String summary() {
        return "The domains Notification mail may go to, for the whole deployment, and the mail recipients of this "
                + "Universe with an address outside them.";
    }

    @Override
    public String screen() {
        return "Notifications screen";
    }

    @Override
    public Set<QuviRole> editors() {
        return SYSTEM_ADMINS;
    }

    @Override
    public Set<String> ops() {
        return Set.of(SettingEdit.SET);
    }

    @Override
    public List<SettingField> fields() {
        return List.of(SettingField.required(DOMAINS, "array").note("the whole list of mail domains (example.com); "
                + "a subdomain is listed on its own; an empty array lifts the restriction"));
    }

    @Override
    public Object read(SettingScope scope) {
        NotificationSettingsView v = service.view(scope.userId());
        Map<String, Object> m = new LinkedHashMap<>();
        m.put(DOMAINS, domainsOf(v));
        m.put("outsideDomains", v.outsideDomains() == null ? Map.of() : v.outsideDomains());
        return m;
    }

    @Override
    public SettingPlan plan(SettingScope scope, SettingEdit edit) {
        if (!edit.has(DOMAINS)) {
            throw SettingRefusal.missing(DOMAINS + " is required: the whole list, or an empty array to lift the "
                    + "restriction. Nothing was changed.");
        }
        List<String> next = normalized(edit);
        List<String> now = domainsOf(service.view(scope.userId()));
        List<ConfirmRequiredData.Change> changes = new ArrayList<>();
        if (!now.equals(next)) {
            changes.add(ConfirmRequiredData.Change.of(DOMAINS, shown(now), shown(next)));
        }
        return SettingPlan.of(NotificationAreaValues.item(DOMAINS), changes)
                .effect(Said.of("effect.notificationAllowedDomains"));
    }

    @Override
    public Object apply(SettingScope scope, SettingEdit edit, Map<String, String> secrets) {
        service.saveAllowedDomains(scope.userId(), normalized(edit));
        return read(scope);
    }

    private static List<String> normalized(SettingEdit edit) {
        try {
            return NotificationMailSettings.domains(NotificationAreaValues.strings(edit, DOMAINS));
        } catch (BusinessException e) {
            throw SettingRefusal.invalid(e.getMessage() + ". Nothing was changed.");
        }
    }

    private static List<String> domainsOf(NotificationSettingsView v) {
        return v.mail() == null || v.mail().allowedDomains() == null ? List.of() : v.mail().allowedDomains();
    }

    private static Object shown(List<String> domains) {
        return NotificationAreaValues.orWord(domains, "value.allowedDomains.all");
    }
}
