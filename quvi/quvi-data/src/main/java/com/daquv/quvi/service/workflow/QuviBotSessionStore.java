package com.daquv.quvi.service.workflow;

import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

import org.springframework.stereotype.Service;

import com.daquv.quvi.dto.setting.Setting;
import com.daquv.quvi.entity.QuviBotSessionState;
import com.daquv.quvi.entity.TextStoreEntityType;
import com.daquv.quvi.service.SettingService;
import com.daquv.quvi.service.TextStoreService;
import com.fasterxml.jackson.databind.ObjectMapper;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

/**
 * 저장된 agent session 의 Branch 포인터와, 계정을 지울 때 그 사람의 session 을 거두는 길.
 * 본문은 text_store 의 {@code QUVIBOT_SESSION}·{@code QUVIBOT_SESSION_INDEX} 에, 짧은 값은 {@link QuviBotSessionStateStore} 의 행에 있다.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class QuviBotSessionStore {

    private static final String F_INDEX = "index";

    /** session 행이 담는 mode 이름. 저장된 행이 이 값으로 걸러지므로 바꾸지 않는다. */
    public static final String MODE_QUVIBOT = "QUVI_BOT";

    private final TextStoreService textStoreService;
    private final SettingService settingService;
    private final ObjectMapper objectMapper;
    private final QuviBotSessionStateStore states;

    /** 저장된 session 목록의 한 항목 — 목록 JSON 을 읽어 그 사람의 session 을 거두는 데만 쓴다. */
    public record SessionMeta(String sessionId, String mode, String title,
                              long createdAt, long updatedAt, String preview, String conversationTriggerId) {
    }

    record SessionIndex(List<SessionMeta> sessions) {
        SessionMeta find(String sessionId) {
            for (SessionMeta s : sessions) {
                if (s.sessionId().equals(sessionId)) {
                    return s;
                }
            }
            return null;
        }
    }

    /** sessionId 가 (userId, 서 있는 Universe) 카탈로그에 존재하면 그 행, 없으면 null. */
    public SessionMeta find(String userId, String sessionId) {
        String key = scopeKey(userId);
        if (key == null || sessionId == null) {
            return null;
        }
        try {
            return readIndex(key).find(sessionId);
        } catch (Exception e) {
            log.warn("agent session 조회 실패: userId={}, {}", userId, e.toString());
            return null;
        }
    }

    /** {@code sessionId} 가 튜닝 중인 active branch(versionId) 영속. */
    public void saveBranch(String sessionId, Long versionId) {
        if (sessionId == null || versionId == null) {
            return;
        }
        try {
            states.edit(sessionId, row -> row.setVersionId(versionId));
        } catch (Exception e) {
            log.warn("agent session branch 영속 실패 (무시): sessionId={}, {}", sessionId, e.toString());
        }
    }

    /** {@code sessionId} 의 영속 active branch(versionId) 복원. 없으면 null. */
    public Long loadBranch(String sessionId) {
        if (sessionId == null) {
            return null;
        }
        try {
            return states.find(sessionId).map(QuviBotSessionState::getVersionId).orElse(null);
        } catch (Exception e) {
            log.warn("agent session branch 복원 실패 (main fallback): sessionId={}, {}", sessionId, e.toString());
            return null;
        }
    }

    /** {@link #loadBranch} 의 여러 session 판 — 한 번에 읽는다. 저장이 없거나 읽지 못한 session 은 map 에 없다(= main). */
    public Map<String, Long> loadBranches(Collection<String> sessionIds) {
        List<String> ids = sessionIds == null ? List.of()
                : sessionIds.stream().filter(Objects::nonNull).distinct().toList();
        if (ids.isEmpty()) {
            return Map.of();
        }
        Map<String, QuviBotSessionState> rows;
        try {
            rows = states.findAll(ids);
        } catch (Exception e) {
            log.warn("agent session branch 일괄 복원 실패 (main fallback): {} sessions, {}", ids.size(), e.toString());
            return Map.of();
        }
        Map<String, Long> out = new HashMap<>();
        rows.forEach((sessionId, row) -> {
            if (row.getVersionId() != null) {
                out.put(sessionId, row.getVersionId());
            }
        });
        return out;
    }

    /** {@code sessionId} 의 영속 active branch 포인터 해제(main 선택/stale 정리). */
    public void clearBranch(String sessionId) {
        if (sessionId == null) {
            return;
        }
        try {
            // 행이 없으면 비울 것도 없다 — 비우려고 빈 행을 세우지 않는다.
            if (states.find(sessionId).isPresent()) {
                states.edit(sessionId, row -> row.setVersionId(null));
            }
        } catch (Exception e) {
            log.warn("agent session branch 삭제 실패 (무시): sessionId={}, {}", sessionId, e.toString());
        }
    }

    /**
     * 계정 삭제용 — 그 사람의 대화를 <b>서 있었던 모든 Universe 에서</b> 지운다: 목록, 각 session 본문, Branch 포인터.
     * 같은 id 의 새 계정이 최근 대화로 이어 쓰지 못하게 하는 것이다. 호출 시점의 Universe 가 아니라 목록 키 전체를 훑는 이유는
     * 옮겨 간 사람의 옛 Universe 목록이 남아 있기 때문이다.
     *
     * @return 지운 session id — 호출자가 디스크의 작업 공간 파일을 같은 session 으로 거둔다(이 store 는 파일을 모른다)
     */
    public List<String> purgeForUserDeletion(String userId) {
        List<String> removed = new ArrayList<>();
        if (userId == null || userId.isBlank()) {
            return removed;
        }
        // 접두 LIKE 는 id 속 '_'·'%' 를 와일드카드로 읽는다 — 전부 받아 여기서 가른다.
        for (String key : textStoreService.listEntityIdsByPrefix(TextStoreEntityType.QUVIBOT_SESSION_INDEX, "")) {
            if (!isKeyOf(key, userId, "")) {
                continue;
            }
            SessionIndex idx = readIndex(key);
            for (SessionMeta meta : idx.sessions()) {
                textStoreService.deleteByEntity(TextStoreEntityType.QUVIBOT_SESSION, meta.sessionId());
                removed.add(meta.sessionId());
            }
            states.forget(idx.sessions().stream().map(SessionMeta::sessionId).toList());
            textStoreService.deleteByEntity(TextStoreEntityType.QUVIBOT_SESSION_INDEX, key);
        }
        // 목록에 등재되지 않는 Branch 포인터 — 기동 보정이 아직 옮기지 못한 MCP·콘솔 agent 채널의 옛 칸.
        // 지금의 두 채널 포인터는 table 의 행이라 McpBranchPointerStore·QuviBotBranchPointerStore 가 지운다.
        List<String> pointers = textStoreService.listEntityIdsByPrefix(TextStoreEntityType.QUVIBOT_SESSION, "")
                .stream()
                .filter(key -> isKeyOf(key, userId, "mcp:") || isKeyOf(key, userId, "quvibot:"))
                .toList();
        textStoreService.deleteByEntityIds(TextStoreEntityType.QUVIBOT_SESSION, pointers);
        return removed;
    }

    /**
     * session 인덱스에 등재되지 않는 채널 포인터 키({@code mcp:<userId>:<universeId>}·{@code quvibot:<userId>:<universeId>})인가 —
     * 같은 text_store 를 쓰지만 session 이 아니다. 모양은 옛 배포가 남긴 칸의 키와 같아야 한다 — 두 채널의 기동 보정이 이것으로
     * 옮길 칸을 고른다.
     */
    public static boolean isChannelPointerKey(String sessionId) {
        if (sessionId == null) {
            return false;
        }
        for (String prefix : List.of("mcp:", "quvibot:")) {
            if (sessionId.startsWith(prefix)) {
                int last = sessionId.lastIndexOf(':');
                return last > prefix.length() && last < sessionId.length() - 1
                        && sessionId.substring(last + 1).chars().allMatch(Character::isDigit);
            }
        }
        return false;
    }

    /** {@code <prefix><userId>:<universeId>} 모양인가 — 다른 사람 id 가 이 id 로 시작하는 경우를 가려낸다. */
    private static boolean isKeyOf(String key, String userId, String prefix) {
        String head = prefix + userId + ":";
        if (!key.startsWith(head) || key.length() == head.length()) {
            return false;
        }
        return key.substring(head.length()).chars().allMatch(Character::isDigit);
    }

    private SessionIndex readIndex(String key) {
        try {
            String json = textStoreService.read(TextStoreEntityType.QUVIBOT_SESSION_INDEX, key, F_INDEX);
            if (json == null || json.isBlank()) {
                return new SessionIndex(new ArrayList<>());
            }
            SessionIndex parsed = objectMapper.readValue(json, SessionIndex.class);
            return new SessionIndex(new ArrayList<>(parsed.sessions() == null ? List.of() : parsed.sessions()));
        } catch (Exception e) {
            // 읽지 못한 것을 빈 인덱스로 돌려주면 계정 삭제가 본문을 하나도 지우지 못한 채 인덱스 행만 지워 어떤 길로도 찾을 수 없는
            // 대화를 남긴다. 던져서 삭제가 멈추게 한다.
            log.warn("agent session 인덱스를 읽지 못함: key={}, {}", key, e.getMessage());
            throw new IllegalStateException("agent session 인덱스를 읽지 못함: key=" + key, e);
        }
    }

    /** 목록 scope 식별자 — {@code userId + ":" + universeId}. 미설정이면 null. */
    private String scopeKey(String userId) {
        if (userId == null) {
            return null;
        }
        try {
            Setting setting = settingService.loadSetting(userId);
            if (setting == null || setting.getUniverseId() == null) {
                return null;
            }
            return userId + ":" + setting.getUniverseId();
        } catch (Exception e) {
            log.warn("agent session scope 해석 실패: userId={}, {}", userId, e.toString());
            return null;
        }
    }
}
