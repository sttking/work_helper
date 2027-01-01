package com.daquv.quvi.agent.tool.settings;

import com.daquv.quvi.agent.tool.dto.ConfirmRequiredData;
import com.daquv.quvi.dto.notification.NotificationRecipientRequest;
import com.daquv.quvi.dto.notification.NotificationSettingsView;
import com.daquv.quvi.i18n.Said;
import com.daquv.quvi.service.notification.NotificationSettings;
import com.daquv.quvi.service.notification.NotificationSettingsService;
import com.daquv.quvi.service.notification.WebhookChannel;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 메일 받는 곳이 agent 가 만든 파일을 받는가 — Notifications 화면 받는 곳 저장의 한 칸. 저장은 받는 곳 한 벌을 통째로 보내므로 다른
 * 칸은 저장된 값을 그대로 잇는다.
 */
@Component
@RequiredArgsConstructor
public class NotificationRecipientFilesSettingArea implements SettingArea {

    static final String NAME = "notificationRecipientFiles";
    static final String FILES = "files";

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
        return "Which mail recipients of this Universe take the files an agent makes, past the evidence-row cap (id is "
                + "the id in area notificationRecipients).";
    }

    @Override
    public String screen() {
        return "Notifications screen";
    }

    @Override
    public Set<String> ops() {
        return Set.of(SettingEdit.UPDATE);
    }

    @Override
    public List<SettingField> fields() {
        return List.of(SettingField.required(FILES, "boolean").note("mail recipients only; a Webhook carries no "
                + "file link"));
    }

    @Override
    public Object read(SettingScope scope) {
        List<Map<String, Object>> rows = new ArrayList<>();
        for (NotificationSettings.Recipient r : service.view(scope.userId()).recipients()) {
            if (WebhookChannel.ID.equals(r.getChannel())) {
                continue;
            }
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("id", r.getId());
            row.put("name", r.getName());
            row.put(FILES, r.isFiles());
            rows.add(row);
        }
        return rows;
    }

    @Override
    public SettingPlan plan(SettingScope scope, SettingEdit edit) {
        NotificationSettingsView v = service.view(scope.userId());
        NotificationSettings.Recipient r = mailRecipient(v, edit.id());
        Boolean files = NotificationAreaValues.bool(edit, FILES);
        if (files == null) {
            throw SettingRefusal.missing(FILES + " is required: true or false. Nothing was changed.");
        }
        List<String> outside = v.outsideDomains() == null ? null : v.outsideDomains().get(r.getId());
        if (outside != null) {
            // 받는 곳 저장은 허용 도메인 밖 주소를 거절한다 — 이 칸 하나만 바꿔도 같은 저장을 지난다.
            throw SettingRefusal.invalid("Recipient " + r.getName() + " has addresses outside the allowed mail domains "
                    + outside + ", so its save is refused; fix its addresses in area notificationRecipients first. "
                    + "Nothing was changed.");
        }
        List<ConfirmRequiredData.Change> changes = new ArrayList<>();
        if (r.isFiles() != files) {
            changes.add(ConfirmRequiredData.Change.of(FILES, r.isFiles(), files));
        }
        return SettingPlan.of(r.getName(), changes).effect(Said.of(files ? "effect.notificationRecipientFiles.on"
                : "effect.notificationRecipientFiles.off"));
    }

    @Override
    public Object apply(SettingScope scope, SettingEdit edit, Map<String, String> secrets) {
        NotificationSettings.Recipient r = mailRecipient(service.view(scope.userId()), edit.id());
        NotificationRecipientRequest request = new NotificationRecipientRequest(r.getName(), r.getDescription(),
                r.getChannel(), r.getAddresses(), r.ccTargets(), r.bccTargets(), r.getWebhookAlias(),
                NotificationAreaValues.bool(edit, FILES));
        NotificationSettingsView after = service.saveRecipient(scope.userId(), r.getId(), request);
        return after.recipients().stream().filter(x -> x.getId().equals(r.getId())).findFirst()
                .map(x -> (Object) Map.of("id", x.getId(), "name", x.getName(), FILES, x.isFiles()))
                .orElse(Map.of("id", r.getId()));
    }

    private static NotificationSettings.Recipient mailRecipient(NotificationSettingsView v, String id) {
        if (id == null || id.isBlank()) {
            throw SettingRefusal.missing("id is required: a recipient id from ReadQuFeed area " + NAME + ".");
        }
        NotificationSettings.Recipient r = v.recipients().stream().filter(x -> id.equals(x.getId())).findFirst()
                .orElseThrow(() -> SettingRefusal.notFound("recipient", id));
        if (WebhookChannel.ID.equals(r.getChannel())) {
            throw SettingRefusal.invalid("Recipient " + r.getName() + " goes to a Webhook, which carries no file link. "
                    + "Nothing was changed.");
        }
        return r;
    }
}
