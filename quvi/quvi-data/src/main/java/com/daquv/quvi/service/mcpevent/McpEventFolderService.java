package com.daquv.quvi.service.mcpevent;

import com.daquv.quvi.dto.listfolder.ListFolders;
import com.daquv.quvi.dto.mcpevent.McpEventEntry;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.exception.ExceptionMessage;
import com.daquv.quvi.repository.UniverseRepository;
import com.daquv.quvi.service.SettingService;
import com.daquv.quvi.service.listfolder.ListFolderService;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import java.util.List;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * MCP Event 화면의 event 조건 폴더. 조건의 정의 밖이라 요청·승인을 거치지 않는다 — 폴더에 넣고 빼도 조건의 revision 이 생기지 않는다.
 * 넣을 수 있는 것은 목록에 선 조건(승인 대기 중인 새 조건 포함)이고, 쓰기는 조건 쓰기와 같은 Universe lock 에 선다.
 */
@Service
@RequiredArgsConstructor
public class McpEventFolderService {

    private final ListFolderService folders;
    private final McpEventStore store;
    private final UniverseRepository universeRepository;
    private final SettingService settingService;

    public ListFolders view(String userId) {
        // 읽기는 배치를 숨기기만 하고 쓰지 않으므로, 읽지 못한 조건 목록을 빈 것으로 접어도 잃는 것이 없다.
        return folders.view(scope(userId, store::entries));
    }

    public ListFolders create(String userId, String name) {
        return folders.create(writeScope(userId), name);
    }

    public ListFolders rename(String userId, String folderId, String name) {
        return folders.rename(writeScope(userId), folderId, name);
    }

    public ListFolders delete(String userId, String folderId) {
        return folders.delete(writeScope(userId), folderId);
    }

    public ListFolders assign(String userId, String conditionId, String folderId) {
        return folders.assign(writeScope(userId), conditionId, folderId);
    }

    // 함정: 쓰기는 목록에 없는 조건의 배치를 씻는다 — 읽지 못한 조건 목록을 빈 것으로 접으면 모든 조건의 배치가 씻긴 채 저장된다.
    private ListFolderService.Scope writeScope(String userId) {
        return scope(userId, store::readableEntries);
    }

    private ListFolderService.Scope scope(String userId, Function<Long, List<McpEventEntry>> conditions) {
        Long universeId = settingService.universeIdOf(userId);
        if (universeId == null) throw new BusinessException(ExceptionMessage.NOT_FOUND);
        // 이 lock 은 transaction 안에서만 걸린다 — ListFolderService 의 쓰기가 transaction 을 연다.
        return new ListFolderService.Scope(ListFolderService.universe(universeId), "mcpEventCondition",
                () -> conditions.apply(universeId).stream().map(McpEventEntry::getId).collect(Collectors.toSet()),
                body -> {
                    universeRepository.lockForMcpEventWrite(universeId);
                    return body.get();
                }, true);
    }
}
