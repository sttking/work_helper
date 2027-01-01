package com.daquv.quvi.agent.tool;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.BiFunction;
import java.util.function.Function;
import java.util.function.Supplier;

import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;

import com.daquv.quvi.service.tool.ToolResponse;
import com.daquv.quvi.agent.tool.dto.CardSpeech;
import com.daquv.quvi.agent.tool.dto.CardValue;
import com.daquv.quvi.agent.tool.dto.ConfirmRequiredData;
import com.daquv.quvi.agent.tool.dto.EditSettingAreasArgs;
import com.daquv.quvi.agent.tool.dto.ListFolderButtonArgs;
import com.daquv.quvi.agent.tool.settings.SettingBundle;
import com.daquv.quvi.agent.tool.settings.SettingAction;
import com.daquv.quvi.agent.tool.settings.SettingField;
import com.daquv.quvi.controller.ListFolderController;
import com.daquv.quvi.controller.McpEventController;
import com.daquv.quvi.controller.NotificationSettingsController;
import com.daquv.quvi.dto.common.BaseResponse;
import com.daquv.quvi.dto.listfolder.ListFolderRequest;
import com.daquv.quvi.dto.listfolder.ListFolders;
import com.daquv.quvi.dto.listfolder.ListFolders.Folder;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.i18n.Said;
import com.daquv.quvi.service.listfolder.FolderedList;
import com.daquv.quvi.service.listfolder.ListFolderService;

/**
 * 목록 화면의 폴더 — 설정 영역에 붙으면 그 쌍의 읽기의 view folders 와 카드의 폴더 버튼이고, 설정 화면이 아닌 목록(Document
 * Query·Code Mapping)은 그 화면에 닿는 도구의 view folders 와 폴더 op 다({@link #onTool}). 읽기와 쓰기 모두 목록 화면이
 * 부르는 폴더 문(컨트롤러)을 그대로 불러, 누가 읽고 고치는지는 그 문이 부른 사람(카드를 누른 사람)으로 다시 잰다. 폴더는 요청이 아니라
 * 누르면 곧 선다 — 항목은 아무것도 바뀌지 않는다.
 */
public class ListFolderPart implements SettingAreaPart {

    static final String VIEW = "folders";
    static final String CREATE = "createFolder";
    static final String RENAME = "renameFolder";
    static final String DELETE = "deleteFolder";
    static final String PLACE = "placeInFolder";
    static final List<String> OPS = List.of(CREATE, RENAME, DELETE, PLACE);
    // 카드 한 장이 넣는 항목 — 화면은 항목 하나씩 끌어 넣는다. 그 이상은 카드를 나눈다.
    static final int MAX_ITEMS = 200;
    private static final int SHOWN_ROWS = 20;

    /** 목록 화면이 부르는 폴더 문 — 각 호출이 그 문의 역할 판정을 부른 사람으로 잰다. */
    record Door(Supplier<ListFolders> view, Function<String, ListFolders> create,
                BiFunction<String, String, ListFolders> rename, Function<String, ListFolders> delete,
                BiFunction<String, String, ListFolders> assign) {
    }

    /** 카드가 실을 도구 인자 — 누르면 그 도구가 같은 op 로 다시 불린다. */
    @FunctionalInterface
    public interface CardArgs {
        /**
         * @param folderId 이름 바꾸기·지우기의 폴더. 넣기는 null 이고 넣을 폴더는 {@code values} 의 folderId 다
         * @param values   name, itemIds, folderId 가운데 그 op 가 받는 것만. 없으면 null
         */
        Object of(String op, String folderId, Map<String, Object> values);
    }

    private final String area;
    private final String screen;
    private final String items;
    private final Door door;
    private final String readFrom;
    private final CardArgs cardArgs;

    /**
     * @param items 넣을 수 있는 항목을 agent 에게 말하는 영어 — 무엇의 어느 id 인지
     */
    ListFolderPart(String area, String screen, String items, Door door) {
        this(area, SettingBundle.RESOURCES, screen, items, door);
    }

