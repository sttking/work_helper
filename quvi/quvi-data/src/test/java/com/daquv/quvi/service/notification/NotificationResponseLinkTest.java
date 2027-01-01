package com.daquv.quvi.service.notification;

import com.daquv.quvi.config.PublicBaseUrl;
import com.daquv.quvi.service.atrest.DeploymentSecrets;
import com.daquv.quvi.service.mcp.server.oauth.McpOAuthSigningKey;
import org.junit.jupiter.api.Test;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Arrays;
import java.util.Base64;
import java.util.HashMap;
import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Purpose: invariant — 알림 응답 링크는 quvi-data 가 서명한 그대로, 기한 안에서만 그 알림의 근거 표 하나를 가리킨다.
 *
 * <p>잠그는 주장:
 * <ul>
 *   <li>낸 링크는 그 Universe·근거 표·알림에 실린 행 수·받는 곳·부른 사람·낸 Trigger 를 그대로 돌려준다.</li>
 *   <li>행 수를 싣기 전에 낸 링크도 열리고, 그 행 수는 비어 있다.</li>
 *   <li>한 글자라도 고친 링크, 다른 키로 서명한 링크, 기한이 지난 링크는 열리지 않는다.</li>
 *   <li>링크는 이 배포의 공개 주소 아래 응답 화면을 가리킨다.</li>
 *   <li>재기동 전에 낸 링크는 재기동 뒤에도 열린다 — at-rest 키가 있든 없든.</li>
 *   <li>at-rest 키가 있는 배포의 서명 키는 at-rest 키에서 용도를 붙여 바로 파생한 값이다 — 키 거처를 바꿔도 이미 나간 링크가
 *       열린다.</li>
 * </ul>
 *
 * <p>Incident: 2026-11-06 at-rest 키가 없는 배포에서 재기동하자 그 전에 보낸 메일의 [응답하기] 링크가 7일 전에 모두 닫혔다.
 *
 * Rule: VOC-A5
 */
class NotificationResponseLinkTest {

    private static final byte[] KEY = new byte[32];
    private static final Instant SENT = Instant.parse("2026-11-01T00:00:00Z");

    private static NotificationResponseLink at(Instant now, byte[] key) {
        return new NotificationResponseLink(key, Clock.fixed(now, ZoneOffset.UTC), new PublicBaseUrl("https://quvi.example/"));
    }

    private static String tokenOf(String url) {
        return url.substring(url.indexOf("?t=") + 3);
    }

    @Test
    void 낸_링크는_가리킨_근거_표를_그대로_돌려준다() {
        String url = at(SENT, KEY).url(7L, "wf-1", 2, 30, "생산팀", "operator", "trg-1");

        assertThat(url).startsWith("https://quvi.example" + NotificationResponseLink.PATH + "?t=");
        NotificationResponseLink.Claims claims = at(SENT.plusSeconds(60), KEY).verify(tokenOf(url)).orElseThrow();
        assertThat(claims.universeId()).isEqualTo(7L);
        assertThat(claims.workflowId()).isEqualTo("wf-1");
        assertThat(claims.index()).isEqualTo(2);
        assertThat(claims.rows()).isEqualTo(30);
        assertThat(claims.recipient()).isEqualTo("생산팀");
        assertThat(claims.caller()).isEqualTo("operator");
        assertThat(claims.triggerId()).isEqualTo("trg-1");
        assertThat(claims.sentAt()).isEqualTo(SENT.getEpochSecond());
    }

    @Test
    void 행_수를_싣기_전에_낸_링크도_열린다() throws Exception {
        String payload = Base64.getUrlEncoder().withoutPadding().encodeToString(("{\"universeId\":7,\"workflowId\":\"wf-1\","
                + "\"index\":2,\"recipient\":\"생산팀\",\"caller\":\"operator\",\"triggerId\":null,\"sentAt\":"
                + SENT.getEpochSecond() + ",\"expiresAt\":" + SENT.plus(NotificationResponseLink.TTL).getEpochSecond() + "}")
                .getBytes(StandardCharsets.UTF_8));
        Mac mac = Mac.getInstance("HmacSHA256");
        mac.init(new SecretKeySpec(KEY, "HmacSHA256"));
        String token = payload + "." + Base64.getUrlEncoder().withoutPadding()
                .encodeToString(mac.doFinal(payload.getBytes(StandardCharsets.US_ASCII)));

        NotificationResponseLink.Claims claims = at(SENT, KEY).verify(token).orElseThrow();
        assertThat(claims.workflowId()).isEqualTo("wf-1");
        assertThat(claims.rows()).isNull();
    }

