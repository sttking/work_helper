package com.daquv.quviagent.settings;

import java.time.Clock;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.daquv.quviagent.account.Account;

/**
 * 대화 화면 자리({@link ChatSurface})의 하한선 — Universe 마다 한 줄씩, 배포 설정 표의 {@code chatUi.<자리>.<Universe id>} 키다
 * (CW-I13). 고르지 않은 자리는 줄이 없고 그 자리의 기본값이다. 읽을 때마다 DB 에서 읽어 인스턴스가 여럿이어도 다음 요청부터 같다.
 *
 * <p>계약: 어느 Universe 에도 서지 않은 대화(id null·{@link #NO_UNIVERSE})는 {@link #NO_UNIVERSE} 의 줄을 본다 — 그 대화에도 운영자가
 * 하한선을 정할 길이 있어야 한다. 그림 첨부는 Universe 의 줄이 없을 때 배포 하나의 옛 설정({@code chatUi.imageAttachment})을 먼저 따른다 —
 * 운영자가 정한 값이 Universe 별 설정이 생겼다고 사라지지 않는다.
 */
@Service
public class ChatSurfaceFloors {

    /** Universe 를 고르지 않은 사람의 자리를 가리키는 id — 어느 Universe 도 이 id 를 갖지 않는다(배포 행의 id 와 같다). */
    public static final long NO_UNIVERSE = 0L;
    private static final String PREFIX = "chatUi.";
    static final String DEPLOYMENT_IMAGE_KEY = "chatUi.imageAttachment";

    private final DeploymentSettingRepository settings;

    ChatSurfaceFloors(DeploymentSettingRepository settings) {
        this.settings = settings;
    }

    /** 그 Universe 에서 이 자리의 하한선 — 줄이 없으면 기본값. */
    @Transactional(readOnly = true)
    public ChatUiFloor floor(Long universeId, ChatSurface surface) {
        return floors(universeId).get(surface);
    }

    @Transactional(readOnly = true)
    public Map<ChatSurface, ChatUiFloor> floors(Long universeId) {
        long universe = universeId == null ? NO_UNIVERSE : universeId;
        List<String> keys = new ArrayList<>();
        for (ChatSurface surface : ChatSurface.values()) {
            keys.add(key(universe, surface));
        }
        keys.add(DEPLOYMENT_IMAGE_KEY);
        Map<String, String> stored = new LinkedHashMap<>();
        settings.findBySettingKeyIn(keys).forEach(row -> stored.put(row.getSettingKey(), row.getSettingValue()));
        Map<ChatSurface, ChatUiFloor> out = new EnumMap<>(ChatSurface.class);
        for (ChatSurface surface : ChatSurface.values()) {
            ChatUiFloor fallback = surface == ChatSurface.IMAGE_ATTACHMENT
                    ? ChatUiFloor.stored(stored.get(DEPLOYMENT_IMAGE_KEY), surface.defaultFloor())
                    : surface.defaultFloor();
            String own = stored.get(key(universe, surface));
            out.put(surface, ChatUiFloor.stored(own, fallback));
        }
        return out;
    }

    /** 이 사람이 기본 Universe 에 선 것으로 본다 — 대화 밖에서 묻는 자리(작성란을 열기 전)가 쓴다. */
    public Map<ChatSurface, Boolean> admits(Account account) {
        return admits(account, null);
    }

    /**
     * 이 사람이 그 Universe 에 선 대화에서 서는 자리 — 얹힌 자리는 그 부모가 닫힌 사람에게 닫힌다. 하한선 판정은 한 곳,
     * {@link ChatUiFloor#admits}.
     *
     * @param universeId 대화가 선 Universe. {@link #NO_UNIVERSE} 는 어느 Universe 에도 서지 않은 대화이고, null 은 대화가 아직 없어
     *                   그 사람이 대화를 열 때 서는 기본 Universe 를 따른다
     */
    @Transactional(readOnly = true)
    public Map<ChatSurface, Boolean> admits(Account account, Long universeId) {
        Map<ChatSurface, ChatUiFloor> floors = floors(universeId == null ? account.universeId() : universeId);
        Map<ChatSurface, Boolean> open = new EnumMap<>(ChatSurface.class);
        for (ChatSurface surface : ChatSurface.values()) {
            open.put(surface, floors.get(surface).admits(account));
        }
        for (ChatSurface surface : ChatSurface.values()) {
            ChatSurface parent = ChatSurface.byKey(surface.requires());
            if (parent != null && !open.get(parent)) {
                open.put(surface, false);
            }
        }
        return open;
    }

    public boolean admits(Account account, Long universeId, ChatSurface surface) {
        return admits(account, universeId).get(surface);
    }

    /**
     * @throws SettingRejectedException 모르는 하한선 이름
     */
    @Transactional
    public ChatUiFloor change(String actor, Long universeId, ChatSurface surface, String floor) {
        ChatUiFloor next = ChatUiFloor.of(floor, null);
        if (next == null) {
            throw new SettingRejectedException("floor must be one of " + String.join(", ", ChatUiFloor.names()));
        }
        // 기본값으로 되돌려도 줄을 지우지 않고 적는다 — 그림 첨부는 줄이 없으면 배포 하나의 옛 설정이 대신 선다.
        write(key(universeId, surface), next, actor);
        return next;
    }

    /**
     * 첫 기동이 옛 값을 옮긴다 — 그 Universe 의 그 자리에 줄이 이미 있으면(사람이 정했거나 앞서 옮겼다) 쓰지 않는다.
     *
     * @return 썼으면 true
     */
    @Transactional
    boolean carry(String actor, long universeId, ChatSurface surface, ChatUiFloor floor) {
        String key = key(universeId, surface);
        if (!settings.findBySettingKeyIn(List.of(key)).isEmpty()) {
            return false;
        }
        write(key, floor, actor);
        return true;
    }

    private void write(String key, ChatUiFloor floor, String by) {
        LocalDateTime at = LocalDateTime.now(Clock.systemUTC());
        DeploymentSetting row = settings.findBySettingKeyIn(List.of(key)).stream().findFirst().orElse(null);
        if (row == null) {
            settings.save(DeploymentSetting.builder().settingKey(key).settingValue(floor.name()).updatedBy(by)
                    .updatedAt(at).build());
        } else {
            row.change(floor.name(), by, at);
            settings.save(row);
        }
    }

    static String key(long universeId, ChatSurface surface) {
        return PREFIX + surface.key() + "." + universeId;
    }
}
