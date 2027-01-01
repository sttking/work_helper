package com.daquv.quvi.service.checkpoint;

import com.daquv.quvi.entity.TextStoreEntityType;
import com.daquv.quvi.fixture.UserFixtures;
import com.daquv.quvi.fixture.VersionItemLatestRows;
import com.daquv.quvi.repository.VersionItemLatestRepository;
import com.daquv.quvi.repository.DbSourceRepository;
import com.daquv.quvi.service.SettingService;
import com.daquv.quvi.service.TextStoreService;
import com.daquv.quvi.service.scheduler.LeaseService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.dao.QueryTimeoutException;
import org.springframework.security.core.context.SecurityContextHolder;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;

/**
 * Purpose: refactor-safety — Version 기록 중 text_store 쓰기가 DB 오류로 실패하면 그 오류가 그대로 올라간다. 직렬화 실패로
 * 감싸 이름을 바꾸면 조사하는 사람이 DB 대신 기록 내용을 본다.
 */
@DisplayName("Version 기록 — text_store 쓰기의 DB 오류는 직렬화 실패로 감싸지 않고 그대로 올라간다")
class CheckpointVersionWriteFailureTest {

    @AfterEach
    void clear() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void dbFailureOnWritePropagatesUnchanged() {
        TextStoreService text = mock(TextStoreService.class);
        VersionItemLatestRepository latest = VersionItemLatestRows.inMemory();
        QueryTimeoutException dbFailure = new QueryTimeoutException("lock timeout");
        doThrow(dbFailure).when(text).write(any(TextStoreEntityType.class), anyString(), anyString(), anyString());
        CheckpointVersionService versions = new CheckpointVersionService(text, latest, mock(SettingService.class),
                mock(DbSourceRepository.class), mock(LeaseService.class),
                Clock.fixed(Instant.parse("2026-11-01T00:00:00Z"), ZoneOffset.UTC));
        UserFixtures.setAuthentication(UserFixtures.createAdminUser(), UserFixtures.DEPLOYMENT_ADMIN_ROLES);

        assertThatThrownBy(() -> versions.record(VersionItem.of(VersionItemKind.TOOL_POLICY, "tool:a", "a"),
                null, Map.of("roles", List.of("A"))))
                .isSameAs(dbFailure);
    }
}
