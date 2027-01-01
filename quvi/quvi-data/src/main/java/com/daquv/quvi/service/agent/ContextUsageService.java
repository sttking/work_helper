package com.daquv.quvi.service.agent;

import com.daquv.quvi.entity.NodeConfig;
import com.daquv.quvi.entity.NodeType;
import com.daquv.quvi.repository.NodeConfigRepository;
import com.daquv.quvi.repository.PromptMainRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.Comparator;
import java.util.List;
import java.util.function.Predicate;

/**
 * prompt 의 역방향 참조 — "이 프롬프트를 이 범위의 어느 node 가 쓰고 있나".
 *
 * <p><b>답은 한 Universe 안으로 좁혀야 한다.</b> node_config 는 정의를 id 가 아니라 <i>이름</i>으로
 * 가리키고, 이름이 같은 정의가 Universe 마다 따로 있다. 그래서 Universe 를 안 거르면 다른
 * Universe 의 배선이 사용처로 잡히는데, 그쪽은 자기 Universe 의 동명 행을 읽으므로 여기 편집의
 * 영향을 받지 않는다 — 화면이 "내가 안 건드리는 곳까지 바꾼다"고 거짓 경고를 하게 된다.
 */
@Service
@RequiredArgsConstructor
public class ContextUsageService {

    private final NodeConfigRepository nodeConfigRepository;
    private final PromptMainRepository promptMainRepository;

    /**
     * 링크 키(promptName, description)를 화면 DTO 가 아니라 저장된 main row 에서 읽는다 —
     * 응답 DTO 의 description 은 비어 있을 때 PromptType 기본 설명으로 대체된 표시값이라,
     * 그대로 매칭하면 description 이 빈 프롬프트가 "사용처 없음"으로 보인다.
     *
     * @param versionId 이 version 의 배선만 센다 — 배선도 version 의 값이다. null 이면 빈 목록 — 어느
     *                  version 을 묻는지 모르는 채 낸 사용처는 답이 아니다.
     */
    @Transactional(readOnly = true)
    public List<NodeType> findPromptUsage(Long promptId, Long versionId) {
        if (promptId == null) return List.of();
        return promptMainRepository.findById(promptId)
                .map(m -> findPromptUsage(m.getPromptName(), m.getDescription(), versionId))
                .orElseGet(List::of);
    }

    /**
     * @param description null 이면 빈 목록 — node_config 의 null description 은 런타임에도 resolve 되지 않으므로
     *                    "설명 없는 프롬프트"라는 사용처는 성립하지 않는다.
     */
    @Transactional(readOnly = true)
    public List<NodeType> findPromptUsage(String promptName, String description, Long versionId) {
        if (promptName == null || promptName.isBlank() || description == null) return List.of();
        return collect(nc -> promptName.equals(nc.getContextName())
                && (description.equals(nc.getUserPromptDescription())
                || description.equals(nc.getSystemPromptDescription())), versionId);
    }

    private List<NodeType> collect(Predicate<NodeConfig> match, Long versionId) {
        if (versionId == null) return List.of();
        return nodeConfigRepository.findByVersionId(versionId).stream()
                .filter(nc -> nc.getNodeType() != null)
                .filter(match)
                .map(NodeConfig::getNodeType)
                .distinct()
                .sorted(Comparator.comparing(NodeType::name))
                .toList();
    }
}
