package com.daquv.quvi.service.user;

import com.daquv.quvi.entity.User;
import com.daquv.quvi.repository.UserRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.Collection;
import java.util.Map;
import java.util.Objects;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * 화면에 사람을 이름으로 그리기 위한 userId → 이름. 이름이 없거나 userId 와 같은 계정, 지워진 계정은 싣지 않는다 —
 * 화면은 map 에 없는 userId 를 그대로 그린다.
 */
@Service
@RequiredArgsConstructor
public class UserNameService {

    private final UserRepository userRepository;

    /** null·빈 값은 건너뛴다. */
    @Transactional(readOnly = true)
    public Map<String, String> namesOf(Collection<String> userIds) {
        var ids = userIds.stream().filter(id -> id != null && !id.isBlank()).distinct().toList();
        if (ids.isEmpty()) {
            return Map.of();
        }
        return userRepository.findAllLiveById(ids).stream()
                .filter(u -> u.getUserNm() != null && !u.getUserNm().isBlank()
                        && !Objects.equals(u.getUserNm(), u.getUserId()))
                .collect(Collectors.toMap(User::getUserId, User::getUserNm, (a, b) -> a));
    }

    /**
     * null·빈 값이 아닌 userId 마다 값이 있다 — {@link #namesOf} 에 없으면 userId 자신이다. 공유물 소유자처럼
     * 이름 칸이 비면 안 되는 자리가 표면마다 규칙을 따로 들지 않게 여기 둔다.
     */
    @Transactional(readOnly = true)
    public Map<String, String> namesOrIds(Collection<String> userIds) {
        Map<String, String> names = namesOf(userIds);
        return userIds.stream().filter(id -> id != null && !id.isBlank()).distinct()
                .collect(Collectors.toMap(Function.identity(), id -> names.getOrDefault(id, id)));
    }
}
