package com.daquv.quvi.service.notification;

import java.nio.charset.StandardCharsets;

import org.springframework.stereotype.Component;

import com.daquv.quvi.entity.UniverseConfig;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.exception.ExceptionMessage;
import com.daquv.quvi.service.universe.UniverseConfigService;
import com.daquv.quvi.util.JsonMappers;
import com.fasterxml.jackson.databind.ObjectMapper;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

/**
 * Universe 의 메일 서식을 Universe 설정 행의 JSON 한 칸에 읽고 쓴다. 칸이 4000바이트라 직렬화한 값이 그 안이어야 한다 —
 * 자리별 500자 상한과 별개로 한글 font-family 가 쌓이면 바이트가 문자 수의 세 배까지 간다.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class NotificationMailStyleStore {

    static final int MAX_BYTES = 4000;
    private static final ObjectMapper MAPPER = JsonMappers.DEFAULT;

    private final UniverseConfigService universeConfig;

    /** @return 저장한 서식. 저장한 적 없거나 못 읽으면 null — 기본 서식이다 */
    public NotificationMailStyle load(Long universeId) {
        String json = universeConfig.rangeValue(universeId, UniverseConfig::getNotificationMailStyle);
        if (json == null || json.isBlank()) {
            return null;
        }
        try {
            return MAPPER.readValue(json, NotificationMailStyle.class);
        } catch (Exception e) {
            // 한 글자가 깨졌다고 알림이 막히면 안 된다 — 그 서식만 기본으로 떨어진다.
            log.warn("notification_mail_style 을 읽지 못해 기본 서식으로 보낸다: {}", e.getMessage());
            return null;
        }
    }

    /** 계약: 허용 목록 판정은 호출자가 끝냈다. 빈 서식이면 칸을 비운다. */
    public void save(Long universeId, NotificationMailStyle style) {
        if (style == null || style.isEmpty()) {
            universeConfig.writeNotificationMailStyle(universeId, null);
            return;
        }
        String json;
        try {
            json = MAPPER.writeValueAsString(style);
        } catch (Exception e) {
            throw new IllegalStateException("notification_mail_style 직렬화 실패", e);
        }
        if (json.getBytes(StandardCharsets.UTF_8).length > MAX_BYTES) {
            throw new BusinessException(ExceptionMessage.INVALID_INPUT,
                    "메일 서식 전체가 " + MAX_BYTES + "바이트까지 쓸 수 있습니다.");
        }
        universeConfig.writeNotificationMailStyle(universeId, json);
    }
}
