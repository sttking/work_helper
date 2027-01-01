package com.daquv.quvi.service.sl.columnlabel;

import com.daquv.quvi.entity.PromptStatus;
import com.daquv.quvi.entity.ColumnLabel;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.exception.ExceptionMessage;
import com.daquv.quvi.repository.ColumnLabelRepository;
import com.daquv.quvi.service.SettingService;
import com.daquv.quvi.service.sl.manifest.SemanticService;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

@Service
@RequiredArgsConstructor
public class ColumnLabelService {

    private final ColumnLabelRepository columnLabelRepository;
    private final SettingService settingService;

    /**
     * 라벨이 사는 Universe. <b>계약: {@code universeId} 는 null 이 아니다.</b>
     *
     * <p>라벨은 그 소스 스키마의 어휘라 Universe 없이는 뜻이 없다 — "전 배포 공통 기본 라벨" 같은
     * 것은 없다(column_label 은 Universe-scoped 칸에 앉는다). 옛 semantic table 의 전역 티어는
     * 여기서 표현 불가능하게 만들어 되살아나지 못하게 한다.
     */
    public record LabelScope(Long universeId) {
        public LabelScope {
            if (universeId == null) {
                throw new BusinessException(ExceptionMessage.NOT_FOUND,
                        "라벨 스코프를 정할 Universe 가 없다.");
            }
        }
    }

    /**
     * <p>계약: 행위자의 Universe 를 못 정하면 던진다. 조용히 전 배포 스코프로 넓히면 그 답이 다른
     * Universe 의 라벨을 읽고 쓰게 된다.
     */
    public LabelScope resolveScope(String userId) {
        if (userId == null) {
            throw new BusinessException(ExceptionMessage.NOT_FOUND,
                    "라벨 스코프를 정할 행위자가 없다.");
        }
        return new LabelScope(settingService.universeIdOf(userId));
    }

    /**
     * 한 Universe 안에 같은 컬럼의 ACTIVE 가 여럿이면 {@link ColumnLabel#PRECEDENCE} 로 고른다 —
     * domain 여럿이 한 Universe 로 합쳐진 배포에서 옛 스코프의 라벨들이 나란히 남았고,
     * 그걸 지우는 대신 고른다.
     *
     * <p>대소문자는 무시하고, 맵의 키는 {@link SemanticService#normalizeColumnKey} 로 정규화돼 있다 —
     * 결과 헤더 표기(ORDER_YM·order_ym)는 DBMS 가 정해서 저장된 표기와 어긋날 수 있다.
     */
    @Transactional(readOnly = true)
    public Map<String, ColumnLabel> findCachedLabels(List<String> columnNames, LabelScope scope) {
        Map<String, ColumnLabel> result = new LinkedHashMap<>();
        List<String> lowerNames = columnNames.stream()
                .filter(n -> n != null && !n.isBlank())
                .map(SemanticService::normalizeColumnKey)
                .distinct()
                .toList();
        if (lowerNames.isEmpty()) {
            return result;
        }
        for (ColumnLabel cl : columnLabelRepository.findByLowerColumnNameInAndUniverseIdAndStatus(
                lowerNames, scope.universeId(), PromptStatus.ACTIVE)) {
            result.merge(SemanticService.normalizeColumnKey(cl.getColumnName()), cl,
                    (kept, other) -> ColumnLabel.PRECEDENCE.compare(kept, other) >= 0 ? kept : other);
        }
        return result;
    }
}