    private ListFolderPart(String area, SettingBundle bundle, String screen, String items, Door door) {
        this(area, screen, items, door, bundle.read().wire() + " area " + area + ", view " + VIEW,
                (op, folderId, values) -> new EditSettingAreasArgs(null, area, op, folderId, values, null));
    }

    private ListFolderPart(String area, String screen, String items, Door door, String readFrom, CardArgs cardArgs) {
        this.area = area;
        this.screen = screen;
        this.items = items;
        this.door = door;
        this.readFrom = readFrom;
        this.cardArgs = cardArgs;
    }

    /**
     * 공통 문을 쓰고 도구의 view·op 로 서는 목록 — 영역에 붙지 않아 {@link #area()} 는 null 이고, 도구가 {@link #read()} 와
     * {@link #press(ToolState, String, String, String, ListFolderButtonArgs, Boolean)} 를 부른다.
     *
     * @param readFrom 폴더 id 를 읽는 자리를 agent 에게 말하는 영어 — 그 도구의 view
     */
    public static ListFolderPart onTool(String screen, String items, String readFrom, FolderedList list,
                                        ListFolderController folders, CardArgs cardArgs) {
        return new ListFolderPart(null, screen, items, commonDoor(list, folders), readFrom, cardArgs);
    }

    /**
     * 도구의 폴더 카드가 실을 값 — 도구는 폴더 id 를 한 칸(folderId)으로 받는다: 이름 바꾸기·지우기는 그 폴더, 넣기는 넣을 폴더다.
     *
     * @param folderId {@link CardArgs#of} 의 것
     * @param values   {@link CardArgs#of} 의 것
     */
    @SuppressWarnings("unchecked")
    public static ListFolderButtonArgs toolArgs(String folderId, Map<String, Object> values) {
        Map<String, Object> v = values == null ? Map.of() : values;
        return new ListFolderButtonArgs((String) v.get("name"), (List<String>) v.get("itemIds"),
                folderId != null ? folderId : (String) v.get("folderId"));
    }

    /** 공통 문({@code /list-folders/{list}})을 쓰는 목록. */
    public static ListFolderPart ofList(String area, String screen, String items, FolderedList list,
                                        ListFolderController folders) {
        return new ListFolderPart(area, screen, items, commonDoor(list, folders));
    }

    /** 공통 문을 쓰는 목록이 Resources 밖의 쌍에 붙을 때 — 폴더를 읽는 자리를 그 쌍의 읽기로 말한다. */
    public static ListFolderPart ofList(String area, SettingBundle bundle, String screen, String items,
                                        FolderedList list, ListFolderController folders) {
        return new ListFolderPart(area, bundle, screen, items, commonDoor(list, folders));
    }

    private static Door commonDoor(FolderedList list, ListFolderController folders) {
        String path = list.path();
        return new Door(
                () -> dataOf(folders.view(path)),
                name -> dataOf(folders.create(path, new ListFolderRequest(name, null, null))),
                (folderId, name) -> dataOf(folders.rename(path, folderId, new ListFolderRequest(name, null, null))),
                folderId -> dataOf(folders.delete(path, folderId)),
                (itemId, folderId) -> dataOf(folders.assign(path, new ListFolderRequest(null, itemId, folderId))));
    }

    public static ListFolderPart ofEventConditions(String area, McpEventController events) {
        return new ListFolderPart(area, SettingBundle.QU_FEED, "MCP Events screen", "event conditions — id of a row of "
                + "ReadQuFeed area "
                + area, new Door(
                () -> dataOf(events.folders()),
                name -> dataOf(events.createFolder(new ListFolderRequest(name, null, null))),
                (folderId, name) -> dataOf(events.renameFolder(folderId, new ListFolderRequest(name, null, null))),
                folderId -> dataOf(events.deleteFolder(folderId)),
                (itemId, folderId) -> dataOf(events.assignFolder(new ListFolderRequest(null, itemId, folderId)))));
    }

