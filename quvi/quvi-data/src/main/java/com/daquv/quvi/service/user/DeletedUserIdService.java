package com.daquv.quvi.service.user;

import com.daquv.quvi.repository.UserRepository;
import com.daquv.quvi.service.TextStoreService;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * 지워진 로그인 id 의 재사용 차단 — 사용자 id 를 키로 남은 데이터(보고서·저장된 SQL·대화 기록 등)를 같은 id 의 새 계정이
 * 승계하지 못하게 한다. 막힌 id 는 {@code deleted_at} 이 선 계정 행이다.
 *
 * <p>계약: 계정을 만드는 모든 경로가 {@link #requireReusable} 를 부른다 — 배포 설정이 id 를 정하는 부트스트랩 System Admin 만
 * 예외다. 행이 없는 id 를 역할 없는 가상 사용자로 세우는 신뢰 헤더·서명 링크 경로는 {@link #isBlocked} 로 그 id 를 거절한다.
 * 풀 수 있는 것은 System Admin 의 {@link #release} 뿐이다.
 */
@Service
@RequiredArgsConstructor
public class DeletedUserIdService {

    private final UserRepository userRepository;
    private final TextStoreService textStoreService;

    @Transactional(readOnly = true)
    public boolean isBlocked(String userId) {
        return userId != null && userRepository.existsByUserIdAndDeletedAtIsNotNull(userId);
    }
}
