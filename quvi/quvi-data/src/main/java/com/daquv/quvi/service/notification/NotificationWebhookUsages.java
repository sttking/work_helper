package com.daquv.quvi.service.notification;

import com.daquv.quvi.entity.Universe;
import com.daquv.quvi.repository.UniverseRepository;
import com.daquv.quvi.service.mcp.webhook.WebhookUsageSource;
import com.daquv.quvi.service.notification.NotificationOutcome.Status;
import com.daquv.quvi.util.ProductZone;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;

/**
 * Webhook 상세의 [쓰는 곳] 에 그 Alias 를 통로로 고른 Notification 받는 곳을 낸다 — Universe 마다 한 줄. 이름은 받는 곳이 Universe
 * 안에서만 유일해서 Universe 이름을 붙인다.
 */
@Component
@RequiredArgsConstructor
public class NotificationWebhookUsages implements WebhookUsageSource {

    static final String SOURCE = "Notification";
    // 장부의 하루 경계와 같은 KST — 호스트 기본 시간대를 따르면 같은 최근 알림이 호스트마다 다른 시각으로 보인다.
    private static final ZoneId KST = ProductZone.ZONE;

    private final UniverseRepository universeRepository;
    private final NotificationSettingsStore store;
    private final NotificationLedger ledger;

    @Override
    public List<Usage> usagesOf(String alias) {
        List<Usage> out = new ArrayList<>();
        for (Universe universe : universeRepository.findAll()) {
            List<NotificationSettings.Recipient> using = store.load(universe.getUniverseId()).settings().getRecipients()
                    .stream().filter(r -> WebhookChannel.ID.equals(r.getChannel()) && alias.equals(r.getWebhookAlias()))
                    .toList();
            if (using.isEmpty()) continue;
            List<NotificationLedger.RecentEntry> recent = ledger.recent(universe.getUniverseId());
            for (NotificationSettings.Recipient r : using) {
                out.add(new Usage(SOURCE, universe.getName() + " · " + r.getName(), r.getUpdatedBy(), null,
                        lastSentAt(recent, r), null));
            }
        }
        return out;
    }

    // 최근 알림은 상한까지만 남으므로 오래전에 보낸 받는 곳은 비어 보인다. HTTP 상태는 최근 알림에 남지 않는다.
    private static LocalDateTime lastSentAt(List<NotificationLedger.RecentEntry> recent, NotificationSettings.Recipient r) {
        return recent.stream()
                .filter(e -> Status.SENT.name().equals(e.outcome()) && e.at() != null && sameRecipient(e, r))
                .findFirst()
                .map(e -> LocalDateTime.ofInstant(e.at(), KST))
                .orElse(null);
    }

    // 최근 알림의 이름은 그때 부른 글자 그대로라 이름을 바꾸면 갈라진다 — id 로 맞춘다. id 가 없는 옛 줄만 이름으로 맞춘다.
    private static boolean sameRecipient(NotificationLedger.RecentEntry e, NotificationSettings.Recipient r) {
        return e.recipientId() != null ? e.recipientId().equals(r.getId())
                : NotificationSettings.sameName(e.recipient(), r.getName());
    }
}
