package com.daquv.quvi.agent.tool.settings;

import com.daquv.quvi.agent.tool.dto.ConfirmRequiredData;
import com.daquv.quvi.config.security.AuthContext;
import com.daquv.quvi.config.security.QuviRole;
import com.daquv.quvi.dto.auth.UserResponseDto;
import com.daquv.quvi.entity.UiProbeMode;
import com.daquv.quvi.entity.Universe;
import com.daquv.quvi.i18n.Said;
import com.daquv.quvi.service.SettingService;
import com.daquv.quvi.service.universe.UniverseCrudService;
import com.daquv.quvi.service.universe.UniverseScopeGuard;
import com.daquv.quvi.service.universe.UniverseService;
import com.daquv.quvi.service.user.UserService;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.util.Collections;
import java.util.EnumSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 계정의 목록과 Universe 배정.
 *
 * <p>함정: 계정을 만들고 바꾸는 칸을 더하지 말 것 — 계정·역할의 주인은 quring 이다. 여기서 쓰는 것은 quvi-data 가 주인인 Universe 의
 * 배정뿐이다.
 */
@Component
@RequiredArgsConstructor
public class UsersSettingArea implements SettingArea {

    static final String UNIVERSE = "universeId";

    private static final Set<QuviRole> READERS = Collections.unmodifiableSet(
            EnumSet.of(QuviRole.UNIVERSE_ADMIN, QuviRole.SYSTEM_ADMIN, QuviRole.ACCESS_ADMIN));

    private final UserService userService;
    private final UniverseCrudService universeCrudService;
    private final UniverseService universeService;
    private final UniverseScopeGuard scopeGuard;
    private final SettingService settingService;

    @Override
    public String name() {
        return "users";
    }

    @Override
    public String summary() {
        return "Accounts (users: one row per account, id = userId; universes: where one can be assigned). update changes "
                + "the Universe an account stands in, and nothing else: accounts, their roles, expiry and revocation, "
                + "Custom Roles, IdP role mappings and Signup Codes are changed on the agent server, not here.";
    }

    @Override
    public String screen() {
        return "Users screen";
    }

    @Override
    public Set<QuviRole> readers() {
        return READERS;
    }

    @Override
    public Set<QuviRole> editors() {
        return READERS;
    }

    @Override
    public Set<String> ops() {
        return Set.of(SettingEdit.UPDATE);
    }

    @Override
    public List<SettingField> fields() {
        return List.of(SettingField.of(UNIVERSE, "integer").note("The Universe the account stands in, from universes. A "
                + "Universe Admin assigns only to its own Universe, and not someone standing in another."));
    }

    @Override
    public Object read(SettingScope scope) {
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("users", userService.listUsers().stream().map(UsersSettingArea::row).toList());
        out.put("universes", visibleUniverses().stream().map(u -> {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("universeId", u.getUniverseId());
            m.put("name", u.getName());
            return m;
        }).toList());
        return out;
    }

    @Override
    public SettingPlan plan(SettingScope scope, SettingEdit edit) {
        UserResponseDto user = stored(edit.id());
        Long universeId = universeIdOf(edit);
        if (visibleUniverses().stream().noneMatch(u -> u.getUniverseId().equals(universeId))) {
            throw SettingRefusal.invalid("No Universe " + universeId + " among universes of this area. Nothing "
                    + "was changed.");
        }
        List<ConfirmRequiredData.Change> changes = universeId.equals(user.getUniverseId()) ? List.of()
                : List.of(ConfirmRequiredData.Change.of(UNIVERSE,
                        universeLabel(user.getUniverseId(), user.getUniverseName()),
                        universeLabel(universeId, universeService.nameOf(universeId))));
        return SettingPlan.of(user.getUserId(), changes).effect(Said.of("effect.users.update"));
    }

    @Override
    public Object apply(SettingScope scope, SettingEdit edit, Map<String, String> secrets) {
        String userId = stored(edit.id()).getUserId();
        // 배정 경로가 부르는 사람의 역할과 대상의 자리를 다시 잰다(UniverseScopeGuard#requireAssigner).
        universeCrudService.assign(userId, universeIdOf(edit));
        return row(stored(userId));
    }

    private UserResponseDto stored(String userId) {
        if (userId == null || userId.isBlank()) {
            throw SettingRefusal.missing("id is required: a userId ReadResources returned for area users.");
        }
        // 화면의 목록과 같은 범위다 — Universe Admin 에게는 자기 Universe 의 사람만 보인다.
        return userService.listUsers().stream().filter(u -> u.getUserId().equals(userId.strip())).findFirst()
                .orElseThrow(() -> SettingRefusal.notFound("account", userId));
    }

    private List<Universe> visibleUniverses() {
        if (scopeGuard.isDeploymentWide()) {
            return universeService.listAll();
        }
        Long own = settingService.universeIdOf(AuthContext.getCurrentUserId());
        return own == null ? List.of() : universeService.listAll().stream()
                .filter(u -> own.equals(u.getUniverseId())).toList();
    }

    private static Long universeIdOf(SettingEdit edit) {
        Object v = edit.value(UNIVERSE);
        if (v instanceof Number n && n.doubleValue() == n.longValue()) {
            return n.longValue();
        }
        if (v instanceof String s) {
            try {
                return Long.valueOf(s.strip());
            } catch (NumberFormatException e) {
                // 아래에서 거절한다
            }
        }
        throw SettingRefusal.invalid("universeId is a Universe id from universes; an account cannot be left "
                + "without one here. Nothing was changed.");
    }

    private static Map<String, Object> row(UserResponseDto u) {
        Map<String, Object> row = new LinkedHashMap<>();
        row.put("id", u.getUserId());
        row.put("userNm", u.getUserNm());
        row.put(UNIVERSE, u.getUniverseId());
        row.put("universeName", u.getUniverseName());
        row.put("roles", u.getRoles().stream().map(g -> Map.of("role", g.role().name(), "source", g.source().name()))
                .toList());
        row.put("status", u.getStatus());
        row.put("expiresAt", u.getExpiresAt() == null ? null : u.getExpiresAt().toString());
        row.put("revokedAt", u.getRevokedAt() == null ? null : u.getRevokedAt().toString());
        row.put("issueReason", u.getIssueReason());
        row.put("linkEntry", Boolean.TRUE.equals(u.getLinkEntry()));
        row.put("uiProbe", UiProbeMode.stored(u.getUiProbe()).name());
        row.put("mustChangePassword", Boolean.TRUE.equals(u.getMustChangePassword()));
        return row;
    }

    private static String universeLabel(Long universeId, String name) {
        return universeId == null ? null : name == null ? "#" + universeId : name + " (#" + universeId + ")";
    }
}
