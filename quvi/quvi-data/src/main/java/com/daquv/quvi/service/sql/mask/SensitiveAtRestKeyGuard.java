package com.daquv.quvi.service.sql.mask;

import com.daquv.quvi.entity.MaskLevel;
import com.daquv.quvi.entity.SemanticColumn;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.exception.ExceptionMessage;
import com.daquv.quvi.repository.SemanticColumnRepository;
import com.daquv.quvi.service.atrest.StoredValueCipher;

import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;

/**
 * 민감 컬럼이 하나라도 설정된 배포는 at-rest 키 없이 기동하지 못한다.
 *
 * <p>at-rest 암호화는 원래 켜고 끄는 <i>기능</i>이고 키가 없으면 평문으로 저장하며 정상 기동한다
 * (비밀의 at-rest 취급이 그렇다). <b>여기만 그 규칙을 뒤집는다</b> — 운영자가 "이 컬럼은 가려라"
 * 를 켜 두었는데 키가 없으면, 그 배포는 가려진다고 믿으면서 결과 행과 답변 문장을 평문으로 적는다.
 * 경고 로그로는 그 믿음이 깨지지 않는다(아무도 안 읽는다). 그래서 조용한 평문 대신 기동을 막는다.
 *
 * <p>Masking 을 쓰지 않는 배포는 아무것도 달라지지 않는다 — 검사가 통째로 no-op 이다.
 *
 * <p>기동 <b>완료 후</b>(ApplicationReadyEvent) 본다: 이 검사는 semantic column 표를 읽는데, 그 표는
 * Liquibase 가 만든다. 부팅 중에 보면 changelog 적용 순서에 기대게 된다.
 *
 * <p>앱이 떠 있는 동안에는 {@link #rejectIfRaised} 가 같은 상태를 막는다 — 닫힌 version 의 정의를 다시 살리는 쓰기
 * (main revert, Branch 변경 되돌리기, 지난 커밋에서 Branch 만들기, 닫힌 Branch 다시 열기)가 Hide from everyone 을 되살리면
 * 저장은 되고 다음 재기동이 서기 때문이다.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class SensitiveAtRestKeyGuard {

    private final SemanticColumnRepository columnRepository;
    private final StoredValueCipher storedValueCipher;

    @EventListener(ApplicationReadyEvent.class)
    public void refuseToRunWithoutKey() {
        if (storedValueCipher.keyPresent()
                || columnRepository.countSensitiveInLiveVersions() == 0) {
            return;
        }
        // 안내는 "화면에서 끄라" 가 아니라 DB 를 가리킨다 — 이 예외가 나면 앱이 뜨지 않아
        // Semantic Layer 화면에 닿을 수 없다. 닿을 수 없는 경로를 안내하면 운영자가 막힌다.
        throw new IllegalStateException(
                "Masking 대상 컬럼이 설정돼 있는데 at-rest 키가 없습니다. 이 상태로 두면 결과 행·답변 문장이"
                        + " 평문으로 저장됩니다. QUVI_AT_REST_KEY(base64 32B)를 주입하고 재기동하세요."
                        + " Masking 을 끄려면 DB 에서 다시 실행될 수 있는 Version(main·진행 중인 Branch·Pull Request 가"
                        + " 열린 Branch — quvi_layer_version.status 가 ACTIVE·PR_OPEN)의 quvi_semantic_column 중"
                        + " mask_level 이 HIDE_FROM_EVERYONE 인 행을 NONE 으로 내린 뒤 재기동하세요(닫힌 Version 은"
                        + " 그대로 둬도 됩니다. 앱이 뜨지 않으므로 화면에서는 끌 수 없습니다).");
    }

    /** 이 version 에서 Hide from everyone 인 semantic column 의 id. 키가 있는 배포는 묻지 않고 빈 집합이다. */
    public Set<Long> hiddenFromEveryone(Long versionId) {
        if (versionId == null || storedValueCipher.keyPresent()) {
            return Set.of();
        }
        List<MaskLevel> levels = Arrays.stream(MaskLevel.values()).filter(MaskLevel::masksRecords).toList();
        return new HashSet<>(columnRepository.findColumnIdsMaskedInVersion(versionId, levels));
    }

    /**
     * 키 없는 배포에서 {@code resultVersionId} 의 정의가 {@code hiddenBefore} 에 없던 Hide from everyone 컬럼을
     * 들면 거부한다. 내리는 쪽(전에 있던 것이 빠지는 것)은 거부하지 않는다.
     *
     * <p>계약: {@code resultVersionId} 는 쓰기 뒤 다시 실행될 수 있는 version 이 들 정의다 — 통째 복사면 쓰기 전에
     * 복사 원본을, 항목 단위 적용이면 쓰기 뒤에 그 version 을 넘긴다. 뒤의 경우 쓰기를 되돌리는 것은 호출자의
     * 트랜잭션이다. {@code hiddenBefore} 는 그 version 이 쓰기 전에 들던 것({@link #hiddenFromEveryone})이다.
     */
    public void rejectIfRaised(Long resultVersionId, Set<Long> hiddenBefore) {
        if (storedValueCipher.keyPresent()) {
            return;
        }
        List<Long> raised = hiddenFromEveryone(resultVersionId).stream()
                .filter(id -> !hiddenBefore.contains(id))
                .toList();
        if (raised.isEmpty()) {
            return;
        }
        List<String> names = columnRepository.findByVersionIdAndColumnIdIn(resultVersionId, raised).stream()
                .map(SemanticColumn::getName)
                .sorted()
                .toList();
        throw new BusinessException(ExceptionMessage.INVALID_INPUT,
                "Hide from everyone needs an at-rest encryption key, and this deployment has none."
                        + " This would bring it back on " + String.join(", ", names) + "."
                        + " Set QUVI_AT_REST_KEY (base64, 32 bytes) and restart first.");
    }
}
