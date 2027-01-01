package com.daquv.quvi.service.listfolder;

import com.daquv.quvi.dto.listfolder.ListFolders;
import com.daquv.quvi.dto.listfolder.ListFolders.Folder;
import com.daquv.quvi.entity.TextStoreEntityType;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.exception.ExceptionMessage;
import com.daquv.quvi.service.TextStoreService;
import com.daquv.quvi.util.JsonMappers;
import com.daquv.quvi.service.user.UserDeletionParticipant;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import java.util.function.Supplier;
import java.util.function.UnaryOperator;
import java.util.stream.Collectors;

/**
 * 목록의 폴더 — 목록을 정리하는 층이다. 항목의 정의·승인·실행·권한 어느 것도 건드리지 않는다: 폴더를 지워도 항목은 남고 그 항목만
 * 폴더 밖으로 나온다.
 *
 * <p>폴더를 가진 쪽(Universe·배포·사람)마다 text_store 한 entity, 목록마다 한 field 다. 새 테이블을 두지 않아 걷어낼 때 이 패키지와
 * 목록마다의 엔드포인트만 지우면 된다.
 */
@Service
@RequiredArgsConstructor
public class ListFolderService implements UserDeletionParticipant {

    static final String DEPLOYMENT = "deployment";
    /** 목록 한 줄의 머리에 서는 이름이다 — 설명을 적는 자리가 아니다. 보고서 목록의 폴더와 같은 값. */
    public static final int MAX_NAME_LENGTH = 40;
    public static final int MAX_FOLDERS = 50;

    private final TextStoreService textStoreService;

    /**
     * 폴더를 다는 목록 하나.
     *
     * @param owner            폴더를 가진 쪽 — {@link #universe}·{@link #deployment}·{@link #person} 로만 만든다
     * @param list             목록 이름(text_store field, 30자 안)
     * @param items            그 목록에 있는 항목 id. 넣기는 여기 있는 것만 받고, 없는 항목의 배치는 보이지 않는다. Version 축 목록은
     *                         모든 Version 의 것을 준다 — 한 Version 의 것만 주면 다른 Version 에만 있는 항목의 배치를 씻는다
     * @param locker           같은 폴더 칸의 쓰기를 한 줄로 세운다 — 여럿이 같은 폴더를 고친다
     * @param washMissingItems 쓰기 직전에 목록에 없는 항목의 배치를 씻는가. 사람의 폴더는 끈다 — 보이는 목록이 그 사람의 지금
     *                         Universe 에 따라 달라, 다른 Universe 의 항목을 지워진 것으로 읽는다
     */
    public record Scope(String owner, String list, Supplier<Set<String>> items,
                        Function<Supplier<ListFolders>, ListFolders> locker, boolean washMissingItems) {
    }

    public static String universe(Long universeId) {
        return "universe:" + universeId;
    }

    public static String deployment() {
        return DEPLOYMENT;
    }

    public static String person(String userId) {
        return "person:" + userId;
    }

    public ListFolders view(Scope scope) {
        ListFolders folders = read(scope);
        // 읽기는 쓰지 않는다 — 지워진 항목·폴더를 가리키는 배치는 보이지만 않게 하고, 다음 쓰기가 씻는다.
        prune(folders, scope.items().get(), true);
        return folders;
    }

    @Transactional
    public ListFolders create(Scope scope, String name) {
        String trimmed = requireName(name);
        return update(scope, f -> {
            if (f.folders().size() >= MAX_FOLDERS) throw invalid("at most " + MAX_FOLDERS + " folders");
            requireNameFree(f, trimmed, null);
            f.folders().add(new Folder(newFolderId(), trimmed));
            return f;
        });
    }

    @Transactional
    public ListFolders rename(Scope scope, String folderId, String name) {
        String trimmed = requireName(name);
        return update(scope, f -> {
            int at = indexOf(f, folderId);
            requireNameFree(f, trimmed, folderId);
            f.folders().set(at, new Folder(folderId, trimmed));
            return f;
        });
    }

    /** 계약: 폴더만 사라지고 그 안의 항목은 폴더 밖으로 나온다. */
    @Transactional
    public ListFolders delete(Scope scope, String folderId) {
        return update(scope, f -> {
            f.folders().remove(indexOf(f, folderId));
            f.assign().values().removeIf(folderId::equals);
            return f;
        });
    }

    /** 계약: {@code folderId} 가 비면 폴더에서 뺀다. 그 목록에 없는 항목, 없는 폴더는 거절한다. */
    @Transactional
    public ListFolders assign(Scope scope, String itemId, String folderId) {
        if (itemId == null || itemId.isBlank()) throw invalid("itemId is required");
        return update(scope, f -> {
            if (!scope.items().get().contains(itemId)) throw new BusinessException(ExceptionMessage.NOT_FOUND);
            if (folderId == null || folderId.isBlank()) {
                f.assign().remove(itemId);
            } else {
                indexOf(f, folderId);
                f.assign().put(itemId, folderId);
            }
            return f;
        });
    }

