package com.daquv.quvi.service.universe;

import com.daquv.quvi.service.universe.teardown.UniverseTeardownStep;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.config.BeanDefinition;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.ClassPathScanningCandidateComponentProvider;
import org.springframework.core.ResolvableType;
import org.springframework.core.type.filter.AssignableTypeFilter;
import org.springframework.util.ClassUtils;

import java.lang.reflect.Constructor;
import java.lang.reflect.Type;
import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Purpose: invariant — Universe 해체는 기능 flag 를 끈 배포에서도 그 기능이 켜졌던 시절에 쌓인 것을 지운다. 그래서 해체
 * 단계도, 단계가 받는 bean 도 flag 로 꺼지지 않는다 — 꺼진 bean 을 건너뛰면 신고 Issue 는 지워지고 그 신고자 쪽 행만
 * 남아, 다시 켰을 때 가리키는 Issue 가 없는 신고가 신고자 목록에 선다.
 *
 * <p>flag 를 끈 context 를 띄우는 대신 classpath 와 생성자를 본다 — 꺼진 조합마다 context 를 늘리지 않는다.
 *
 * Rule: ISS-C9
 */
class TeardownStepsDoNotDependOnFeatureFlagsTest {

    @Test
    void noTeardownStepOrItsDependencyIsGatedByAFeatureFlag() throws ClassNotFoundException {
        List<Class<?>> steps = steps();
        List<String> gated = new ArrayList<>();
        for (Class<?> step : steps) {
            if (step.isAnnotationPresent(ConditionalOnProperty.class)) {
                gated.add(step.getSimpleName());
            }
            for (Constructor<?> constructor : step.getDeclaredConstructors()) {
                for (Type parameter : constructor.getGenericParameterTypes()) {
                    Class<?> bean = beanType(parameter);
                    if (bean != null && bean.isAnnotationPresent(ConditionalOnProperty.class)) {
                        gated.add(step.getSimpleName() + " <- " + bean.getSimpleName());
                    }
                }
            }
        }

        assertThat(steps).as("해체 단계를 하나도 찾지 못하면 이 검사는 아무것도 잠그지 않는다").isNotEmpty();
        assertThat(gated)
                .as("flag 로 꺼지는 해체 단계·의존 — 꺼진 배포에서 켰던 시절의 행이 남는다. entity 는 늘 등록되니 entity 로 지운다")
                .isEmpty();
    }

    private static List<Class<?>> steps() throws ClassNotFoundException {
        ClassPathScanningCandidateComponentProvider scanner = new ClassPathScanningCandidateComponentProvider(false);
        scanner.addIncludeFilter(new AssignableTypeFilter(UniverseTeardownStep.class));
        List<Class<?>> steps = new ArrayList<>();
        for (BeanDefinition candidate : scanner.findCandidateComponents("com.daquv.quvi")) {
            steps.add(ClassUtils.forName(candidate.getBeanClassName(), null));
        }
        return steps;
    }

    // ObjectProvider<X> 로 받으면 X 가 꺼져도 기동은 통과하고 지우기만 조용히 건너뛴다 — 감싼 쪽이 아니라 X 를 본다.
    private static Class<?> beanType(Type parameter) {
        ResolvableType type = ResolvableType.forType(parameter);
        if (ObjectProvider.class.equals(type.resolve())) {
            return type.getGeneric(0).resolve();
        }
        return type.resolve();
    }
}
