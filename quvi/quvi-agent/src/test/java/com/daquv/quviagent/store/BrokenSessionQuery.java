package com.daquv.quviagent.store;

import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Proxy;

import org.springframework.beans.factory.config.BeanPostProcessor;
import org.springframework.dao.TransientDataAccessResourceException;

/** 대화의 저장소에서 이름을 댄 질의 하나를 DB 의 잠깐의 실패로 끝낸다. */
public final class BrokenSessionQuery implements BeanPostProcessor {

    public static final RuntimeException FAULT = new TransientDataAccessResourceException("the connection was lost");

    /** {@link QuringSessionRepository} 의 method 이름. null 이면 아무것도 막지 않는다. */
    public volatile String query;

    @Override
    public Object postProcessAfterInitialization(Object bean, String beanName) {
        if (!(bean instanceof QuringSessionRepository)) {
            return bean;
        }
        return Proxy.newProxyInstance(QuringSessionRepository.class.getClassLoader(),
                new Class<?>[] {QuringSessionRepository.class}, (proxy, method, args) -> {
                    if (method.getName().equals(query)) {
                        throw FAULT;
                    }
                    try {
                        return method.invoke(bean, args);
                    } catch (InvocationTargetException e) {
                        throw e.getCause();
                    }
                });
    }
}
