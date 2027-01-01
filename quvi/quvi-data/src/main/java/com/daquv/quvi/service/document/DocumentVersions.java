package com.daquv.quvi.service.document;

import java.util.Optional;

import org.springframework.stereotype.Component;

import com.daquv.quvi.entity.LayerVersion;
import com.daquv.quvi.entity.LayerVersionStatus;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.exception.ExceptionMessage;
import com.daquv.quvi.repository.LayerVersionRepository;

import lombok.RequiredArgsConstructor;

/**
 * Document 가 어느 version 의 문장·항목을 보는가. 관측(열거·본문 읽기·Document Indexer)은 active main 의 문장만 따른다 —
 * Document 는 version 들이 함께 쓰므로, version 마다 자기 문장으로 관측하면 두 문장이 같은 Document 를 세우고 은퇴시킨다.
 */
@Component
@RequiredArgsConstructor
public class DocumentVersions {

    private final LayerVersionRepository layerVersionRepository;

    public Optional<Long> activeMain(Long universeId) {
        return layerVersionRepository.findByUniverseIdAndBranchNameAndStatus(
                        universeId, LayerVersion.MAIN_BRANCH_NAME, LayerVersionStatus.ACTIVE)
                .map(LayerVersion::getVersionId);
    }

    /**
     * null 이면 active main. main 이 없는 Universe 는 null — 볼 문장도 항목도 없다. 다른 Universe 의 version 이면 거절한다 — 항목은
     * (universe, version) 에 붙어 fork 는 version 으로 베끼고 merge 는 Document 로 적용하므로, 섞여 붙은 항목은 그 Branch 를 타고
     * 남의 main 에 들어간다(대화가 고정한 Branch 와 사람이 화면에서 바꾼 Universe 가 갈릴 때).
     */
    public Long resolve(Long universeId, Long versionId) {
        if (versionId == null) {
            return activeMain(universeId).orElse(null);
        }
        if (universeId != null) {
            Long owner = layerVersionRepository.findById(versionId).map(LayerVersion::getUniverseId).orElse(null);
            if (owner != null && !owner.equals(universeId)) {
                throw new BusinessException(ExceptionMessage.INVALID_INPUT, "Branch " + versionId
                        + " 는 지금 고른 Universe 의 것이 아닙니다 — 그 Branch 의 Universe 로 돌아가거나 새 대화에서 다시 하세요.");
            }
        }
        return versionId;
    }
}
