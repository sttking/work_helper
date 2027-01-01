package com.daquv.quviagent.llm.egress;

import org.springframework.beans.factory.config.BeanFactoryPostProcessor;
import org.springframework.beans.factory.config.ConfigurableListableBeanFactory;
import org.springframework.context.EnvironmentAware;
import org.springframework.core.env.Environment;
import org.springframework.stereotype.Component;

/**
 * {@code app.egress.insecure-tls} 를 Spring 밖에서 만들어지는 client 도 읽는 {@link EgressTls} 에 싣는 단일 바인딩.
 *
 * <p>함정: egress client 는 여러 bean 의 생성자가 저마다 만들고 그때 플래그를 읽는다. 보통 bean 의 {@code @PostConstruct} 로 바꾸면
 * 먼저 만들어진 client 는 꺼진 플래그로 굳는다 — 모든 bean 보다 먼저 도는 post processor 여야 한다.
 */
@Component
public class EgressTlsConfig implements BeanFactoryPostProcessor, EnvironmentAware {

    private Environment environment;

    @Override
    public void setEnvironment(Environment environment) {
        this.environment = environment;
    }

    @Override
    public void postProcessBeanFactory(ConfigurableListableBeanFactory beanFactory) {
        // boolean 으로 바인딩하면 Spring 이 1·yes·on 도 true 로 읽어, true 만 켜는 Dockerfile 의 기동 줄과 갈린다.
        boolean insecureTls = "true".equalsIgnoreCase(environment.getProperty("app.egress.insecure-tls"));
        EgressTls.configure(insecureTls);
        if (insecureTls) {
            // JDK 가 이 프로퍼티를 java.net.http 클래스 로드 시 1회 읽는다 — 어떤 egress client 보다 먼저 건다.
            EgressTls.applyHostnameBestEffort();
        }
    }
}
