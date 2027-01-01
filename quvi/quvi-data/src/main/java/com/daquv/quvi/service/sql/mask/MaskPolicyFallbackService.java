package com.daquv.quvi.service.sql.mask;

import com.daquv.quvi.entity.LayerVersion;
import com.daquv.quvi.entity.UniverseSource;
import com.daquv.quvi.entity.UniverseSourceKind;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.exception.ExceptionMessage;
import com.daquv.quvi.repository.LayerVersionRepository;
import com.daquv.quvi.repository.UniverseSourceRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Fallback Policy Name — 결과 컬럼 하나에 정책이 다른 원본이 섞여 정책명을 하나로 정할 수 없을 때 API 응답에 싣는
 * 이름. 고객사가 정하는 이름이라 자유 입력이다.
 *
 * <p>DB Source 자리(binding)마다 하나다(binding 행의 컬럼) — SL version 을 따라가지 않아 branch·병합을 타지 않는다.
 * manifest 에 싣지 않고 판정마다 여기서 읽는다: manifest 캐시는 인스턴스마다 따로라, 실으면 이중화 배포에서 저장을 받지 않은
 * 인스턴스가 옛 이름을 계속 낸다.
 */
@Service
@RequiredArgsConstructor
public class MaskPolicyFallbackService {

    private final LayerVersionRepository versionRepository;
    private final UniverseSourceRepository universeSourceRepository;

    /** 이 DB Source 자리의 Fallback Policy Name. 없으면 null. */
    @Transactional(readOnly = true)
    public String read(Long universeSourceId) {
        if (universeSourceId == null) {
            return null;
        }
        String value = universeSourceRepository.findById(universeSourceId)
                .map(UniverseSource::getMaskPolicyFallbackName).orElse(null);
        return value == null || value.isBlank() ? null : value;
    }

    /** 이 version 의 Universe 가 묶은 DB Source 자리마다 {@code {universeSourceId, name}} — 이름이 없으면 null. */
    @Transactional(readOnly = true)
    public List<Map<String, Object>> readForVersion(Long versionId) {
        List<Map<String, Object>> out = new ArrayList<>();
        for (UniverseSource binding : dbBindingsOf(versionId)) {
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("universeSourceId", binding.getUniverseSourceId());
            String name = binding.getMaskPolicyFallbackName();
            row.put("name", name == null || name.isBlank() ? null : name);
            out.add(row);
        }
        return out;
    }

    /** 빈 값이면 지운다. 다음 판정부터 모든 인스턴스가 새 이름을 읽는다. */
    @Transactional
    public String writeForVersion(Long versionId, Long universeSourceId, String raw) {
        UniverseSource bound = universeSourceId == null ? null : dbBindingsOf(versionId).stream()
                .filter(binding -> universeSourceId.equals(binding.getUniverseSourceId())).findFirst().orElse(null);
        if (bound == null) {
            throw new BusinessException(ExceptionMessage.INVALID_INPUT, "이 Version 의 DB Source 가 아닙니다.");
        }
        String name;
        try {
            name = MaskPolicyName.normalize(raw == null ? "" : raw);
        } catch (IllegalArgumentException e) {
            throw new BusinessException(ExceptionMessage.INVALID_INPUT, e.getMessage());
        }
        bound.nameMaskPolicyFallback(name.isEmpty() ? null : name);
        universeSourceRepository.save(bound);
        return name.isEmpty() ? null : name;
    }

    private List<UniverseSource> dbBindingsOf(Long versionId) {
        Long universeId = versionId == null ? null
                : versionRepository.findById(versionId).map(LayerVersion::getUniverseId).orElse(null);
        if (universeId == null) {
            return List.of();
        }
        return universeSourceRepository.findByUniverseIdAndSourceKindOrderByUniverseSourceIdAsc(
                universeId, UniverseSourceKind.DB);
    }
}
