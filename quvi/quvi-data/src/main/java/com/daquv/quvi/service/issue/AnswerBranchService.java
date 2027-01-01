package com.daquv.quvi.service.issue;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.daquv.quvi.dto.issue.AnswerBranch;
import com.daquv.quvi.entity.AnswerBranchPointer;
import com.daquv.quvi.entity.LayerVersion;
import com.daquv.quvi.entity.LayerVersionStatus;
import com.daquv.quvi.entity.TextStoreEntityType;
import com.daquv.quvi.repository.AnswerBranchPointerRepository;
import com.daquv.quvi.repository.LayerVersionRepository;
import com.daquv.quvi.repository.UniverseRepository;
import com.daquv.quvi.service.TextStoreService;
import com.daquv.quvi.service.user.UserDeletionParticipant;
import com.daquv.quvi.service.user.UserNameService;

import lombok.RequiredArgsConstructor;

/** 사람마다 그 사람의 답을 agent 가 고쳐 온 Branch 를 기억한다 — Universe·사람마다 한 행. */
@Service
@RequiredArgsConstructor
public class AnswerBranchService implements UserDeletionParticipant {

    private final TextStoreService textStoreService;
    private final AnswerBranchPointerRepository pointerRepository;
    private final LayerVersionRepository versionRepository;
    private final UserNameService userNames;
    private final UniverseRepository universeRepository;

    /** 없으면 null — 열린 Branch 인지는 부르는 쪽이 본다. */
    @Transactional(readOnly = true)
    public Long remembered(Long universeId, String userId) {
        // 대소문자를 가리지 않는 collation 에서는 다른 표기의 id 행도 찾힌다 — 정확히 이 사람의 것만 쓴다.
        return pointerRepository.findByUniverseIdAndUserId(universeId, userId)
                .filter(p -> p.getUserId().equals(userId)).map(AnswerBranchPointer::getVersionId).orElse(null);
    }

    // 바깥 트랜잭션을 두지 않는다 — 기본키에 걸린 INSERT 가 트랜잭션을 망가뜨리면 다시 쓰는 UPDATE 도 못 한다.
    public void remember(Long universeId, String userId, Long versionId) {
        if (pointerRepository.point(universeId, userId, versionId) > 0) {
            return;
        }
        try {
            pointerRepository.insert(universeId, userId, versionId);
        } catch (DataIntegrityViolationException raced) {
            // 같은 사람의 답이 두 instance 에서 함께 처음 Branch 를 기억하면 늦은 쪽의 INSERT 가 기본키에 걸린다 — 마지막 선택이 이기게 다시 쓴다.
            pointerRepository.point(universeId, userId, versionId);
        }
    }

    /**
     * 답할 때 고를 수 있는 Branch — 이 Universe 의 열린 Branch, 그 사람의 Branch 가 먼저. 그 Branch 가 닫혔으면 목록에 없다.
     */
    @Transactional(readOnly = true)
    public List<AnswerBranch> choices(Long universeId, String userId) {
        Long mine = remembered(universeId, userId);
        List<LayerVersion> open = versionRepository.findByUniverseIdAndBranchNameNotAndStatusOrderByCreatedAtDesc(
                universeId, LayerVersion.MAIN_BRANCH_NAME, LayerVersionStatus.ACTIVE);
        Map<String, String> names = userNames.namesOf(open.stream().map(LayerVersion::getCreatedBy).toList());
        List<AnswerBranch> out = new ArrayList<>();
        for (LayerVersion v : open) {
            AnswerBranch b = new AnswerBranch(v.getVersionId(), v.getBranchName(), v.getCreatedBy(),
                    v.getCreatedBy() == null ? null : names.get(v.getCreatedBy()), v.getVersionId().equals(mine));
            if (b.mine()) {
                out.add(0, b);
            } else {
                out.add(b);
            }
        }
        return out;
    }

    /** 해체 요약 — 그 Universe 에서 Branch 를 기억해 둔 사람 수. */
    @Transactional(readOnly = true)
    public long rememberedCount(Long universeId) {
        return pointerRepository.countByUniverseId(universeId);
    }

    /** 해체 — 그 Universe 사람들의 Branch 기억을 지운다. 기동 변환이 아직 옮기지 못한 옛 칸과 아무도 읽지 않는 옛 Universe 칸도 함께. */
    @Transactional
    public void deleteUniverse(Long universeId) {
        pointerRepository.clearUniverse(universeId);
        textStoreService.deleteByEntity(TextStoreEntityType.SURVEY, String.valueOf(universeId));
        textStoreService.deleteByEntityIdPrefix(TextStoreEntityType.SURVEY, universeId + ":");
    }

    /** 계정을 지울 때 — Universe 마다 기억한 Branch. 기동 변환이 아직 옮기지 못한 옛 칸은 정확한 id 로 지운다. */
    @Override
    public void purgeForUserDeletion(String userId) {
        pointerRepository.findByUserId(userId).stream()
                .filter(p -> p.getUserId().equals(userId))
                .forEach(p -> pointerRepository.clear(p.getUniverseId(), p.getUserId()));
        List<String> keys = universeRepository.findAll().stream().map(u -> key(u.getUniverseId(), userId)).toList();
        if (!keys.isEmpty()) {
            textStoreService.deleteByEntityIds(TextStoreEntityType.SURVEY, keys);
        }
    }

    private static String key(Long universeId, String userId) {
        return universeId + ":" + userId;
    }
}
