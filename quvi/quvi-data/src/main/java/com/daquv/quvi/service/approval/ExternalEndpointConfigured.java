package com.daquv.quvi.service.approval;

import org.springframework.context.annotation.Condition;
import org.springframework.context.annotation.ConditionContext;
import org.springframework.core.type.AnnotatedTypeMetadata;
import org.springframework.util.StringUtils;

/**
 * 이 배포가 바깥 승인 주소를 설정했는가 — 주소가 비어 있지 않을 때만 켜진다. {@code @ConditionalOnProperty} 는 쓰지 않는다: 빈 문자열
 * 값도 "있음" 으로 읽어 주소 없이 바깥 승인이 켜진다.
 */
final class ExternalEndpointConfigured {

    static final String URL_PROPERTY = "quvi.approval.external.url";

    private ExternalEndpointConfigured() {
    }

    static boolean in(ConditionContext context) {
        return StringUtils.hasText(context.getEnvironment().getProperty(URL_PROPERTY));
    }

    /** 주소가 설정된 배포 — 바깥으로 보내고, 받고, 묻는 빈이 선다. */
    static final class Present implements Condition {
        @Override
        public boolean matches(ConditionContext context, AnnotatedTypeMetadata metadata) {
            return in(context);
        }
    }

    /** 주소가 없는 배포 — 아무것도 보내지 않는 문이 선다. */
    static final class Absent implements Condition {
        @Override
        public boolean matches(ConditionContext context, AnnotatedTypeMetadata metadata) {
            return !in(context);
        }
    }
}