    public static ListFolderPart ofRecipients(String area, NotificationSettingsController notifications) {
        return new ListFolderPart(area, SettingBundle.QU_FEED, "Notifications screen", "Notification recipients — id of a "
                + "row of ReadQuFeed "
                + "area " + area, new Door(
                () -> dataOf(notifications.folders()),
                name -> dataOf(notifications.createFolder(new ListFolderRequest(name, null, null))),
                (folderId, name) -> dataOf(notifications.renameFolder(folderId, new ListFolderRequest(name, null, null))),
                folderId -> dataOf(notifications.deleteFolder(folderId)),
                (itemId, folderId) -> dataOf(notifications.assignFolder(new ListFolderRequest(null, itemId, folderId)))));
    }

    @Override
    public String area() {
        return area;
    }

    @Override
    public List<SettingAction> views() {
        return List.of(new SettingAction(VIEW, "The folders the " + screen + " groups this list by, one level, in the "
                + "order they were made, shared by everyone who reads the list: each with id, name, itemCount and "
                + "itemIds (" + items + "). An item in no folder is unplaced. Empty when the list has no folders. "
                + "Refused to a person the screen shows the list without folders.", List.of()));
    }

    @Override
    public List<SettingAction> buttons() {
        SettingField folder = SettingField.required("id", "string").note("id of a folder from view " + VIEW);
        SettingField name = SettingField.required("name", "string").note("1–" + ListFolderService.MAX_NAME_LENGTH
                + " characters, unique in this list ignoring case");
        String tidy = " A folder only groups the list: no item changes, nothing is requested or approved, and it "
                + "takes effect at once for everyone who reads the list.";
        return List.of(
                new SettingAction(CREATE, "Add an empty folder to this list's folders (at most "
                        + ListFolderService.MAX_FOLDERS + ")." + tidy, List.of(name)),
                new SettingAction(RENAME, "Rename a folder." + tidy, List.of(folder, name)),
                new SettingAction(DELETE, "Delete a folder; its items become unplaced and none is deleted." + tidy,
                        List.of(folder)),
                new SettingAction(PLACE, "Put items into a folder, moving them out of the one they are in, or with "
                        + "folderId omitted take them out of their folder. Items: " + items + ". At most " + MAX_ITEMS
                        + " per card; an item not in the list is refused on the press and named in the result." + tidy,
                        List.of(SettingField.required("itemIds", "array").note("at most " + MAX_ITEMS),
                                SettingField.of("folderId", "string").note("id of a folder from view " + VIEW
                                        + "; omit to take the items out of their folder"))));
    }

    @Override
    public String view(ToolState state, Long universeId, String view, Map<String, Object> filters,
                       Integer offset) {
        return ReadToolResponse.read(VIEW, offset, () -> shape(door.view().get()));
    }

    /** 도구의 view folders — {@link #view} 와 같은 응답이다. */
    public String read() {
        return ReadToolResponse.read(VIEW, null, () -> shape(door.view().get()));
    }

    /**
     * 항목 id → 그 항목이 든 폴더. 목록의 행마다 폴더를 싣는 도구가 쓴다. 계약: 목록 화면이 폴더를 보이지 않는 사람이면 던지지 않고
     * 빈 map 이다 — 그 사람의 목록 읽기까지 막지 않는다.
     */
    public Map<String, Folder> placed() {
        ListFolders now;
        try {
            now = door.view().get();
        } catch (BusinessException e) {
            return Map.of();
        }
        if (now == null || now.folders() == null || now.assign() == null) {
            return Map.of();
        }
        Map<String, Folder> byId = new LinkedHashMap<>();
        now.folders().forEach(f -> byId.putIfAbsent(f.id(), f));
        Map<String, Folder> byItem = new LinkedHashMap<>();
        now.assign().forEach((itemId, folderId) -> {
            Folder folder = byId.get(folderId);
            if (folder != null) {
                byItem.put(itemId, folder);
            }
        });
        return byItem;
    }

