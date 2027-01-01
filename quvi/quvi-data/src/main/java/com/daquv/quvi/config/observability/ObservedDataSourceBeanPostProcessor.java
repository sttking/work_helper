package com.daquv.quvi.config.observability;

import javax.sql.DataSource;

import org.springframework.beans.BeansException;
import org.springframework.beans.factory.config.BeanPostProcessor;
import org.springframework.stereotype.Component;

/**
 * auto-config 가 만든 앱 DataSource 를 {@link ObservedDataSource} 로 바꿔치기한다.
 *
 * <p>why BeanPostProcessor 인가: DataSource 를 직접 선언하는 {@code @Bean} 이 이 앱엔 없다. 계측을
 * 위해 하나 만들면 Hikari auto-config 의 프로퍼티 바인딩(yml 의 {@code spring.datasource.hikari.*})을
 * 통째로 우리가 떠안게 된다 — 감싸기만 하는 편이 되돌리기 쉽다.
 *
 * <p>함정: BPP 는 컨텍스트 극초기에 만들어져 다른 빈을 주입받을 수 없다. 임계값은 여기서 읽지 않고
 * {@link SlowLogProperties#active()} 로 런타임에 본다.
 */
@Component
public class ObservedDataSourceBeanPostProcessor implements BeanPostProcessor {

    /** auto-config 가 만드는 앱 DataSource 의 빈 이름. 고객 DB 풀은 스프링 밖이라 여기 오지 않는다. */
    private static final String APP_DATA_SOURCE = "dataSource";

    @Override
    public Object postProcessAfterInitialization(Object bean, String beanName) throws BeansException {
        if (!APP_DATA_SOURCE.equals(beanName) || bean instanceof ObservedDataSource) {
            return bean;
        }
        if (bean instanceof DataSource dataSource) {
            return new ObservedDataSource(dataSource);
        }
        return bean;
    }
}
