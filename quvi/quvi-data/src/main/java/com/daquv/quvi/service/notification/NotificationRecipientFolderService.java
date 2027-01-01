package com.daquv.quvi.service.notification;

import com.daquv.quvi.dto.listfolder.ListFolders;
import com.daquv.quvi.entity.SchedulerLock;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.exception.ExceptionMessage;
import com.daquv.quvi.service.SettingService;
import com.daquv.quvi.service.listfolder.ListFolderService;
import com.daquv.quvi.service.scheduler.NamedLock;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import java.util.Set;
import java.util.stream.Collectors;

/**
 * Notification 화면의 받는 곳 폴더. 받는 곳의 정의 밖이라 보내기 전 조건·승인 어느 것도 바꾸지 않는다. 쓰기는 받는 곳 저장과 같은 lock 에 선다.
 */
@Service
@RequiredArgsConstructor
public class NotificationRecipientFolderService {

    private final ListFolderService folders;
    private final NotificationSettingsStore store;
    private final NamedLock lock;
    private final SettingService settingService;

    public ListFolders view(String userId) {
        // 읽기는 배치를 숨기기만 하고 쓰지 않으므로, 읽지 못한 받는 곳 설정을 빈 것으로 접어도 잃는 것이 없다.
        return folders.view(scope(userId, false));
    }

    public ListFolders create(String userId, String name) {
        return folders.create(scope(userId, true), name);
    }

    public ListFolders rename(String userId, String folderId, String name) {
        return folders.rename(scope(userId, true), folderId, name);
    }

    public ListFolders delete(String userId, String folderId) {
        return folders.delete(scope(userId, true), folderId);
    }

    public ListFolders assign(String userId, String recipientId, String folderId) {
        return folders.assign(scope(userId, true), recipientId, folderId);
    }

    private ListFolderService.Scope scope(String userId, boolean forWrite) {
        Long universeId = settingService.universeIdOf(userId);
        if (universeId == null) throw new BusinessException(ExceptionMessage.NOT_FOUND);
        // 저장한 적 없는 Universe 의 옛 받는 곳(default)도 목록에 서므로 넣을 수 있다 — load 가 보이는 그대로다.
        return new ListFolderService.Scope(ListFolderService.universe(universeId), "notificationRecipient",
                () -> recipientIds(universeId, forWrite),
                body -> lock.inLock(SchedulerLock.LOCK_NOTIFICATION, body), true);
    }

    // 함정: 쓰기는 목록에 없는 받는 곳의 배치를 씻는다 — 읽지 못한 설정은 받는 곳 없음으로 접히므로, 그것으로 씻으면 모든 배치가 지워진다.
    private Set<String> recipientIds(Long universeId, boolean forWrite) {
        NotificationSettingsStore.Loaded loaded = store.load(universeId);
        if (forWrite && loaded.unreadable()) {
            throw new IllegalStateException("stored notification settings are unreadable; refusing to change recipient folders");
        }
        return loaded.settings().getRecipients().stream()
                .map(NotificationSettings.Recipient::getId)
                .collect(Collectors.toSet());
    }
}