    @Test
    void 고친_링크와_다른_키의_링크는_열리지_않는다() {
        String token = tokenOf(at(SENT, KEY).url(7L, "wf-1", 2, 30, "생산팀", "operator", "trg-1"));
        char last = token.charAt(token.length() - 1);
        String tampered = token.substring(0, token.length() - 1) + (last == 'A' ? 'B' : 'A');
        byte[] otherKey = Arrays.copyOf(KEY, KEY.length);
        otherKey[0] = 1;

        assertThat(at(SENT, KEY).verify(tampered)).isEmpty();
        assertThat(at(SENT, otherKey).verify(token)).isEmpty();
        assertThat(at(SENT, KEY).verify(null)).isEmpty();
        assertThat(at(SENT, KEY).verify("no-dot")).isEmpty();
    }

    @Test
    void 기한이_지난_링크는_열리지_않는다() {
        String token = tokenOf(at(SENT, KEY).url(7L, "wf-1", 2, 30, "생산팀", "operator", "trg-1"));

        assertThat(at(SENT.plus(NotificationResponseLink.TTL).minusSeconds(1), KEY).verify(token)).isPresent();
        assertThat(at(SENT.plus(NotificationResponseLink.TTL), KEY).verify(token)).isEmpty();
    }

    @Test
    void at_rest_키가_없어도_재기동_전에_낸_링크가_열린다() {
        DeploymentSecrets store = inMemoryStore();
        String token = tokenOf(booted(null, store).url(7L, "wf-1", 2, 30, "생산팀", "operator", "trg-1"));

        assertThat(booted(null, store).verify(token)).isPresent();
    }

    @Test
    void at_rest_키가_있으면_재기동_전에_낸_링크가_열린다() {
        String atRestKey = Base64.getEncoder().encodeToString(new byte[32]);
        String token = tokenOf(booted(atRestKey, null).url(7L, "wf-1", 2, 30, "생산팀", "operator", "trg-1"));

        assertThat(booted(atRestKey, null).verify(token)).isPresent();
    }

    @Test
    void at_rest_키가_있으면_서명_키는_at_rest_키에서_바로_파생한다() throws Exception {
        byte[] raw = new byte[32];
        raw[0] = 9;
        String atRestKey = Base64.getEncoder().encodeToString(raw);
        Mac mac = Mac.getInstance("HmacSHA256");
        mac.init(new SecretKeySpec(raw, "HmacSHA256"));
        byte[] direct = mac.doFinal("quvi-notification-response-link-v1".getBytes(StandardCharsets.UTF_8));
        // 검증하는 쪽은 실제 시계다 — 고정 시각으로 내면 TTL 이 지난 날부터 깨진다.
        String token = tokenOf(at(Instant.now(), direct).url(7L, "wf-1", 2, 30, "생산팀", "operator", "trg-1"));

        assertThat(new NotificationResponseLink(atRestKey, new PublicBaseUrl("https://quvi.example/"), new McpOAuthSigningKey(atRestKey, null))
                .verify(token)).isPresent();
    }

    // 기동 한 번 — bean 을 새로 만드는 것과 같다. DB(text_store)만 기동을 넘어 남는다.
    private static NotificationResponseLink booted(String atRestKey, DeploymentSecrets store) {
        return new NotificationResponseLink(atRestKey, new PublicBaseUrl("https://quvi.example/"), new McpOAuthSigningKey(atRestKey, store));
    }

    private static DeploymentSecrets inMemoryStore() {
        Map<DeploymentSecrets.Name, String> rows = new HashMap<>();
        DeploymentSecrets store = mock(DeploymentSecrets.class);
        when(store.find(any(DeploymentSecrets.Name.class)))
                .thenAnswer(i -> Optional.ofNullable(rows.get(i.<DeploymentSecrets.Name>getArgument(0))));
        when(store.insertIfAbsent(any(DeploymentSecrets.Name.class), anyString()))
                .thenAnswer(i -> {
                    String mine = i.getArgument(1);
                    String kept = rows.putIfAbsent(i.getArgument(0), mine);
                    return kept == null ? mine : kept;
                });
        return store;
    }
}