    @Override
    public String press(ToolState state, String toolName, EditSettingAreasArgs args, Long universeId) {
        return press(state, toolName, args.op(), args.id(),
                ReadToolResponse.bind(args.values(), ListFolderButtonArgs.class), args.confirm());
    }

    /**
     * @param op       {@link #OPS} 의 하나
     * @param folderId 이름 바꾸기·지우기의 폴더 — 넣기의 폴더는 {@code values} 의 것이다
     */
    public String press(ToolState state, String toolName, String op, String folderId,
                        ListFolderButtonArgs values, Boolean confirm) {
        ListFolderButtonArgs given = values == null ? new ListFolderButtonArgs(null, null, null) : values;
        boolean apply = state.confirms(confirm);
        try {
            return switch (op) {
                case CREATE -> create(state, toolName, text(given.name()), apply);
                case RENAME -> rename(state, toolName, text(folderId), text(given.name()), apply);
                case DELETE -> delete(state, toolName, text(folderId), apply);
                default -> place(state, toolName, given, apply);
            };
        } catch (ReadToolResponse.Rejected e) {
            return e.response;
        }
    }

    private String create(ToolState state, String toolName, String name, boolean apply) {
        if (apply) {
            return applied("Folder " + name + " added.", call(() -> door.create().apply(name)));
        }
        ListFolders now = call(door.view());
        requireName(name);
        if (now.folders().size() >= ListFolderService.MAX_FOLDERS) {
            return ToolResponse.error(ToolResponse.PRECONDITION_NOT_MET, "This list already has "
                    + ListFolderService.MAX_FOLDERS + " folders, the most it can have; delete or reuse one.");
        }
        requireNameFree(now, name, null);
        return card(state, toolName, CREATE, null, values("name", name), List.of("Folder " + name),
                List.of(ConfirmRequiredData.Change.of("folder", null, name)),
                CardSpeech.of(Said.of("lead.folder.create", "name", name), Said.of("effect.folder.create")));
    }

    private String rename(ToolState state, String toolName, String folderId, String name, boolean apply) {
        if (apply) {
            return applied("Folder renamed to " + name + ".", call(() -> door.rename().apply(folderId, name)));
        }
        ListFolders now = call(door.view());
        Folder folder = folder(now, folderId);
        requireName(name);
        if (folder.name().equals(name)) {
            return ToolResponse.error(ToolResponse.NO_OP_EDIT, "The folder is already named " + name + ".");
        }
        requireNameFree(now, name, folderId);
        return card(state, toolName, RENAME, folderId, values("name", name), List.of("Folder " + folder.name()),
                List.of(ConfirmRequiredData.Change.of("folderName", folder.name(), name)),
                CardSpeech.of(Said.of("lead.folder.rename", "name", folder.name()), Said.of("effect.folder.rename")));
    }

    private String delete(ToolState state, String toolName, String folderId, boolean apply) {
        if (apply) {
            return applied("Folder deleted; its items are unplaced.", call(() -> door.delete().apply(folderId)));
        }
        ListFolders now = call(door.view());
        Folder folder = folder(now, folderId);
        long count = now.assign().values().stream().filter(folderId::equals).count();
        return card(state, toolName, DELETE, folderId, null, List.of("Folder " + folder.name()),
                List.of(ConfirmRequiredData.Change.named(Said.of("item.folderNamed", "name", folder.name()),
                        CardValue.word("value.itemCount", "n", count), CardValue.word("value.deleted"))),
                CardSpeech.of(Said.of("lead.folder.delete", "name", folder.name()),
                        Said.of("effect.folder.delete", "n", count)));
    }

