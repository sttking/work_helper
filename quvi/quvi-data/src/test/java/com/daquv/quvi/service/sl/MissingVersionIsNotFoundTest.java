package com.daquv.quvi.service.sl;

import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.exception.ExceptionMessage;
import com.daquv.quvi.repository.LayerVersionRepository;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.when;

/**
 * Purpose: refactor-safety — 없는 versionId 로 main commit 여부를 물으면 NOT_FOUND 로 거절된다.
 * 같은 조회 실패가 서버 오류(500)로 새지 않고, 다른 version 조회와 같은 404 로 응답된다.
 */
@ExtendWith(MockitoExtension.class)
class MissingVersionIsNotFoundTest {

    @Mock private LayerVersionRepository versionRepository;
    @InjectMocks private SlVersionQueryService queryService;

    @Test
    void askingWhetherAMissingVersionIsAMainCommitIsNotFound() {
        when(versionRepository.findById(404L)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> queryService.isMainCommit(404L))
                .isInstanceOfSatisfying(BusinessException.class,
                        e -> assertThat(e.getExceptionMessage()).isEqualTo(ExceptionMessage.NOT_FOUND));
    }
}
