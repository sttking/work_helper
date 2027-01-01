package com.daquv.quvi.fixture;

import org.springframework.beans.factory.NoSuchBeanDefinitionException;
import org.springframework.beans.factory.ObjectProvider;

/**
 * 조건부 bean 의 있음/없음을 단위 테스트에서 그대로 표현하는 {@link ObjectProvider} —
 * {@code quvi.query-guard.enabled=false} 처럼 {@code @ConditionalOnProperty} 로 미등록되는 협력자용.
 *
 * <p>{@code mock(ObjectProvider.class)} 대신 두는 이유: 제네릭이 지워져 unchecked 경고가 따라오고,
 * "없음"이 stub 의 기본 반환값에 기대는 형태가 되어 의도가 안 읽힌다.
 */
public final class BeanProviders {

    public static <T> ObjectProvider<T> absent() {
        return new Fixed<>(null);
    }

    public static <T> ObjectProvider<T> of(T bean) {
        return new Fixed<>(bean);
    }

    private BeanProviders() {
    }

    private record Fixed<T>(T bean) implements ObjectProvider<T> {

        @Override
        public T getObject() {
            if (bean == null) {
                throw new NoSuchBeanDefinitionException(Object.class);
            }
            return bean;
        }

        @Override
        public T getObject(Object... args) {
            return getObject();
        }

        @Override
        public T getIfAvailable() {
            return bean;
        }

        @Override
        public T getIfUnique() {
            return bean;
        }
    }
}