    private String place(ToolState state, String toolName, ListFolderButtonArgs args, boolean apply) {
        List<String> itemIds = args.itemIds() == null ? List.of() : new ArrayList<>(new LinkedHashSet<>(
                args.itemIds().stream().map(ListFolderPart::text).filter(Objects::nonNull).toList()));
        String folderId = text(args.folderId());
        if (itemIds.isEmpty()) {
            return ToolResponse.error(ToolResponse.MISSING_ARGUMENT, arg("itemIds") + " is required — " + items);
        }
        if (itemIds.size() > MAX_ITEMS) {
            return ToolResponse.error(ToolResponse.INVALID_ARGUMENT, "At most " + MAX_ITEMS + " items per card; "
                    + "split them over several cards.");
        }
        if (apply) {
            return placeAll(itemIds, folderId);
        }
        ListFolders now = call(door.view());
        String to = folderId == null ? null : folder(now, folderId).name();
        Map<String, String> names = new LinkedHashMap<>();
        now.folders().forEach(f -> names.put(f.id(), f.name()));
        List<String> moving = itemIds.stream().filter(i -> !Objects.equals(now.assign().get(i), folderId)).toList();
        if (moving.isEmpty()) {
            return ToolResponse.error(ToolResponse.NO_OP_EDIT, to == null ? "None of these items is in a folder."
                    : "These items are already in folder " + to + ".");
        }
        List<ConfirmRequiredData.Change> changes = new ArrayList<>();
        moving.stream().limit(SHOWN_ROWS).forEach(i -> changes.add(ConfirmRequiredData.Change.named(i,
                Said.of("item.folderItem", "id", i), inFolder(names.get(now.assign().get(i))), inFolder(to))));
        if (moving.size() > SHOWN_ROWS) {
            changes.add(ConfirmRequiredData.Change.named(Said.of("item.more", "n", moving.size() - SHOWN_ROWS),
                    CardValue.word("value.varies"), inFolder(to)));
        }
        Said lead = to == null ? Said.of("lead.folder.takeOut", "n", moving.size())
                : Said.of("lead.folder.place", "n", moving.size(), "name", to);
        return card(state, toolName, PLACE, null, values("itemIds", moving, "folderId", folderId), moving, changes,
                CardSpeech.of(lead, Said.of("effect.folder.place")));
    }

    private static CardValue inFolder(String name) {
        return name == null ? CardValue.word("value.folder.none") : CardValue.of(name);
    }

    // 항목마다 화면의 넣기 한 번이다 — 목록에 없는 항목 하나가 나머지를 막지 않게, 그 항목만 거절된 것으로 돌려준다.
    private String placeAll(List<String> itemIds, String folderId) {
        ListFolders last = null;
        List<String> refused = new ArrayList<>();
        for (String itemId : itemIds) {
            try {
                last = door.assign().apply(itemId, folderId);
            } catch (BusinessException e) {
                HttpStatus status = e.getHttpStatus();
                if (status == null || status.is5xxServerError() || status == HttpStatus.FORBIDDEN
                        || status == HttpStatus.UNAUTHORIZED) {
                    throw rejected(e);
                }
                refused.add(itemId);
            }
        }
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("message", (itemIds.size() - refused.size()) + " of " + itemIds.size() + " items "
                + (folderId == null ? "taken out of their folder." : "placed."));
        if (!refused.isEmpty()) {
            data.put("refused", refused);
            data.put("refusedReason", "not in this list, or the folder was deleted before the press");
        }
        data.put("result", shape(last == null ? call(door.view()) : last));
        return ToolResponse.success(data);
    }

    private String card(ToolState state, String toolName, String op, String folderId,
                        Map<String, Object> values, List<String> targets, List<ConfirmRequiredData.Change> changes,
                        CardSpeech speech) {
        return ToolResponse.success(ConfirmRequiredData.forScreenOperation(targets, changes, speech, screen, state,
                toolName, cardArgs.of(op, folderId, values)));
    }

