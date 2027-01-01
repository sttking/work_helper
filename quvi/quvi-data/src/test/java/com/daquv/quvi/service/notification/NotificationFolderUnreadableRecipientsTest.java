package com.daquv.quvi.service.notification;

import com.daquv.quvi.dto.listfolder.ListFolders;
import com.daquv.quvi.entity.TextStoreEntityType;
import com.daquv.quvi.repository.SchedulerLockRepository;
import com.daquv.quvi.service.SettingService;
import com.daquv.quvi.service.TextStoreService;
import com.daquv.quvi.service.listfolder.ListFolderService;
import com.daquv.quvi.service.scheduler.LeaseService;
import com.daquv.quvi.service.scheduler.NamedLock;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.transaction.PlatformTransactionManager;

import java.util.HashMap;
import java.util.Map;
import java.util.function.Supplier;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Purpose: invariant — 받는 곳 설정을 읽지 못하는(저장소 오류, 깨진 문서) 동안의 받는 곳 폴더 쓰기는 거절되고, 지워진 받는 곳이
 * 없으니 어느 받는 곳의 배치도 씻기지 않는다. 읽기는 그동안에도 폴더를 보인다.
 *
 * Rule: LF-I5
 */
class NotificationFolderUnreadableRecipientsTest {

    private static final Long UNIVERSE = 7L;
    private static final String OP = "user1";
    private static final String SETTINGS = TextStoreEntityType.NOTIFICATION + "/7/" + NotificationSettingsStore.FIELD;
    private static final String FOLDERS = TextStoreEntityType.LIST_FOLDER + "/universe:7/notificationRecipient";

    private final Map<String, String> texts = new HashMap<>();
    private final TextStoreService textStore = mock(TextStoreService.class);
    private NotificationRecipientFolderService folders;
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
        NamedLock lock = new NamedLock(mock(SchedulerLockRepository.class), mock(LeaseService.class), mock(PlatformTransactionManager.class)) {
            @Override
            public <T> T inLock(String lockName, Supplier<T> work) {
                return work.get();
            }
        };
        SettingService settings = mock(SettingService.class);
        when(settings.universeIdOf(OP)).thenReturn(UNIVERSE);
        NotificationSettingsStore store = new NotificationSettingsStore(textStore, lock, "", 50, 1440, 0);
        folders = new NotificationRecipientFolderService(new ListFolderService(textStore), store, lock, settings);

        texts.put(SETTINGS, "{\"recipients\":[{\"id\":\"r1\",\"name\":\"r1\"},{\"id\":\"r2\",\"name\":\"r2\"}]}");
        folderId = folders.create(OP, "A").folders().get(0).id();
        folders.assign(OP, "r1", folderId);
        folders.assign(OP, "r2", folderId);
    }

    @Test
    void unparseableRecipientSettingsRefuseTheFolderWriteAndWashNoPlacement() {
        texts.put(SETTINGS, "{not json");
        String before = texts.get(FOLDERS);

        assertThatThrownBy(() -> folders.create(OP, "B")).isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> folders.rename(OP, folderId, "A2")).isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> folders.delete(OP, folderId)).isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> folders.assign(OP, "r1", "")).isInstanceOf(IllegalStateException.class);

        assertThat(texts.get(FOLDERS)).isEqualTo(before);
        assertThat(folders.view(OP).folders()).extracting(ListFolders.Folder::name).containsExactly("A");
    }

    @Test
    void aStoreErrorWhileReadingRecipientSettingsWashesNoPlacement() {
        texts.put(SETTINGS, "<store down>");
        String before = texts.get(FOLDERS);

        assertThatThrownBy(() -> folders.create(OP, "B")).isInstanceOf(IllegalStateException.class);

        assertThat(texts.get(FOLDERS)).isEqualTo(before);
    }

    @Test
    void aRecipientThatIsReallyGoneIsStillWashedAtTheNextWrite() {
        texts.put(SETTINGS, "{\"recipients\":[{\"id\":\"r1\",\"name\":\"r1\"}]}");

        ListFolders after = folders.create(OP, "B");

        assertThat(after.assign()).containsOnlyKeys("r1");
    }
}
