package com.daquv.quvi.service.listfolder;

import com.daquv.quvi.config.security.AuthContext;
import com.daquv.quvi.config.security.QuviRole;
import com.daquv.quvi.entity.ApiKey;
import com.daquv.quvi.entity.CodeMapping;
import com.daquv.quvi.entity.DbSource;
import com.daquv.quvi.entity.DocumentQuery;
import com.daquv.quvi.entity.Pipeline;
import com.daquv.quvi.entity.RemoteMcpServer;
import com.daquv.quvi.entity.SavedSql;
import com.daquv.quvi.entity.SavedSqlSource;
import com.daquv.quvi.entity.SavedSqlVisibility;
import com.daquv.quvi.entity.SchedulerLock;
import com.daquv.quvi.entity.User;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.exception.ExceptionMessage;
import com.daquv.quvi.repository.ApiKeyRepository;
import com.daquv.quvi.repository.CodeMappingRepository;
import com.daquv.quvi.repository.DbSourceRepository;
import com.daquv.quvi.repository.DocumentQueryRepository;
import com.daquv.quvi.repository.PipelineRepository;
import com.daquv.quvi.repository.RemoteMcpServerRepository;
import com.daquv.quvi.repository.SavedSqlRepository;
import com.daquv.quvi.repository.UserRepository;
import com.daquv.quvi.service.SettingService;
import com.daquv.quvi.service.scheduler.NamedLock;
import com.daquv.quvi.service.sl.VersionWriteGuard;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import java.util.Collection;
import java.util.Objects;
import java.util.Set;
import java.util.function.Function;
import java.util.function.Supplier;
import java.util.stream.Collectors;

/**
 * {@link FolderedList} 마다 누가 폴더를 읽고 고치는가, 폴더가 누구의 것인가, 무엇을 넣을 수 있는가. 읽고 고치는 사람은 그 목록을
 * 보고 고치는 사람과 같다 — 폴더 때문에 목록이 새로 열리지도 닫히지도 않는다.
 */
@Component
@RequiredArgsConstructor
public class ListFolderScopes {

    private final SettingService settingService;
    private final NamedLock lock;
    private final DocumentQueryRepository documentQueryRepository;
    private final CodeMappingRepository codeMappingRepository;
    private final UserRepository userRepository;
    private final ApiKeyRepository apiKeyRepository;
    private final DbSourceRepository dbConnectionRepository;
    private final RemoteMcpServerRepository remoteMcpServerRepository;
    private final SavedSqlRepository savedSqlRepository;
    private PipelineRepository pipelineRepository;

    // Pipeline 목록 — 생성자를 직접 부르는 조립(시험)에는 없어도 된다: 없으면 넣을 수 있는 것이 없다.
    @Autowired(required = false)
    void setPipelineRepository(PipelineRepository pipelineRepository) {
        this.pipelineRepository = pipelineRepository;
    }

    public ListFolderService.Scope scopeOf(FolderedList list, String userId, boolean write) {
        return switch (list) {
            case DOCUMENT_QUERY -> {
                // 고치는 사람은 Semantic Layer 를 고칠 수 있는 사람이다 — 운영자(CURATORS)로 넓히면 Editor 가 아닌 Universe Admin 이 고친다.
                if (write) VersionWriteGuard.requireEditor(); else AuthContext.requireCurationReader();
                Long universeId = universeOf(userId);
                // Version 축 목록 — 배치는 Version 을 넘어 같은 ref 를 따른다. 넣을 수 있는 것도 모든 Version 의 것이다.
                yield universe(universeId, list, () -> ids(documentQueryRepository.findByUniverseIdOrderByNameAsc(universeId),
                        DocumentQuery::getRef));
            }
            case CODE_MAPPING -> {
                if (write) AuthContext.requireCurator(); else AuthContext.requireCurationReader();
                Long universeId = universeOf(userId);
                // 행 id 는 Version 마다 다르다 — Version 을 넘어 같은 것은 Column Hint 다.
                yield universe(universeId, list, () -> ids(codeMappingRepository.findByUniverseId(universeId),
                        CodeMapping::getColumnHint));
            }
            case USER -> {
                // 범위 안의 사람만 보는 Universe Admin 에게 배포의 폴더 이름을 보이지 않는다.
                if (!AuthContext.isDeploymentWide()) throw new BusinessException(ExceptionMessage.NOT_AUTHORIZED);
                yield deployment(list, () -> ids(userRepository.findAllLive(), User::getUserId));
            }
            case API_KEY -> {
                AuthContext.requireAnyRole(QuviRole.SYSTEM_ADMIN);
                yield deployment(list, () -> ids(apiKeyRepository.findAll(), ApiKey::getId));
            }
            case DB_SOURCE -> {
                AuthContext.requireAnyRole(QuviRole.SYSTEM_ADMIN);
                yield deployment(list, () -> ids(dbConnectionRepository.findAll(), DbSource::getId));
            }
            case PIPELINE -> {
                AuthContext.requireAnyRole(QuviRole.SYSTEM_ADMIN);
                yield deployment(list, () -> pipelineRepository == null ? Set.of()
                        : ids(pipelineRepository.findAll(), Pipeline::getPipelineId));
            }
            case MCP_SERVER -> {
                AuthContext.requireUniverseAdminAccess();
                yield deployment(list, () -> ids(remoteMcpServerRepository.findAll(), RemoteMcpServer::getId));
            }
            case SAVED_SQL -> {
                Long universeId = settingService.universeIdOf(userId);
                Supplier<Set<String>> visible = () -> universeId == null ? Set.of() : ids(savedSqlRepository.findVisibleToUser(
                        universeId, userId, SavedSqlSource.USER.name(), SavedSqlVisibility.UNIVERSE.name()), SavedSql::getBookmarkId);
                yield new ListFolderService.Scope(ListFolderService.person(userId), list.field(), visible, this::locked, false);
            }
        };
    }

    private Long universeOf(String userId) {
        Long universeId = settingService.universeIdOf(userId);
        if (universeId == null) throw new BusinessException(ExceptionMessage.NOT_FOUND);
        return universeId;
    }

    private ListFolderService.Scope universe(Long universeId, FolderedList list, Supplier<Set<String>> items) {
        return new ListFolderService.Scope(ListFolderService.universe(universeId), list.field(), items, this::locked, true);
    }

    private ListFolderService.Scope deployment(FolderedList list, Supplier<Set<String>> items) {
        return new ListFolderService.Scope(ListFolderService.deployment(), list.field(), items, this::locked, true);
    }

    private <T> T locked(Supplier<T> body) {
        return lock.inLock(SchedulerLock.LOCK_LIST_FOLDER, body);
    }

    private static <E> Set<String> ids(Collection<E> rows, Function<E, ?> id) {
        return rows.stream().map(id).filter(Objects::nonNull).map(String::valueOf).collect(Collectors.toSet());
    }
}