    private static String applied(String message, ListFolders folders) {
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("message", message);
        data.put("result", shape(folders));
        return ToolResponse.success(data);
    }

    private static Map<String, Object> shape(ListFolders folders) {
        List<Map<String, Object>> out = new ArrayList<>();
        for (Folder f : folders.folders()) {
            List<String> placed = folders.assign().entrySet().stream().filter(e -> f.id().equals(e.getValue()))
                    .map(Map.Entry::getKey).toList();
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("id", f.id());
            row.put("name", f.name());
            row.put("itemCount", placed.size());
            row.put("itemIds", placed);
            out.add(row);
        }
        return Map.of("folders", out);
    }

    private Folder folder(ListFolders folders, String folderId) {
        if (folderId == null) {
            throw new ReadToolResponse.Rejected(ToolResponse.MISSING_ARGUMENT, (area == null ? "folderId" : "id")
                    + " is required — a folder id from " + readFrom);
        }
        return folders.folders().stream().filter(f -> f.id().equals(folderId)).findFirst()
                .orElseThrow(() -> new ReadToolResponse.Rejected(ToolResponse.INVALID_ARGUMENT, "No folder of this "
                        + "list has id " + folderId + " — ids from " + readFrom));
    }

    private void requireName(String name) {
        if (name == null) {
            throw new ReadToolResponse.Rejected(ToolResponse.MISSING_ARGUMENT, arg("name") + " is required");
        }
        if (name.length() > ListFolderService.MAX_NAME_LENGTH) {
            throw new ReadToolResponse.Rejected(ToolResponse.INVALID_ARGUMENT, "A folder name is at most "
                    + ListFolderService.MAX_NAME_LENGTH + " characters.");
        }
    }

    private static void requireNameFree(ListFolders folders, String name, String exceptId) {
        folders.folders().stream().filter(f -> !f.id().equals(exceptId) && f.name().equalsIgnoreCase(name))
                .findFirst().ifPresent(f -> {
                    throw new ReadToolResponse.Rejected(ToolResponse.INVALID_ARGUMENT, "This list already has a "
                            + "folder named " + f.name() + " (id " + f.id() + "); names are unique ignoring case.");
                });
    }

    // 폴더 문이 거절한 것(그 목록을 고칠 수 없는 사람, 없는 폴더)은 도구 응답이다 — 영역 읽기의 거절과 같은 code 로.
    private static ListFolders call(Supplier<ListFolders> body) {
        try {
            return body.get();
        } catch (BusinessException e) {
            throw rejected(e);
        }
    }

    private static RuntimeException rejected(BusinessException e) {
        HttpStatus status = e.getHttpStatus();
        if (status == null || status.is5xxServerError()) {
            return e;
        }
        String code = status == HttpStatus.FORBIDDEN || status == HttpStatus.UNAUTHORIZED
                ? ToolResponse.NOT_AUTHORIZED : ToolResponse.INVALID_ARGUMENT;
        return new ReadToolResponse.Rejected(code, e.getMessage() + " Nothing was changed.");
    }

    // 빈 칸은 싣지 않는다 — 카드의 인자는 누를 때 그대로 돌아와 values 로 읽힌다.
    private static Map<String, Object> values(Object... pairs) {
        Map<String, Object> out = new LinkedHashMap<>();
        for (int i = 0; i < pairs.length; i += 2) {
            if (pairs[i + 1] != null) {
                out.put((String) pairs[i], pairs[i + 1]);
            }
        }
        return out.isEmpty() ? null : out;
    }

    // 설정 카드의 버튼은 values 안에, 도구의 op 는 인자 그대로 받는다.
    private String arg(String name) {
        return area == null ? name : "values." + name;
    }

    private static String text(String value) {
        return value == null || value.isBlank() ? null : value.strip();
    }

    private static <T> T dataOf(ResponseEntity<? extends BaseResponse<T>> response) {
        return response.getBody() == null ? null : response.getBody().getData();
    }
}
