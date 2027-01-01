package com.daquv.quvi.agent.tool.settings;

import com.daquv.quvi.agent.tool.dto.CardValue;
import com.daquv.quvi.agent.tool.dto.ConfirmRequiredData;
import com.daquv.quvi.dto.notification.NotificationIssueAlertRequest;
import com.daquv.quvi.dto.notification.NotificationRecipientRequest;
import com.daquv.quvi.dto.notification.NotificationSettingsView;
import com.daquv.quvi.entity.IssueKind;
import com.daquv.quvi.i18n.Said;
import com.daquv.quvi.service.issue.QuFeedThreadService;
import com.daquv.quvi.service.notification.MailNotificationChannel;
import com.daquv.quvi.service.notification.NotificationSettings;
import com.daquv.quvi.service.notification.NotificationSettingsService;
import com.daquv.quvi.service.notification.WebhookChannel;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * Notifications 화면의 받는 곳 — 통로·대상과 Issue 알림 종류. 저장하는 즉시 쓰인다. 허용 도메인 판정은 저장하는 service 가 한다.
 *
 * <p>agent 가 만든 파일을 받는 스위치는 이 영역의 칸이 아니라 {@link NotificationRecipientFilesSettingArea} 다 — 여기서 고칠 때는
 * 저장된 값을 그대로 잇는다.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class NotificationRecipientsSettingArea implements SettingArea {

    static final String NAME = "notificationRecipients";
    private static final int MAX_NAME = 40;
    private static final int MAX_RECIPIENTS = 50;
    private static final int MAX_ADDRESSES = 50;
    private static final List<String> CHANNELS = List.of(MailNotificationChannel.ID, WebhookChannel.ID);
    private static final List<String> ISSUE_KINDS = Arrays.stream(IssueKind.values()).map(Enum::name).toList();
    private static final Set<String> RECIPIENT_FIELDS = Set.of("name", "description", "channel", "addresses",
            "ccAddresses", "bccAddresses", "webhookAlias");

    private final NotificationSettingsService service;
    private final QuFeedThreadService quFeedThreads;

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
        return "Notification recipients of this Universe: their channel (mail To/Cc/Bcc addresses or a Webhook Alias) "
                + "and the Issue kinds they are alerted of";
    }

    @Override
    public String screen() {
        return "Notifications screen";
    }

    @Override
    public Set<String> ops() {
        return Set.of(SettingEdit.ADD, SettingEdit.UPDATE, SettingEdit.DELETE);
    }

    @Override
    public List<SettingField> fields() {
        return List.of(
                SettingField.of("name", "string").requiredOnAdd()
                        .note("Notifications and Triggers pick a recipient by this name (case-insensitive); at most "
                                + MAX_NAME + " characters"),
                SettingField.of("description", "string"),
                SettingField.of("channel", "string").oneOf(CHANNELS).note("mail when left out on add"),
                SettingField.of("addresses", "array")
                        .note("mail only: the To addresses, at least one. To, Cc and Bcc together hold at most "
                                + MAX_ADDRESSES + " and no address twice; each must be in allowedDomains when that is "
                                + "not empty. The array replaces the stored one"),
                SettingField.of("ccAddresses", "array").note("mail only: the Cc addresses; the array replaces the stored one"),
                SettingField.of("bccAddresses", "array")
                        .note("mail only: the Bcc addresses, hidden from the others; the array replaces the stored one"),
                SettingField.of("webhookAlias", "string")
                        .note("webhook only: an alias from webhooks in this area's read (an approved Webhook)"),
                SettingField.of("issueAlertKinds", "array").oneOf(ISSUE_KINDS)
                        .note("Issue kinds whose opening notifies this recipient; an empty array turns Issue alerts "
                                + "off. Those alerts run the recipient's SQL conditions as the person who saves this"));
    }

    @Override
    public Object read(SettingScope scope) {
        NotificationSettingsView v = service.view(scope.userId());
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("recipients", v.recipients().stream().map(r -> row(r, v)).toList());
        out.put("webhooks", v.webhooks());
        out.put("allowedDomains", v.mail() == null ? List.of() : v.mail().allowedDomains());
        if (v.mailNotReady() != null) {
            out.put("mailNotReady", v.mailNotReady());
        }
        return out;
    }

    @Override
    public SettingPlan plan(SettingScope scope, SettingEdit edit) {
        NotificationSettingsView v = service.view(scope.userId());
        if (SettingEdit.DELETE.equals(edit.op())) {
            NotificationSettings.Recipient r = stored(v, edit.id());
            if (r.getConditions() != null && r.getConditions().stream().anyMatch(c -> c.getActive() != null)) {
                throw SettingRefusal.invalid("Recipient " + r.getName() + " has approved SQL conditions — request their "
                        + "removal in area notificationConditions (op delete) and have them approved first. Nothing "
                        + "was changed.");
            }
            List<ConfirmRequiredData.Change> changes = new ArrayList<>();
            NotificationAreaValues.change(changes, "channel", channel(r), null);
            if (WebhookChannel.ID.equals(r.getChannel())) {
                NotificationAreaValues.change(changes, "webhookAlias", r.getWebhookAlias(), null);
            } else {
                NotificationAreaValues.change(changes, "addresses", mailTo(r), null);
                NotificationAreaValues.change(changes, "ccAddresses", mailCc(r), null);
                NotificationAreaValues.change(changes, "bccAddresses", mailBcc(r), null);
            }
            return SettingPlan.of(r.getName(), changes).effect(Said.of("effect.notificationRecipients.delete"));
        }
        NotificationSettings.Recipient before = SettingEdit.ADD.equals(edit.op()) ? null : stored(v, edit.id());
        Proposed next = proposed(before, edit);
        check(v, before, next, edit);
        List<ConfirmRequiredData.Change> changes = new ArrayList<>();
        if (touchesRecipient(edit)) {
            NotificationAreaValues.change(changes, "name", before == null ? null : before.getName(), next.name);
            NotificationAreaValues.change(changes, "description", before == null ? null : before.getDescription(),
                    next.description);
            NotificationAreaValues.change(changes, "channel", before == null ? null : channel(before),
                    CardValue.code("channel", next.channel));
            if (next.mail()) {
                NotificationAreaValues.change(changes, "addresses", before == null ? null : mailTo(before), next.to);
                NotificationAreaValues.change(changes, "ccAddresses", before == null ? null : mailCc(before), next.cc);
                NotificationAreaValues.change(changes, "bccAddresses", before == null ? null : mailBcc(before), next.bcc);
            } else {
                NotificationAreaValues.change(changes, "webhookAlias", before == null ? null : before.getWebhookAlias(),
                        next.webhookAlias);
            }
        }
        if (next.kinds != null) {
            NotificationAreaValues.change(changes, "issueAlertKinds", before == null ? null
                    : NotificationAreaValues.codes("issueAlertKinds", kindsOf(before)),
                    NotificationAreaValues.codes("issueAlertKinds", next.kinds));
        }
        return SettingPlan.of(next.name, changes).effect(effect(v, before, next));
    }

    @Override
    public Object apply(SettingScope scope, SettingEdit edit, Map<String, String> secrets) {
        String userId = scope.userId();
        if (SettingEdit.DELETE.equals(edit.op())) {
            NotificationSettingsView v = service.view(userId);
            String name = stored(v, edit.id()).getName();
            NotificationSettingsView after = service.deleteRecipient(userId, edit.id());
            endThreads(after.universeId(), userId, name);
            return Map.of("deleted", edit.id(), "name", name);
        }
        NotificationSettingsView v = service.view(userId);
        NotificationSettings.Recipient before = SettingEdit.ADD.equals(edit.op()) ? null : stored(v, edit.id());
        Proposed next = proposed(before, edit);
        String id = edit.id();
        NotificationSettingsView after = v;
        if (before == null || touchesRecipient(edit)) {
            // 파일 스위치는 이 칸들 밖이다 — 고칠 때는 저장된 값을, 새로 만들 때는 기본(꺼짐)을 넘긴다.
            NotificationRecipientRequest request = new NotificationRecipientRequest(next.name, next.description,
                    next.channel, next.to, next.cc, next.bcc, next.webhookAlias, before != null && before.isFiles());
            after = service.saveRecipient(userId, id, request);
            if (id == null) {
                id = after.recipients().stream().filter(r -> NotificationSettings.sameName(r.getName(), next.name))
                        .map(NotificationSettings.Recipient::getId).findFirst().orElse(null);
            } else if (!NotificationSettings.sameName(before.getName(), next.name)) {
                // 알림은 받는 곳을 이름으로 고른다 — 화면의 저장과 같이 옛 이름의 QuFeed Issue 를 끝낸다.
                endThreads(after.universeId(), userId, before.getName());
            }
        }
        if (next.kinds != null && id != null) {
            after = service.saveIssueAlert(userId, id, new NotificationIssueAlertRequest(next.kinds));
        }
        String savedId = id;
        NotificationSettingsView saved = after;
        return saved.recipients().stream().filter(r -> r.getId().equals(savedId)).findFirst()
                .map(r -> (Object) row(r, saved)).orElse(Map.of("id", String.valueOf(savedId)));
    }

    private void endThreads(Long universeId, String userId, String name) {
        if (name == null) {
            return;
        }
        try {
            quFeedThreads.endNotificationThreads(universeId, userId, name, null);
        } catch (RuntimeException e) {
            // 받는 곳은 이미 바뀌었다 — 닫지 못한 Issue 때문에 저장을 실패로 돌리지 않는다.
            log.warn("받는 곳 '{}' 의 QuFeed Issue 를 닫지 못했다 (universeId={}): {}", name, universeId, e.toString());
        }
    }

    private static boolean touchesRecipient(SettingEdit edit) {
        return edit.values().keySet().stream().anyMatch(RECIPIENT_FIELDS::contains);
    }

    /** 받는 곳 칸이 바뀐 모습 — 주지 않은 칸은 저장된 값을 잇는다. kinds 는 주지 않았으면 null. */
    private record Proposed(String name, String description, String channel, List<String> to, List<String> cc,
                            List<String> bcc, String webhookAlias, List<String> kinds) {
        boolean mail() {
            return MailNotificationChannel.ID.equals(channel);
        }
    }

    private static Proposed proposed(NotificationSettings.Recipient before, SettingEdit edit) {
        String name = edit.has("name") ? NotificationAreaValues.blankToNull(NotificationAreaValues.text(edit, "name"))
                : before == null ? null : before.getName();
        String description = edit.has("description")
                ? NotificationAreaValues.blankToNull(NotificationAreaValues.text(edit, "description"))
                : before == null ? null : before.getDescription();
        String channel = edit.has("channel") ? NotificationAreaValues.blankToNull(NotificationAreaValues.text(edit, "channel"))
                : before == null ? null : before.getChannel();
        channel = channel == null ? MailNotificationChannel.ID : channel.toLowerCase(Locale.ROOT);
        List<String> to = edit.has("addresses") ? NotificationAreaValues.strings(edit, "addresses")
                : before == null ? List.of() : mailTo(before);
        List<String> cc = edit.has("ccAddresses") ? NotificationAreaValues.strings(edit, "ccAddresses")
                : before == null ? List.of() : mailCc(before);
        List<String> bcc = edit.has("bccAddresses") ? NotificationAreaValues.strings(edit, "bccAddresses")
                : before == null ? List.of() : mailBcc(before);
        String alias = edit.has("webhookAlias")
                ? NotificationAreaValues.blankToNull(NotificationAreaValues.text(edit, "webhookAlias"))
                : before == null ? null : before.getWebhookAlias();
        List<String> kinds = null;
        if (edit.has("issueAlertKinds")) {
            kinds = new ArrayList<>();
            for (String k : NotificationAreaValues.strings(edit, "issueAlertKinds")) {
                String kind = k.toUpperCase(Locale.ROOT);
                if (!ISSUE_KINDS.contains(kind)) {
                    throw SettingRefusal.invalid("issueAlertKinds: " + k + " is not an Issue kind. Kinds: " + ISSUE_KINDS);
                }
                if (!kinds.contains(kind)) {
                    kinds.add(kind);
                }
            }
        }
        boolean mail = MailNotificationChannel.ID.equals(channel);
        return new Proposed(name, description, channel, mail ? to : List.of(), mail ? cc : List.of(),
                mail ? bcc : List.of(), mail ? null : alias, kinds);
    }

    private static void check(NotificationSettingsView v, NotificationSettings.Recipient before, Proposed next,
                              SettingEdit edit) {
        if (next.name == null) {
            throw SettingRefusal.missing("name is required: the name Notifications pick this recipient by.");
        }
        if (next.name.length() > MAX_NAME) {
            throw SettingRefusal.invalid("name is at most " + MAX_NAME + " characters.");
        }
        boolean taken = v.recipients().stream().anyMatch(o -> o != before
                && NotificationSettings.sameName(o.getName(), next.name));
        if (taken) {
            throw SettingRefusal.invalid("A recipient named '" + next.name + "' already exists (names are "
                    + "case-insensitive). Recipients: " + v.recipients().stream()
                    .map(NotificationSettings.Recipient::getName).toList());
        }
        if (before == null && v.recipients().size() >= MAX_RECIPIENTS) {
            throw SettingRefusal.invalid("A Universe holds at most " + MAX_RECIPIENTS + " recipients.");
        }
        if (!CHANNELS.contains(next.channel)) {
            throw SettingRefusal.invalid("channel is one of " + CHANNELS + ", not `" + next.channel + "`.");
        }
        if (next.mail()) {
            if (edit.has("webhookAlias")) {
                throw SettingRefusal.invalid("webhookAlias is for channel webhook; this recipient goes by mail.");
            }
            if (next.to.isEmpty()) {
                throw SettingRefusal.missing("A mail recipient needs at least one address in addresses (To).");
            }
            List<String> all = new ArrayList<>(next.to);
            all.addAll(next.cc);
            all.addAll(next.bcc);
            if (all.size() > MAX_ADDRESSES) {
                throw SettingRefusal.invalid("At most " + MAX_ADDRESSES + " addresses in To, Cc and Bcc together.");
            }
        } else {
            for (String f : List.of("addresses", "ccAddresses", "bccAddresses")) {
                if (edit.has(f) && !NotificationAreaValues.strings(edit, f).isEmpty()) {
                    throw SettingRefusal.invalid(f + " is for channel mail; this recipient goes to a Webhook.");
                }
            }
            List<String> aliases = v.webhooks().stream().map(NotificationSettingsView.WebhookOption::alias).toList();
            if (next.webhookAlias == null || !aliases.contains(next.webhookAlias)) {
                throw SettingRefusal.invalid("webhookAlias is the alias of an approved Webhook: one of " + aliases + ".");
            }
        }
    }

    private static Said effect(NotificationSettingsView v, NotificationSettings.Recipient before, Proposed next) {
        List<String> allowed = v.mail() == null ? List.of() : v.mail().allowedDomains();
        boolean renamed = before != null && !NotificationSettings.sameName(before.getName(), next.name);
        return Said.all(
                Said.of(next.mail() ? "effect.notificationRecipients.mail" : "effect.notificationRecipients.webhook"),
                next.mail() && !allowed.isEmpty() ? Said.of("effect.notificationRecipients.allowedDomains", "domains",
                        String.join(", ", allowed)) : null,
                renamed ? Said.of("effect.notificationRecipients.renamed", "name", before.getName()) : null,
                next.kinds != null && !next.kinds.isEmpty() ? Said.of("effect.notificationRecipients.issueAlerts")
                        : null);
    }

    private static CardValue channel(NotificationSettings.Recipient r) {
        return CardValue.code("channel", r.getChannel());
    }

    private static NotificationSettings.Recipient stored(NotificationSettingsView v, String id) {
        if (id == null || id.isBlank()) {
            throw SettingRefusal.missing("id is required: a recipient id from ReadQuFeed area " + NAME + ".");
        }
        return v.recipients().stream().filter(r -> id.equals(r.getId())).findFirst()
                .orElseThrow(() -> SettingRefusal.notFound("recipient", id));
    }

    private static List<String> mailTo(NotificationSettings.Recipient r) {
        return r.getAddresses() == null ? List.of() : r.getAddresses();
    }

    private static List<String> mailCc(NotificationSettings.Recipient r) {
        return r.ccTargets();
    }

    private static List<String> mailBcc(NotificationSettings.Recipient r) {
        return r.bccTargets();
    }

    private static List<String> kindsOf(NotificationSettings.Recipient r) {
        return r.getIssueAlert() == null || r.getIssueAlert().getKinds() == null ? List.of() : r.getIssueAlert().getKinds();
    }

    private static Map<String, Object> row(NotificationSettings.Recipient r, NotificationSettingsView v) {
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("id", r.getId());
        out.put("name", r.getName());
        if (r.getDescription() != null) {
            out.put("description", r.getDescription());
        }
        out.put("channel", r.getChannel());
        if (WebhookChannel.ID.equals(r.getChannel())) {
            out.put("webhookAlias", r.getWebhookAlias());
        } else {
            out.put("addresses", mailTo(r));
            out.put("ccAddresses", mailCc(r));
            out.put("bccAddresses", mailBcc(r));
            out.put("files", r.isFiles());
        }
        out.put("issueAlertKinds", kindsOf(r));
        if (r.getIssueAlert() != null) {
            out.put("issueAlertSavedBy", r.getIssueAlert().getSavedBy());
        }
        out.put("conditions", r.getConditions() == null ? 0 : r.getConditions().size());
        List<String> outside = v.outsideDomains() == null ? null : v.outsideDomains().get(r.getId());
        if (outside != null) {
            out.put("outsideDomains", outside);
        }
        return out;
    }
}
