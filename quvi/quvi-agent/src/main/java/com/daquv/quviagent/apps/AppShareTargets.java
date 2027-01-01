package com.daquv.quviagent.apps;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;

import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/** 지정 공유(USERS)의 받는 사람 — 앱·계정마다 한 줄, 목록은 고른 순서다. 쓰기는 앱 줄을 잠근 트랜잭션 안에서 부른다. */
@Component
class AppShareTargets {

    private final QuringAppShareTargetRepository repository;

    AppShareTargets(QuringAppShareTargetRepository repository) {
        this.repository = repository;
    }

    @Transactional(readOnly = true)
    List<String> read(String appId) {
        return repository.findUserIds(appId);
    }

    /** 여러 앱을 한 번에 — 없는 앱은 빈 목록이다. */
    @Transactional(readOnly = true)
    Map<String, List<String>> readAll(List<String> appIds) {
        if (appIds.isEmpty()) {
            return Map.of();
        }
        Map<String, List<QuringAppShareTarget>> byApp = new LinkedHashMap<>();
        repository.findByAppIds(appIds).forEach(t -> byApp.computeIfAbsent(t.getAppId(), k -> new ArrayList<>()).add(t));
        Map<String, List<String>> out = new LinkedHashMap<>();
        for (String id : appIds) {
            out.put(id, byApp.getOrDefault(id, List.of()).stream()
                    .sorted(Comparator.comparingInt(QuringAppShareTarget::getSortOrder)
                            .thenComparing(QuringAppShareTarget::getUserId))
                    .map(QuringAppShareTarget::getUserId).toList());
        }
        return out;
    }

    /** 받는 사람을 {@code userIds} 로 바꾼다. */
    @Transactional
    void write(String appId, List<String> userIds) {
        repository.deleteByAppId(appId);
        int order = 0;
        for (String userId : new LinkedHashSet<>(userIds)) {
            repository.saveAndFlush(new QuringAppShareTarget(appId, userId, order++));
        }
    }

    @Transactional
    void clear(String appId) {
        repository.deleteByAppId(appId);
    }

    /** 이 계정을 받는 사람으로 둔 앱. */
    @Transactional(readOnly = true)
    List<String> appsSharedWith(String userId) {
        return repository.findAppIdsByUserId(userId);
    }

    @Transactional
    void remove(String appId, String userId) {
        repository.delete(appId, userId);
    }
}
