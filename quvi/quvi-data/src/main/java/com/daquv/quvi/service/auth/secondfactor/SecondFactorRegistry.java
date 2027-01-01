package com.daquv.quvi.service.auth.secondfactor;

import org.springframework.stereotype.Component;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/** {@link SecondFactor} 빈들을 type 이름으로 찾는다. 같은 type 이 둘이면 기동에서 멈춘다. */
@Component
public class SecondFactorRegistry {

    private final Map<String, SecondFactor> byType = new LinkedHashMap<>();

    public SecondFactorRegistry(List<SecondFactor> factors) {
        for (SecondFactor factor : factors) {
            if (byType.put(factor.type(), factor) != null) {
                throw new IllegalStateException("2차 인증 수단 type 이 겹친다: " + factor.type());
            }
        }
    }

    public Optional<SecondFactor> find(String type) {
        return Optional.ofNullable(byType.get(type));
    }

    /** 새 등록에 기본으로 쓰는 수단. 지금은 TOTP 하나다. */
    public SecondFactor defaultFactor() {
        return byType.get(TotpSecondFactor.TYPE);
    }
}
