package com.daquv.quvi.agent.tool;

import com.daquv.quvi.service.tool.ToolResponse;
import com.daquv.quvi.agent.tool.dto.ResourcesVersionsArgs;
import com.daquv.quvi.agent.tool.settings.ResourcesVersionsSettingArea;
import com.daquv.quvi.agent.tool.settings.SettingAction;
import com.daquv.quvi.agent.tool.settings.SettingField;
import com.daquv.quvi.controller.CheckpointVersionController;
import com.daquv.quvi.dto.common.BaseResponse;
import com.daquv.quvi.service.checkpoint.VersionChain;
import com.daquv.quvi.service.checkpoint.VersionItemKind;
import org.springframework.http.ResponseEntity;

import java.time.Instant;
import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.util.Arrays;
import java.util.List;
import java.util.Map;

/**
 * ReadResources area resourcesVersions 의 view history — Resources Version 화면의 두 읽기(기록 목록, 한 시점의 모습)를 화면과 같은
 * 컨트롤러 요청으로 부르고 그 data 를 그대로 낸다. 다른 Universe 의 항목과 API Key·Pipeline 항목을 가리는 것은 그 요청 뒤의 service 다.
 */
public class ResourcesVersionsView implements SettingAreaPart {

    static final String HISTORY = "history";

    // 화면의 칩 — 이 사슬의 종류가 묶이는 이름. 모르는 이름을 빈 목록으로 돌려주지 않고 거절한다.
    static final List<String> GROUPS = Arrays.stream(VersionItemKind.values())
            .filter(k -> k.chain() == VersionChain.RESOURCES).map(VersionItemKind::group).distinct().toList();

    private static final int DEFAULT_SIZE = 50;

    private final CheckpointVersionController controller;

    public ResourcesVersionsView(CheckpointVersionController controller) {
        this.controller = controller;
    }

    @Override
    public String area() {
        return ResourcesVersionsSettingArea.NAME;
    }

    @Override
    public List<SettingAction> views() {
        return List.of(new SettingAction(HISTORY, "The whole Resources Version log as the Resources Version screen "
                + "lists it to this person, every area's items and the Universes' lifecycle together (another "
                + "Universe's items only to a System Admin or Access Admin, API Key and Pipeline items only to a System "
                + "Admin or Auditor). Without at: one page {total, page, size, sort, items}, each item {entry (id, at, "
                + "actor, kind, key, label, universeId, op, before, after, secrets: the secret fields that changed, "
                + "never their values, restoredFrom, note), number, group, restorable, notRestorable}; more remain "
                + "while (page + 1) * size < total. With at: {items}, every item's shape in its last entry up to then "
                + "(kind, group, key, label, state, unreadable, lastNumber, lastAt); a null state is an item deleted by "
                + "then, unless unreadable says that entry could not be read. One area's items alone, with a row's "
                + "entryId to restore, are that area's view history.",
                List.of(SettingField.of("group", "string").oneOf(GROUPS).note("only items of this group"),
                        SettingField.of("at", "string").note("an ISO-8601 instant such as 2026-11-30T09:00:00Z; "
                                + "alone, or with group"),
                        SettingField.of("text", "string").note("part of an item's name or key, or of the login id "
                                + "of who made the change"),
                        SettingField.of("actor", "string").note("part of the login id of who made the change"),
                        SettingField.of("from", "string").note("first day, YYYY-MM-DD"),
                        SettingField.of("to", "string").note("last day, YYYY-MM-DD, inclusive"),
                        SettingField.of("sort", "string").note("column,direction with column one of time, actor, "
                                + "kind, item; default time,desc"),
                        SettingField.of("page", "integer").note("zero-based, default 0"),
                        SettingField.of("size", "integer").note("entries per page, default " + DEFAULT_SIZE))));
    }

    @Override
    public String view(ToolState state, Long universeId, String view, Map<String, Object> filters,
                       Integer offset) {
        ResourcesVersionsArgs a = ReadToolResponse.bind(filters, ResourcesVersionsArgs.class);
        String group = ReadToolResponse.oneOf("group", blankToNull(a.group()), GROUPS);
        String at = blankToNull(a.at());
        if (at != null) {
            if (blankToNull(a.text()) != null || blankToNull(a.actor()) != null || blankToNull(a.from()) != null
                    || blankToNull(a.to()) != null || blankToNull(a.sort()) != null || a.page() != null
                    || a.size() != null) {
                throw new ReadToolResponse.Rejected(ToolResponse.INVALID_ARGUMENT, "at reads the shapes in force "
                        + "then and takes only group besides.");
            }
            Instant moment = instant(at);
            return ReadToolResponse.read(HISTORY, offset,
                    () -> Map.of("items", dataOf(controller.resourcesAt(moment, group))));
        }
        LocalDate from = date("from", a.from());
        LocalDate to = date("to", a.to());
        int page = a.page() == null ? 0 : a.page();
        int size = a.size() == null ? DEFAULT_SIZE : a.size();
        return ReadToolResponse.read(HISTORY, offset, () -> dataOf(controller.resources(group, blankToNull(a.text()),
                blankToNull(a.actor()), from, to, blankToNull(a.sort()), page, size)));
    }

    private static LocalDate date(String field, String value) {
        if (value == null || value.isBlank()) return null;
        try {
            return LocalDate.parse(value.strip());
        } catch (DateTimeParseException e) {
            throw new ReadToolResponse.Rejected(ToolResponse.INVALID_ARGUMENT,
                    field + " `" + value + "` is not a date like 2026-11-30");
        }
    }

    private static Instant instant(String value) {
        try {
            return Instant.parse(value);
        } catch (DateTimeParseException e) {
            throw new ReadToolResponse.Rejected(ToolResponse.INVALID_ARGUMENT,
                    "at `" + value + "` is not an instant like 2026-11-30T09:00:00Z");
        }
    }

    // 화면은 빈 칸을 주소에 싣지 않는다 — 빈 글을 거르기로 넘기면 아무것도 맞지 않는다.
    private static String blankToNull(String s) {
        return s == null || s.isBlank() ? null : s.strip();
    }

    private static <T> T dataOf(ResponseEntity<? extends BaseResponse<T>> response) {
        return response.getBody() == null ? null : response.getBody().getData();
    }
}
