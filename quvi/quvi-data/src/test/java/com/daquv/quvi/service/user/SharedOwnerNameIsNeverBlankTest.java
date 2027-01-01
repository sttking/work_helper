package com.daquv.quvi.service.user;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.util.Arrays;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;

import com.daquv.quvi.entity.User;
import com.daquv.quvi.repository.UserRepository;

/**
 * Purpose: invariant — 공유물(저장 SQL·보고서) 목록의 소유자 칸은 비지 않는다. 이름이 있으면 이름, 이름이 없거나
 * 빈 계정과 지워진 계정은 userId 로 그린다. 두 목록이 이 한 규칙을 쓰므로 소유자 표기가 표면마다 갈리지 않는다.
 */
class SharedOwnerNameIsNeverBlankTest {

    private final UserRepository users = mock(UserRepository.class);
    private final UserNameService service = new UserNameService(users);

    @Test
    void everyOwnerGetsANameOrFallsBackToTheUserId() {
        when(users.findAllLiveById(anyCollection())).thenReturn(List.of(
                User.builder().userId("user1").userNm("앨리스").build(),
                User.builder().userId("user2").userNm(null).build(),
                User.builder().userId("user3").userNm(" ").build()));

        Map<String, String> names = service.namesOrIds(Arrays.asList("user1", "user2", "user3", "gone", "user1", null, ""));

        assertThat(names).containsExactlyInAnyOrderEntriesOf(Map.of(
                "user1", "앨리스",
                "user2", "user2",
                "user3", "user3",
                "gone", "gone"));
    }
}
