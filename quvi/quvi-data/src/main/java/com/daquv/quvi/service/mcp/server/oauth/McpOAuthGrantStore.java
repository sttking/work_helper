package com.daquv.quvi.service.mcp.server.oauth;

import com.daquv.quvi.entity.McpOAuthGrant;
import com.daquv.quvi.entity.TextStoreEntityType;
import com.daquv.quvi.repository.McpOAuthGrantRepository;
import com.daquv.quvi.repository.OAuthCodeUseRepository;
import com.daquv.quvi.service.TextStoreService;
import com.daquv.quvi.util.JsonMappers;
import com.daquv.quvi.service.user.UserDeletionParticipant;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * MCP client 에 내준 권한(사람 × client) — refresh token 회전과 회수의 기준이다.
 *
 * <p>권한이 살아 있는지와 지금 refresh id 는 {@code quvi_mcp_oauth_grant} 의 한 행이 진다 — 같은 refresh 가 함께 와도 그 행의
 * 조건부 갱신 한 문장이 이긴 쪽 하나를 가른다. 만든 뒤 바뀌지 않는 본문(client id·권한 속성 …)은 한 칸을 넘을 수 있어
 * text_store 에 둔다. 행이 없으면 본문이 남아 있어도 거둔 권한이다(옛 배포가 남긴 본문만 처음 읽을 때 행을 세운다).
 *
 * <p>쓰인 authorization code 와 답한 MCP {@code requestState} 의 기록도 여기서 같은 곳(DB, {@code quvi_oauth_code_use})에
 * 둔다 — 한 번만 쓰이는 것이 instance 마다 따로 지켜지면 안 되어서다.
 *
 * <p>access token 은 매 MCP 호출에 실려 오므로 권한이 살아 있는지를 매번 DB 에서 읽지 않는다 — {@link #CACHE_MS} 동안은
 * 앞서 읽은 것을 쓴다. 그래서 회수가 access token 에 닿기까지 그만큼 걸린다. refresh 는 늘 DB 를 읽는다.
 */
@Slf4j
@Component
public class McpOAuthGrantStore implements UserDeletionParticipant {

    static final long CACHE_MS = 30_000;
    private static final String FIELD = "grant";
    // 기록을 code 만료보다 이만큼 늦게 거둔다 — code 자체의 만료는 인스턴스마다 제 시계로 판정하므로, 시계가 늦은 인스턴스가 아직
    // 서 있다고 보는 code 의 기록을 먼저 지우면 그 code 가 한 번 더 쓰인다.
    private static final long CODE_SWEEP_GRACE_SECONDS = 600;
    // requestState 의 표식은 code 의 jti 와 같은 칸에 적는다 — 둘이 겹치지 않게 앞에 붙인다
    private static final String REQUEST_STATE_PREFIX = "rs:";
    /** URL 방식으로 연 카드의 결과 표식 — 소진 표식과 같은 칸에 따로 적어 재시도가 페이지의 결과를 읽는다. */
    public static final String MARK_APPLIED = "rsa:";
    public static final String MARK_CANCELLED = "rsc:";
    /** 페이지에서 정하기 전에 카드를 띄운 쪽에서 닫혔다 — 페이지가 "이미 답했다"고 말하지 않게 한다. */
    public static final String MARK_CLOSED = "rsx:";

    /**
     * {@code refreshJti} 는 지금 유효한 refresh token 하나의 id 다 — 그 앞의 것이 다시 오면 탈취로 보고 권한을 거둔다.
     * {@code createdAt} 은 교환한 때가 아니라 사람이 동의한 때(epoch 초)다.
     * {@code attributes} 는 동의할 때의 권한 속성이다 — 그 뒤 IdP 쪽 속성이 바뀌어도 다시 동의하기 전까지 그대로다.
     */
    public record Grant(String grantId, String userId, String clientId, String clientName, String resource,
                        String attributes, long createdAt, String refreshJti) {

        Grant withRefreshJti(String refreshJti) {
            return new Grant(grantId, userId, clientId, clientName, resource, attributes, createdAt, refreshJti);
        }
    }

    private record Cached(Grant grant, long readAt) {
    }

    private final TextStoreService textStore;
    private final McpOAuthGrantRepository rows;
    private final OAuthCodeUseRepository codeUses;
    private final Clock clock;
    private final Map<String, Cached> cache = new ConcurrentHashMap<>();

    @Autowired
    public McpOAuthGrantStore(TextStoreService textStore, McpOAuthGrantRepository rows,
                              OAuthCodeUseRepository codeUses) {
        this(textStore, rows, codeUses, Clock.systemUTC());
    }

    McpOAuthGrantStore(TextStoreService textStore, McpOAuthGrantRepository rows, OAuthCodeUseRepository codeUses,
                       Clock clock) {
        this.textStore = textStore;
        this.rows = rows;
        this.codeUses = codeUses;
        this.clock = clock;
    }

    @Transactional
    public Grant create(String userId, String clientId, String clientName, String resource, String attributes,
                        long approvedAt) {
        Grant grant = new Grant(UUID.randomUUID().toString(), userId, clientId, clientName, resource, attributes,
                approvedAt, UUID.randomUUID().toString());
        writeBody(grant);
        rows.save(McpOAuthGrant.builder().grantId(grant.grantId()).userId(userId).refreshJti(grant.refreshJti())
                .build());
        return grant;
    }

    /** 살아 있는 권한 — access token 검증용이라 {@link #CACHE_MS} 동안 앞서 읽은 것을 쓴다. */
    public Optional<Grant> findCached(String userId, String grantId) {
        String key = entityId(userId, grantId);
        Cached cached = cache.get(key);
        long now = clock.millis();
        if (cached != null && now - cached.readAt() < CACHE_MS) {
            return Optional.ofNullable(cached.grant());
        }
        Grant fresh = read(userId, grantId).orElse(null);
        cache.put(key, new Cached(fresh, now));
        return Optional.ofNullable(fresh);
    }

    /**
     * refresh token 을 돌린다. 내민 refresh 가 지금 것이면 새 id 를 매겨 돌려주고, 아니면(이미 쓰인 옛 것이면) 권한을 거둔다 —
     * 옛 refresh 가 다시 온다는 것은 둘 중 하나가 훔친 것이라는 뜻이고 어느 쪽인지 모르므로 둘 다 끊는다.
     */
    public Optional<Grant> rotate(String userId, String grantId, String presentedJti) {
        Grant grant = read(userId, grantId).orElse(null);
        if (grant == null) {
            return Optional.empty();
        }
        String next = UUID.randomUUID().toString();
        // 지금 id 를 조건으로 건 갱신이라, 같은 refresh 가 instance 여럿에 함께 와도 1 을 받는 쪽은 하나다 — 나머지는 이미 쓰인
        // refresh 를 낸 것과 같다. 읽은 값과 견주어 쓰면 둘 다 지금 것으로 보고 새 token 을 받아 탈취가 드러나지 않는다.
        if (rows.rotate(grantId, userId, presentedJti, next) == 0) {
            log.warn("MCP OAuth: 이미 쓰인 refresh token 이 다시 왔다 — 권한을 거둔다 (userId={}, clientId={})",
                    userId, grant.clientId());
            revoke(userId, grantId);
            return Optional.empty();
        }
        cache.remove(entityId(userId, grantId));
        return Optional.of(grant.withRefreshJti(next));
    }

    /**
     * authorization code 를 쓴 것으로 적는다 — 처음이면 true, 이미 적혀 있으면 false. 적는 자리가 DB 라 instance 가 여럿이어도
     * 같은 code 는 한 번만 true 를 받는다.
     *
     * @param exp code 의 만료 시각(epoch 초) — 이 뒤에는 code 자체가 서지 않으므로 기록도 거둔다
     */
    public boolean claimCode(String jti, long exp, long now) {
        forgetExpiredCodes(now);
        try {
            codeUses.insert(jti, Math.max(0, exp - now));
            return true;
        } catch (DataIntegrityViolationException e) {
            // 기본키 충돌과 그 밖의 무결성 실패를 가른다 — 뒤의 것을 "이미 쓰였다"로 돌리면 정상 code 가 거절된다.
            if (codeUses.existsById(jti)) {
                return false;
            }
            throw e;
        }
    }

    /** MCP {@code requestState} 를 답한 것으로 적는다 — {@link #claimCode} 와 같다. {@code exp} 는 state 의 만료(epoch 초). */
    public boolean claimRequestState(String use, long exp, long now) {
        return claimCode(REQUEST_STATE_PREFIX + use, exp, now);
    }

    /** 이 {@code requestState} 가 이미 소진됐는가. */
    public boolean requestStateClaimed(String use) {
        return codeUses.existsById(REQUEST_STATE_PREFIX + use);
    }

    /** 소진한 {@code requestState} 에 결과 표식({@link #MARK_APPLIED}·{@link #MARK_CANCELLED}·{@link #MARK_CLOSED})을 적는다. */
    public void markRequestState(String use, String mark, long exp, long now) {
        claimCode(mark + use, exp, now);
    }

    public boolean requestStateMarked(String use, String mark) {
        return codeUses.existsById(mark + use);
    }

    /** {@link #claimRequestState} 를 거둔다 — 답이 아무것도 쓰지 않고 거절됐을 때만 부른다. */
    public void releaseRequestState(String use, RuntimeException cause) {
        releaseCode(REQUEST_STATE_PREFIX + use, cause);
    }

    /**
     * {@link #claimCode} 를 거둔다 — 소진한 뒤 권한 저장이 실패했을 때만 부른다. 거두기마저 실패하면 {@code cause} 에 덧붙이고
     * 던지지 않는다(그 code 는 소진된 채 남는다).
     */
    public void releaseCode(String jti, RuntimeException cause) {
        try {
            codeUses.deleteOne(jti);
        } catch (RuntimeException e) {
            cause.addSuppressed(e);
        }
    }

    private void forgetExpiredCodes(long now) {
        try {
            codeUses.deleteExpiredBefore(CODE_SWEEP_GRACE_SECONDS);
        } catch (RuntimeException e) {
            // 치우기는 다음 선점이 다시 한다 — 지금 code 를 쓰는 길을 막지 않는다.
            log.warn("MCP OAuth: 만료된 code 기록을 치우지 못했다: {}", e.toString());
        }
    }

    // 본문을 행보다 먼저 지운다 — rotate 가 자기호출로 부르면 트랜잭션이 하나가 아니어서, 행만 먼저 사라진 틈에 다른 instance 가
    // 옛 본문의 refresh id 로 행을 다시 세운다(adoptOldBody). 본문이 없으면 행이 남아도 권한은 서지 않는다.
    @Transactional
    public void revoke(String userId, String grantId) {
        String key = entityId(userId, grantId);
        textStore.deleteByEntity(TextStoreEntityType.MCP_OAUTH_GRANT, key);
        rows.deleteOne(grantId, userId);
        cache.remove(key);
    }

    /** 사람을 지울 때 — 그 사람의 권한 전부. */
    @Transactional
    public void revokeAllFor(String userId) {
        textStore.deleteByEntityIds(TextStoreEntityType.MCP_OAUTH_GRANT, grantKeysOf(userId));
        // user_id 비교도 collation 에 따라 대소문자를 가리지 않는다 — 받은 행 가운데 정확히 이 사람의 것만 지운다.
        rows.findByUserId(userId).stream()
                .filter(row -> row.getUserId().equals(userId))
                .forEach(row -> rows.deleteOne(row.getGrantId(), userId));
        cache.keySet().removeIf(k -> isGrantKeyOf(k, userId));
    }

    // 그 사람이 MCP client 에 내준 권한 — 같은 id 의 새 계정이 남의 client 를 물려받지 않게.
    @Override
    public void purgeForUserDeletion(String userId) {
        revokeAllFor(userId);
    }

    public List<Grant> listFor(String userId) {
        return grantKeysOf(userId).stream()
                .map(id -> read(userId, id.substring(userId.length() + 1)).orElse(null))
                .filter(g -> g != null)
                .toList();
    }

    // 접두 조회는 DB collation 에 따라 대소문자를 가리지 않는다 — kim_a 를 지우면 KIM_A 의 권한까지 지워졌다.
    // 받은 것 가운데 정확히 이 사람의 것만 남긴다.
    private List<String> grantKeysOf(String userId) {
        return textStore.listEntityIdsByPrefix(TextStoreEntityType.MCP_OAUTH_GRANT, userId + ":").stream()
                .filter(id -> isGrantKeyOf(id, userId))
                .toList();
    }

    // 사람 id 에는 ':' 가 들어갈 수 있어 접두만으로는 kim 과 kim:x 의 권한(kim:x:<grantId>)을 가르지 못한다. grantId 는 UUID 라
    // ':' 가 없으므로, 접두 뒤에 ':' 가 남지 않는 키만 이 사람의 것이다.
    private static boolean isGrantKeyOf(String key, String userId) {
        String prefix = userId + ":";
        return key.startsWith(prefix) && key.indexOf(':', prefix.length()) < 0;
    }

    // 행을 본문보다 먼저 읽는다 — 거둘 때 본문이 먼저 지워지므로, 읽는 사이 거둔 권한은 본문이 없어 바로 없다고 본다.
    private Optional<Grant> read(String userId, String grantId) {
        Optional<String> refreshJti = rows.findRefreshJti(grantId, userId);
        Grant body = readBody(userId, grantId);
        if (body == null) {
            return Optional.empty();
        }
        if (refreshJti.isEmpty()) {
            refreshJti = adoptOldBody(body);
        }
        return refreshJti.map(body::withRefreshJti);
    }

    // quvi_mcp_oauth_grant 가 생기기 전의 권한은 행 없이 본문에 refresh id 를 품고 있다 — 처음 읽을 때 그 id 로 행을 세운다.
    // 기동 변환이 아니라 읽을 때 세우는 것은, 변환이 끝나기 전에 온 access·refresh 가 권한이 없다고 보아 client 를 끊지 않게
    // 하려서다. 지금 쓰는 본문에는 refresh id 가 없으므로 행을 잃은 권한은 여기서 되살아나지 않는다.
    private Optional<String> adoptOldBody(Grant body) {
        if (body.refreshJti() == null) {
            return Optional.empty();
        }
        try {
            // 본문을 읽은 뒤 다른 instance 가 먼저 세운 행을 돌리고 탈취로 거뒀으면(행과 본문이 함께 지워져 세우기가 이겼다) 이 행은
            // 옛 refresh 로 권한을 되살린다 — 본문이 아직 있는지 같은 트랜잭션에서 다시 보고 없으면 무른다. 세워 보인 뒤에
            // 지우면 그 사이 옛 refresh 를 낸 쪽이 그 행을 돌려 새 token 이 둘 나간다. 본문은 되쓰지 않으므로 한 번 지워진
            // 본문은 다시 생기지 않는다.
            boolean stands = rows.insertIf(body.grantId(), body.userId(), body.refreshJti(),
                    () -> readBody(body.userId(), body.grantId()) != null);
            return stands ? Optional.of(body.refreshJti()) : Optional.empty();
        } catch (DataIntegrityViolationException raced) {
            // 다른 instance 가 먼저 세웠다 — 그 행이 지금 것이다. 행이 없으면 그 사이 회전한 쪽이 탈취로 거둔 것이고(행과 본문이
            // 함께 지워진다), 행이 없는데 본문이 남았으면 키 충돌이 아닌 무결성 실패다.
            Optional<String> winner = rows.findCommittedRefreshJti(body.grantId(), body.userId());
            if (winner.isEmpty() && readBody(body.userId(), body.grantId()) != null) {
                throw raced;
            }
            return winner;
        }
    }

    private Grant readBody(String userId, String grantId) {
        String json = textStore.read(TextStoreEntityType.MCP_OAUTH_GRANT, entityId(userId, grantId), FIELD);
        if (json == null || json.isBlank()) {
            return null;
        }
        try {
            return JsonMappers.DEFAULT.readValue(json, Grant.class);
        } catch (Exception e) {
            log.warn("MCP OAuth: 권한 본문을 읽지 못했다 (userId={}, grantId={}): {}", userId, grantId, e.toString());
            return null;
        }
    }

    // 본문에는 refresh id 를 적지 않는다 — 지금 id 는 행만 진다. 본문에 남으면 행을 잃은 뒤 adoptOldBody 가 그 id 로 되살린다.
    private void writeBody(Grant grant) {
        try {
            String key = entityId(grant.userId(), grant.grantId());
            textStore.write(TextStoreEntityType.MCP_OAUTH_GRANT, key, FIELD,
                    JsonMappers.DEFAULT.writeValueAsString(grant.withRefreshJti(null)));
            cache.remove(key);
        } catch (Exception e) {
            throw new IllegalStateException("MCP OAuth 권한을 저장하지 못했다", e);
        }
    }

    private static String entityId(String userId, String grantId) {
        return userId + ":" + grantId;
    }
}
