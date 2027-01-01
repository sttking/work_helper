package com.daquv.quvi.repository;

import com.daquv.quvi.entity.NodeConfig;
import com.daquv.quvi.entity.NodeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.stream.Collectors;

/**
 * 행을 돌려주는 조회는 코드가 정의하지 않는 node 이름의 행({@code nodeType == null})을 걸러서 낸다 — 호출자는 node 가 없는
 * 행을 보지 않는다. 거르지 않은 조회({@code findAllRowsBy…})는 Universe 전체를 지울 때만 쓴다. 그 행은 지우지 않으면 Universe 가
 * 사라진 뒤에도 남는다.
 */
@Repository
public interface NodeConfigRepository extends JpaRepository<NodeConfig, Long> {

    // 거르는 자리가 SQL 이 아닌 이유: 아는 이름의 목록은 enum 이라 @SQLRestriction 에 적으면 enum 과 두 벌이 되고,
    // 한쪽만 고치면 알려진 node 의 행이 조용히 사라진다.

    default List<NodeConfig> findByVersionId(Long versionId) {
        return known(findAllRowsByVersionId(versionId));
    }

    default List<NodeConfig> findByUniverseIdAndVersionIdIsNull(Long universeId) {
        return known(findAllRowsByUniverseIdAndVersionIdIsNull(universeId));
    }

    Optional<NodeConfig> findByVersionIdAndNodeType(Long versionId, NodeType nodeType);

    /** 호출자가 {@code versionIds} 를 {@code TextStoreService#IN_CHUNK} 이하로 나눠 부른다. */
    List<NodeConfig> findByVersionIdInAndNodeType(Collection<Long> versionIds, NodeType nodeType);

    List<NodeConfig> findAllRowsByUniverseId(Long universeId);

    List<NodeConfig> findAllRowsByVersionId(Long versionId);

    List<NodeConfig> findAllRowsByUniverseIdAndVersionIdIsNull(Long universeId);

    @Transactional
    void deleteByVersionIdAndNodeType(Long versionId, NodeType nodeType);

    /** 모르는 이름의 행까지 지운다. */
    @Transactional
    void deleteByVersionId(Long versionId);

    private static List<NodeConfig> known(List<NodeConfig> rows) {
        return rows.stream().filter(nc -> nc.getNodeType() != null).collect(Collectors.toCollection(ArrayList::new));
    }
}
