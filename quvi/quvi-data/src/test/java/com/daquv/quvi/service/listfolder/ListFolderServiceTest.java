package com.daquv.quvi.service.listfolder;

import com.daquv.quvi.dto.listfolder.ListFolders;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.service.TextStoreService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Purpose: invariant — 목록의 폴더는 목록을 정리할 뿐 항목의 정의를 건드리지 않는다.
 *
 * <p>잠그는 주장:
 * <ul>
 *   <li>폴더 쓰기는 그 목록의 폴더 칸 하나만 쓰고, 같은 Universe 의 정의 칸(Trigger 목록·조건·받는 곳)은 그대로다.</li>
 *   <li>폴더를 지워도 항목은 남고, 그 폴더에 있던 항목만 폴더 밖으로 나온다.</li>
 *   <li>그 목록에 없는 항목은 넣을 수 없고, 없는 폴더에는 넣을 수 없다.</li>
 *   <li>지워진 항목의 배치는 보이지 않고 다음 쓰기에서 씻긴다.</li>
 *   <li>이름은 있어야 하고 40자 안이며, 같은 목록에서 대소문자를 무시하고 겹치지 않는다.</li>
 *   <li>읽지 못하는 폴더 칸은 읽기도 쓰기도 거절한다 — 폴더를 만든 적 없는 목록의 빈 답과 갈리고, 덮어써지지 않는다.</li>
 *   <li>한 주인의 목록들은 폴더를 나눠 쓰지 않는다.</li>
 *   <li>사람의 폴더는 지금 보이지 않는 항목의 배치를 씻지 않는다 — 칸에 남기되, 쓰기의 답은 읽기처럼 그 배치를 숨긴다.</li>
 * </ul>
 *
 * Rule: MEV-C4, LF-I1, LF-I4, LF-I5, LF-C1, LF-A1
 */
class ListFolderServiceTest {

    private static final Long UNIVERSE = 1L;
    private static final String DEFINITION_KEY = "1/triggers";
    private static final String FOLDERS_KEY = "universe:1/trigger";

    private Map<String, String> texts;
    private Set<String> items;
    private ListFolderService folders;
    private ListFolderService.Scope scope;

    @BeforeEach
    void setUp() {
        texts = new HashMap<>();
        TextStoreService textStore = mock(TextStoreService.class);
        when(textStore.read(any(), anyString(), anyString()))
                .thenAnswer(inv -> texts.get(inv.getArgument(1) + "/" + inv.getArgument(2)));
        doAnswer(inv -> texts.put(inv.getArgument(1) + "/" + inv.getArgument(2), inv.getArgument(3)))
                .when(textStore).write(any(), anyString(), anyString(), anyString());
        folders = new ListFolderService(textStore);
        items = new HashSet<>(List.of("t1", "t2"));
        scope = new ListFolderService.Scope(ListFolderService.universe(UNIVERSE), "trigger", () -> items, body -> body.get(), true);
    }

    private static String folderId(ListFolders view, String name) {
        return view.folders().stream().filter(f -> f.name().equals(name)).findFirst().orElseThrow().id();
    }

    @Test
    void folderWritesTouchOnlyTheFolderSlot() {
        texts.put(DEFINITION_KEY, "[{\"id\":\"t1\"},{\"id\":\"t2\"}]");
        String a = folderId(folders.create(scope, "A"), "A");
        folders.assign(scope, "t1", a);
        folders.rename(scope, a, "B");
        folders.delete(scope, a);

        assertThat(texts.get(DEFINITION_KEY)).isEqualTo("[{\"id\":\"t1\"},{\"id\":\"t2\"}]");
        assertThat(texts.keySet()).containsExactlyInAnyOrder(DEFINITION_KEY, FOLDERS_KEY);
    }

    @Test
    void deletingAFolderKeepsItsItemsAndOnlyUnplacesThem() {
        folders.create(scope, "A");
        ListFolders view = folders.create(scope, "B");
        String a = folderId(view, "A");
        String b = folderId(view, "B");
        folders.assign(scope, "t1", a);
        folders.assign(scope, "t2", b);

        ListFolders after = folders.delete(scope, a);

        assertThat(after.assign()).doesNotContainKey("t1").containsEntry("t2", b);
        assertThat(after.folders()).extracting(ListFolders.Folder::id).containsExactly(b);
        assertThat(items).containsExactlyInAnyOrder("t1", "t2");
    }

    @Test
    void onlyItemsOfTheListGoIntoExistingFolders() {
        String a = folderId(folders.create(scope, "A"), "A");

        assertThatThrownBy(() -> folders.assign(scope, "missing", a)).isInstanceOf(BusinessException.class);
        assertThatThrownBy(() -> folders.assign(scope, "t1", "missing-folder")).isInstanceOf(BusinessException.class);
        assertThat(folders.view(scope).assign()).isEmpty();
    }

    @Test
    void aDeletedItemsPlacementIsHiddenThenWashedOnTheNextWrite() {
        String a = folderId(folders.create(scope, "A"), "A");
        folders.assign(scope, "t1", a);

        items.remove("t1");

        assertThat(folders.view(scope).assign()).isEmpty();
        folders.create(scope, "B");
        assertThat(texts.get(FOLDERS_KEY)).doesNotContain("t1");
    }

    @Test
    void folderNamesAreRequiredShortAndUniqueIgnoringCase() {
        folders.create(scope, "Alerts");
        assertThatThrownBy(() -> folders.create(scope, "alerts")).isInstanceOf(BusinessException.class);
        assertThatThrownBy(() -> folders.create(scope, "  ")).isInstanceOf(BusinessException.class);
        assertThatThrownBy(() -> folders.create(scope, "x".repeat(ListFolderService.MAX_NAME_LENGTH + 1)))
                .isInstanceOf(BusinessException.class);
    }

    @Test
    void aPersonsFoldersKeepPlacementsOfItemsOutOfSight() {
        ListFolderService.Scope mine = new ListFolderService.Scope(ListFolderService.person("user1"), "savedSql",
                () -> items, body -> body.get(), false);
        String a = folderId(folders.create(mine, "A"), "A");
        folders.assign(mine, "t1", a);

        items.remove("t1");
        ListFolders answer = folders.create(mine, "B");

        assertThat(answer.assign()).isEqualTo(folders.view(mine).assign()).doesNotContainKey("t1");
        items.add("t1");
        assertThat(folders.view(mine).assign()).containsEntry("t1", a);
    }

    @Test
    void listsOfOneOwnerKeepSeparateFolders() {
        ListFolderService.Scope other = new ListFolderService.Scope(ListFolderService.universe(UNIVERSE), "codeMapping",
                () -> items, body -> body.get(), true);
        folders.create(scope, "A");

        assertThat(folders.view(other).folders()).isEmpty();
    }

    @Test
    void unreadableStoredFoldersAreRefusedOnReadAndNeverOverwritten() {
        texts.put(FOLDERS_KEY, "{not json");

        assertThatThrownBy(() -> folders.view(scope)).isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> folders.create(scope, "A")).isInstanceOf(IllegalStateException.class);
        assertThat(texts.get(FOLDERS_KEY)).isEqualTo("{not json");
    }
}
