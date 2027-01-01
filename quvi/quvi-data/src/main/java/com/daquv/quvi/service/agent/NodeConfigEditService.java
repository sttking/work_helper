package com.daquv.quvi.service.agent;

import com.daquv.quvi.entity.NodeConfig;
import com.daquv.quvi.entity.NodeType;
import com.daquv.quvi.repository.NodeConfigRepository;
import com.daquv.quvi.service.sl.VersionWriteGuard;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.util.List;
import java.util.Optional;

/**
 * node 별 적용 설정(프롬프트 이름·도구 목록·LLM override)의 쓰기 소유자.
 *
 * <p>계약: 배선은 version 의 값이라 쓰기는 살아 있는 branch(ACTIVE) 에서만 된다.
 * 저장은 언제나 그 Universe 의 resolve 캐시를 함께 버린다 — 둘이 갈리면 화면은 새 값을, 실행은 옛 값을 쓴다.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class NodeConfigEditService {

    private final NodeConfigRepository nodeConfigRepository;
    private final NodeConfigResolver nodeConfigResolver;
    private final VersionWriteGuard versionWriteGuard;

    public List<NodeConfig> configsOf(Long universeId, Long versionId) {
        return nodeConfigResolver.configsOf(universeId, versionId);
    }

    public Optional<NodeConfig> configOf(Long universeId, Long versionId, NodeType nodeType) {
        return nodeConfigResolver.configOf(universeId, versionId, nodeType);
    }

    /**
     * 저장된 행, 없으면 <b>저장하지 않은</b> 기본값. 편집기를 여는 것만으로 꺼진 optional node 가
     * 켜지지 않게 하려면 읽기 경로가 {@link #ensure} 를 부르지 않아야 한다 — 행의 유무가 곧
     * on/off 이기 때문이다.
     */
    public NodeConfig draftOf(Long universeId, Long versionId, NodeType nodeType) {
        return nodeConfigResolver.configOf(universeId, versionId, nodeType)
                .orElseGet(() -> nodeConfigResolver.newConfig(universeId, versionId, nodeType));
    }

    /** 없으면 만들어서 돌려준다 — 편집 진입은 행의 유무를 묻지 않는다. */
    @Transactional
    public NodeConfig ensure(Long universeId, Long versionId, NodeType nodeType) {
        versionWriteGuard.rejectIfNotWritable(versionId);
        return nodeConfigResolver.configOf(universeId, versionId, nodeType)
                .orElseGet(() -> save(universeId, nodeConfigResolver.newConfig(universeId, versionId, nodeType)));
    }

    @Transactional
    public NodeConfig save(Long universeId, NodeConfig config) {
        versionWriteGuard.rejectIfNotWritable(config.getVersionId());
        NodeConfig saved = nodeConfigRepository.save(config);
        evictWhenDone(universeId);
        return saved;
    }

    @Transactional
    public void delete(Long universeId, Long versionId, NodeType nodeType) {
        versionWriteGuard.rejectIfNotWritable(versionId);
        nodeConfigResolver.deleteConfig(versionId, nodeType);
        evictWhenDone(universeId);
    }

    // why: 커밋 전에만 비우면 비운 직후 커밋 전 사이에 다른 트랜잭션의 resolve 가 아직 옛 행으로 캐시를 다시 채워, 다음
    // 무효화까지 실행이 옛 배선을 쓴다. 커밋이든 rollback 이든 끝난 뒤 한 번 더 비워야 남지 않는다.
    private void evictWhenDone(Long universeId) {
        nodeConfigResolver.evictCache(universeId);
        if (!TransactionSynchronizationManager.isSynchronizationActive()) return;
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override
            public void afterCompletion(int status) {
                nodeConfigResolver.evictCache(universeId);
            }
        });
    }
}
