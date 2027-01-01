package com.daquv.quvi.entity.converter;

import com.daquv.quvi.service.atrest.SecretCipher;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.InitializingBean;
import org.springframework.stereotype.Component;

/**
 * {@link DbSecretConverter} 의 정적 {@link SecretCipher} 홀더를 기동 시 1회 채운다.
 *
 * <p>JPA AttributeConverter 는 Hibernate 가 no-arg 로 인스턴스화하여 Spring DI 가 닿지 않으므로,
 * Spring 이 관리하는 {@code SecretCipher} 를 정적 홀더로 건넨다. 이 빈이 초기화될 때(=컨텍스트
 * 기동 중) 주입되며, converter 의 변환 메서드는 실제 엔티티 read/write 시점(컨텍스트 기동 이후)에만
 * 호출되므로 항상 주입 이후에 동작한다.
 */
@Component
@RequiredArgsConstructor
public class DbSecretConverterInitializer implements InitializingBean {

    private final SecretCipher secretCipher;

    @Override
    public void afterPropertiesSet() {
        DbSecretConverter.setCipher(secretCipher);
    }
}
