package com.daquv.quvi.agent.tool.settings;

import com.daquv.quvi.agent.tool.dto.CardValue;
import com.daquv.quvi.agent.tool.dto.ConfirmRequiredData.Change;
import com.daquv.quvi.entity.ChatSurface;
import com.daquv.quvi.entity.ChatSurfaceFloor;
import com.daquv.quvi.i18n.Said;
import com.daquv.quvi.service.SettingService;
import com.daquv.quvi.util.JsonMappers;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * 고객 화면 자리마다 누구부터 보이는가 — Settings 화면 Chat UI 탭의 하한선. 저장은 그 화면처럼 Settings 의 저장에 자리 하나만 실어
 * 보낸다(키 단위 병합이라 다른 자리는 그대로다).
 */
@Component
public class ChatSurfaceFloorsSettingArea implements SettingArea {

    static final String FLOOR = "floor";

    private static final List<String> FLOORS = Arrays.stream(ChatSurfaceFloor.values()).map(Enum::name).toList();

    private final SettingService settingService;
    private final boolean enabled;

    public ChatSurfaceFloorsSettingArea(SettingService settingService,
                                        @Value("${quvi.chat.enabled:true}") boolean enabled) {
        this.settingService = settingService;
        this.enabled = enabled;
    }

    @Override
    public String name() {
        return "chatSurfaceFloors";
    }

    @Override
    public String summary() {
        return "Who sees each place of the chat screen in this Universe (its floor): below the floor the place does "
                + "not exist for a person. update with a place's key as id.";
    }

    @Override
    public String screen() {
        return "Settings screen (Chat UI tab)";
    }

    // Chat UI 탭은 chat 을 켠 배포에만 그려진다.
    @Override
    public boolean enabled() {
        return enabled;
    }

    @Override
    public Set<String> ops() {
        return Set.of(SettingEdit.UPDATE);
    }

    @Override
    public List<SettingField> fields() {
        return List.of(SettingField.of(FLOOR, "string").oneOf(FLOORS).note("Narrowest first: NONE = no one, "
                + "SYSTEM_ADMIN, UNIVERSE_ADMIN = Universe Admin or System Admin, ANY_ROLE = anyone holding a role, "
                + "EVERYONE = people without a role too. null = the place's defaultFloor"));
    }

    @Override
    public Object read(SettingScope scope) {
        Map<String, String> floors = floors(scope);
        List<Map<String, Object>> rows = new ArrayList<>();
        for (ChatSurface surface : ChatSurface.values()) {
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("id", surface.key());
            row.put("group", surface.group().key());
            row.put(FLOOR, floorOf(floors, surface).name());
            row.put("defaultFloor", surface.defaultFloor().name());
            row.put("requires", surface.requires());
            rows.add(row);
        }
        return rows;
    }

    @Override
    public SettingPlan plan(SettingScope scope, SettingEdit edit) {
        ChatSurface surface = surface(edit.id());
        ChatSurfaceFloor next = floor(edit, surface);
        ChatSurfaceFloor now = floorOf(floors(scope), surface);
        List<Change> changes = next == now ? List.of()
                : List.of(Change.of(FLOOR, CardValue.code(FLOOR, now), CardValue.code(FLOOR, next)));
        Said requires = surface.requires().isEmpty() ? null : Said.of("effect.chatSurfaceFloors.requires", "places",
                Said.list(surface.requires().stream().map(ChatSurfaceFloorsSettingArea::place).toList()));
        return SettingPlan.of(place(surface.key()), changes)
                .effect(Said.all(Said.of("effect.chatSurfaceFloors.update"), requires));
    }

    @Override
    public Object apply(SettingScope scope, SettingEdit edit, Map<String, String> secrets) {
        ChatSurface surface = surface(edit.id());
        ChatSurfaceFloor next = floor(edit, surface);
        ObjectNode patch = JsonMappers.DEFAULT.createObjectNode();
        patch.putObject(name()).put(surface.key(), next.name());
        settingService.updateSettingFields(scope.userId(), patch, scope.versionId());
        Map<String, Object> row = new LinkedHashMap<>();
        row.put("id", surface.key());
        row.put(FLOOR, floorOf(floors(scope), surface).name());
        return row;
    }

    private static Said place(String key) {
        return CardValue.code("chatSurface", key).said();
    }

    private Map<String, String> floors(SettingScope scope) {
        Map<String, String> floors = settingService.loadSettingForEditor(scope.userId(), scope.versionId())
                .getChatSurfaceFloors();
        return floors == null ? Map.of() : floors;
    }

    private static ChatSurfaceFloor floorOf(Map<String, String> floors, ChatSurface surface) {
        return ChatSurfaceFloor.of(floors.get(surface.key()), surface.defaultFloor());
    }

    private static ChatSurface surface(String id) {
        if (id == null || id.isBlank()) {
            throw SettingRefusal.missing("update takes a place's key as id — an id ReadResources returned for area "
                    + "chatSurfaceFloors. Nothing was changed.");
        }
        ChatSurface surface = ChatSurface.byKey(id.strip());
        if (surface == null) {
            throw SettingRefusal.notFound("place of the chat screen", id);
        }
        return surface;
    }

    private static ChatSurfaceFloor floor(SettingEdit edit, ChatSurface surface) {
        if (!edit.has(FLOOR)) {
            throw SettingRefusal.missing("update takes floor (null = the place's defaultFloor). Nothing was "
                    + "changed.");
        }
        String value = edit.text(FLOOR);
        if (value == null) {
            return surface.defaultFloor();
        }
        String name = value.strip().toUpperCase(Locale.ROOT);
        if (!FLOORS.contains(name)) {
            throw SettingRefusal.invalid("floor is one of " + FLOORS + " or null, not " + value
                    + ". Nothing was changed.");
        }
        return ChatSurfaceFloor.valueOf(name);
    }
}