    /** 최신본을 다시 읽어 고친다. 쓰기 직전에 없는 폴더·없는 항목을 가리키는 배치를 씻는다 — 폴더 삭제와 항목 삭제가 이 칸을 따로 고치지 않는다. */
    private ListFolders update(Scope scope, UnaryOperator<ListFolders> change) {
        return scope.locker().apply(() -> {
            ListFolders next = change.apply(read(scope)).mutableCopy();
            prune(next, scope.washMissingItems() ? scope.items().get() : Set.of(), scope.washMissingItems());
            try {
                textStoreService.write(TextStoreEntityType.LIST_FOLDER, scope.owner(), scope.list(),
                        JsonMappers.DATE_AS_STRING.writeValueAsString(next));
            } catch (Exception e) {
                throw new IllegalStateException("could not store list folders: " + e.getMessage(), e);
            }
            // 씻지 않은 배치는 칸에만 남긴다 — 쓰기의 답은 읽기와 같아야 해 지금 목록에 없는 항목의 배치를 숨긴다.
            if (!scope.washMissingItems()) prune(next, scope.items().get(), true);
            return next;
        });
    }

    private static void prune(ListFolders f, Set<String> items, boolean byItems) {
        Set<String> folderIds = f.folders().stream().map(Folder::id).collect(Collectors.toSet());
        f.assign().entrySet().removeIf(e -> !folderIds.contains(e.getValue()) || (byItems && !items.contains(e.getKey())));
    }

    /** 그 Universe 의 모든 목록의 폴더 수. 읽지 못하는 칸은 폴더 하나로 센다 — 해체는 읽지 않고 지우므로 0 이면 숨는다. */
    public long countInUniverse(Long universeId) {
        return textStoreService.readByFieldPrefix(TextStoreEntityType.LIST_FOLDER, universe(universeId), "").values()
                .stream().mapToLong(json -> {
                    try {
                        return parse(json).folders().size();
                    } catch (IllegalStateException e) {
                        return 1;
                    }
                }).sum();
    }

    /** Universe 해체 — 그 Universe 의 모든 목록의 폴더. */
    public void purgeUniverse(Long universeId) {
        textStoreService.deleteByEntity(TextStoreEntityType.LIST_FOLDER, universe(universeId));
    }

    /** 계정 삭제 — 그 사람의 모든 목록의 폴더. */
    @Override
    public void purgeForUserDeletion(String userId) {
        textStoreService.deleteByEntity(TextStoreEntityType.LIST_FOLDER, person(userId));
    }

    /**
     * 함정: 읽지 못한 칸을 빈 것으로 접으면 안 된다 — 읽기의 답이 폴더를 만든 적 없는 목록과 같아 화면이 알리지 못하고, 쓰기는 남이 만든
     * 폴더를 전부 지운다. 읽기도 쓰기도 거절한다: 화면은 목록과 폴더를 따로 받아, 폴더 없이 그리고 그렇다고 알린다.
     */
    private ListFolders read(Scope scope) {
        return parse(textStoreService.read(TextStoreEntityType.LIST_FOLDER, scope.owner(), scope.list()));
    }

    private static ListFolders parse(String json) {
        if (json == null || json.isBlank()) return ListFolders.empty();
        try {
            return JsonMappers.DATE_AS_STRING.readValue(json, ListFolders.class).mutableCopy();
        } catch (Exception e) {
            throw new IllegalStateException("stored list folders are unreadable; refusing to read or overwrite them", e);
        }
    }

    private static int indexOf(ListFolders f, String folderId) {
        List<Folder> folders = f.folders();
        for (int i = 0; i < folders.size(); i++) {
            if (Objects.equals(folders.get(i).id(), folderId)) return i;
        }
        throw new BusinessException(ExceptionMessage.NOT_FOUND);
    }

    private static String requireName(String name) {
        String trimmed = name == null ? "" : name.strip();
        if (trimmed.isEmpty()) throw invalid("folder name is required");
        if (trimmed.length() > MAX_NAME_LENGTH) throw invalid("folder name is at most " + MAX_NAME_LENGTH + " characters");
        return trimmed;
    }

    // 같은 이름이 둘이면 넣을 때 어느 쪽인지 고를 수 없다 — 고를 때 보이는 것이 이름뿐이다.
    private static void requireNameFree(ListFolders f, String name, String exceptId) {
        boolean taken = f.folders().stream().anyMatch(x -> !Objects.equals(x.id(), exceptId) && x.name().equalsIgnoreCase(name));
        if (taken) throw invalid("a folder with this name already exists");
    }

    private static String newFolderId() {
        return UUID.randomUUID().toString().replace("-", "").substring(0, 12);
    }

    private static BusinessException invalid(String reason) {
        return new BusinessException(ExceptionMessage.INVALID_INPUT, reason);
    }
}
