package com.daquv.quvi.entity.converter;

import com.daquv.quvi.service.atrest.SecretCipher;
import jakarta.persistence.AttributeConverter;
import jakarta.persistence.Converter;

/**
 * DB-거주 비밀의 at-rest 암호화 converter — {@link SecretCipher}(AES-256-GCM) 를 JPA 컬럼에 투명 적용.
 *
 * <p>비밀 at-rest 취급 표준에서 DB-거주 비밀은 app-level
 * 암호화로 T1(DB 덤프 단독)·T3(내부자·DBA)·T4(백업 도난)를 막기로 한다. ⚠️ {@code db_user_pw} 의
 * 소비처가 여러 서비스로 흩어져 있어(연결 실행·연결 테스트·CRUD 경로) 서비스 레벨 명시 암호화
 * (MCP 패턴)로는 한 곳이라도 빠뜨리면 평문이 샌다 — 그래서 {@code @Convert} 로 read/write 를
 * 엔티티 경계에서 투명 처리한다. <b>소비처를 늘려도 자동으로 덮인다.</b>
 *
 * <p><b>점진 전환 + 회전 안전</b>: 기존 평문 행과 신규 암호문
 * 행이 한 컬럼에 공존한다. 판별은 {@link SecretCipher#MARKER} 로 한다 — <b>marker 있는데 복호 실패는
 * 키 회전/손상</b>이므로 fail-loud(예외 전파)한다. 이로써 마스터 키를 re-encrypt 없이 회전했을 때
 * old-key 암호문이 '평문 비번'으로 silent 하게 흘러 누출되는 함정을 막는다(MCP 와 동일하게 시끄럽게 실패).
 *
 * <p><b>열 수 없는 값은 읽는 자리에서 시끄럽게 실패한다</b> — 불러올 때는 그대로 두고({@link #convertToEntityAttribute}),
 * 평문을 소비처에 넘기는 {@link #requireOpen} 에서 던진다. 불러오는 자리에서 던지면 그 행을 불러오는 모든 길(목록·다른 칸 저장·
 * 새 비밀번호 입력)이 함께 막혀 고칠 길이 없다.
 *
 * <p>⚠️ <b>marker 없는 값은 평문으로 단정하지 않는다</b> — {@link SecretCipher#open} 이 복호를 먼저 시도하고
 * 실패해야 legacy 평문으로 보아 원문을 돌려준다. 이를 {@code return dbValue} 로 단순화하면 pre-marker 암호문이 그대로 새어 나간다.
 *
 * <p>Hibernate 가 no-arg 로 인스턴스화하므로 Spring 주입이 닿지 않는다 — {@link SecretCipher} 는
 * {@link DbSecretConverterInitializer} 가 기동 시 정적 홀더에 주입한다. 미초기화 상태에서 암호화가
 * 호출되면 평문 저장 대신 fail-closed 로 예외를 던진다.
 */
@Converter
public class DbSecretConverter implements AttributeConverter<String, String> {

    private static volatile SecretCipher cipher;

    /** 기동 시 {@link DbSecretConverterInitializer} 가 1회 주입. */
    static void setCipher(SecretCipher c) {
        cipher = c;
    }

    @Override
    public String convertToDatabaseColumn(String plaintext) {
        if (plaintext == null || plaintext.isEmpty()) {
            return plaintext;
        }
        return cipher().encrypt(plaintext);
    }

    @Override
    public String convertToEntityAttribute(String dbValue) {
        if (dbValue == null || dbValue.isEmpty()) {
            return dbValue;
        }
        SecretCipher c = cipher();
        try {
            return c.open(dbValue);
        } catch (IllegalStateException e) {
            // marker 있는 값이 열리지 않는 경우뿐이다(marker 없는 값은 open 이 원문을 돌려준다). 그대로 두고 읽는 자리에서 던진다.
            return dbValue;
        }
    }

    /** 컬럼에 저장된 값을 열지 않고 지금 키로 다시 봉인한다. 열 수 없는 값은 받은 그대로다({@link SecretCipher#reseal}). */
    public static String reseal(String stored) {
        return cipher().reseal(stored);
    }

    /**
     * 불러온 값을 소비처에 평문으로 넘긴다. 열 수 없는 marker 값이면 어느 키가 필요한지 말하며 던진다.
     * 평문 비밀번호가 marker 로 시작하는 경우는 열리지 않는 값과 가를 수 없어 같이 던진다.
     */
    public static String requireOpen(String loaded) {
        if (loaded == null || loaded.isEmpty() || !SecretCipher.isMarked(loaded)) {
            return loaded;
        }
        return cipher().decrypt(loaded);
    }

    private static SecretCipher cipher() {
        SecretCipher c = cipher;
        if (c == null) {
            // fail-closed — 평문을 그대로 저장하지 않는다.
            throw new IllegalStateException(
                    "DbSecretConverter: SecretCipher 미초기화 — DbSecretConverterInitializer 빈 등록 확인");
        }
        return c;
    }
}
