package com.daquv.quvi.service.mcpevent;

import com.daquv.quvi.dto.listfolder.ListFolders;
import com.daquv.quvi.entity.TextStoreEntityType;
import com.daquv.quvi.repository.UniverseRepository;
import com.daquv.quvi.service.SettingService;
import com.daquv.quvi.service.TextStoreService;
import com.daquv.quvi.service.listfolder.ListFolderService;
import com.daquv.quvi.service.atrest.SecretCipher;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.HashMap;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Purpose: invariant — event 조건 목록을 읽지 못하는(저장소 오류, 깨진 문서) 동안의 폴더 쓰기는 거절되고, 지워진 조건이 없으니 어느
 * 조건의 배치도 씻기지 않는다. 읽기는 그동안에도 폴더를 보인다.
 *
 * Rule: LF-I5
 */
class McpEventFolderUnreadableConditionsTest {

    private static final Long UNIVERSE = 7L;
    private static final String OP = "user1";
    private static final String CONDITIONS = TextStoreEntityType.MCP_EVENT + "/7/" + McpEventStore.FIELD_CONDITIONS;
    private static final String FOLDERS = TextStoreEntityType.LIST_FOLDER + "/universe:7/mcpEventCondition";

    private final Map<String, String> texts = new HashMap<>();
    private final TextStoreService textStore = mock(TextStoreService.class);
    private McpEventFolderService folders;
    private String folderId;

    @BeforeEach
    void setUp() {
        when(textStore.read(any(), anyString(), anyString())).thenAnswer(inv -> {
            String key = inv.getArgument(0) + "/" + inv.getArgument(1) + "/" + inv.getArgument(2);
            String value = texts.get(key);
            if ("<store down>".equals(value)) throw new IllegalStateException("store down");
            return value;
        });
        doAnswer(inv -> texts.put(inv.getArgument(0) + "/" + inv.getArgument(1) + "/" + inv.getArgument(2),
                inv.getArgument(3))).when(textStore).write(any(), anyString(), anyString(), anyString());
        UniverseRepository universes = mock(UniverseRepository.class);
        SettingService settings = mock(SettingService.class);
        when(settings.universeIdOf(OP)).thenReturn(UNIVERSE);
        McpEventStore store = new McpEventStore(textStore, universes, SecretCipher.disabled(),
                new SubscriptionRowsInMemory().repository);
        folders = new McpEventFolderService(new ListFolderService(textStore), store, universes, settings);

        texts.put(CONDITIONS, "[{\"id\":\"c1\",\"name\":\"c1\"},{\"id\":\"c2\",\"name\":\"c2\"}]");
        folderId = folders.create(OP, "A").folders().get(0).id();
        folders.assign(OP, "c1", folderId);
        folders.assign(OP, "c2", folderId);
    }

    @Test
    void anUnparseableConditionListRefusesTheFolderWriteAndWashesNoPlacement() {
        texts.put(CONDITIONS, "{not json");
        String before = texts.get(FOLDERS);

        assertThatThrownBy(() -> folders.create(OP, "B")).isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> folders.rename(OP, folderId, "A2")).isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> folders.delete(OP, folderId)).isInstanceOf(IllegalStateException.class);

        assertThat(texts.get(FOLDERS)).isEqualTo(before);
        assertThat(folders.view(OP).folders()).extracting(ListFolders.Folder::name).containsExactly("A");
    }

    @Test
    void aStoreErrorWhileReadingTheConditionListWashesNoPlacement() {
        texts.put(CONDITIONS, "<store down>");
        String before = texts.get(FOLDERS);

        assertThatThrownBy(() -> folders.create(OP, "B")).isInstanceOf(IllegalStateException.class);

        assertThat(texts.get(FOLDERS)).isEqualTo(before);
    }

    @Test
    void aConditionThatIsReallyGoneIsStillWashedAtTheNextWrite() {
        texts.put(CONDITIONS, "[{\"id\":\"c1\",\"name\":\"c1\"}]");

        ListFolders after = folders.create(OP, "B");

        assertThat(after.assign()).containsOnlyKeys("c1");
    }
}
