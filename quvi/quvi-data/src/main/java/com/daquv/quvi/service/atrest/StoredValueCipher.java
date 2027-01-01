package com.daquv.quvi.service.atrest;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

/**
 * 원본을 <b>나중에 되읽는 in-process 독자</b>가 있는 저장물의 at-rest 봉투 — node state, 결과 행, 답변 문장.
 *
 * <p>왜 가리지 않고 at-rest 암호화하는가: 재개는 node state 를, 채점은 결과 행을 원본으로 읽어야 성립한다. 되읽을
 * 독자가 없는 기록(LLM 입출력·로그)만 별표로 굳힌다. 사람에게 나가는 자리는 복호화한 값이 아니라
 * 가린 값을 낸다 — 그건 출구의 일이고 이 봉투의 일이 아니다.
 *
 * <p>키는 비밀의 at-rest 취급이 쓰는 단일 마스터 키를 그대로 쓴다 — 여기서 새 키를 만들지 않는다.
 *
 * <p><b>읽기는 marker 로 갈린다.</b> 이미 배포된 DB 에는 평문 행이 있고 그것은 그대로 읽어야 한다.
 * 그리고 <b>복호 실패는 예외가 아니라 {@code null}</b> 이다 — 키가 바뀐 배포에서 예외를 던지면
 * 그 Workflow 의 화면·재개가 통째로 막히는데, 못 읽는 것은 그 값 하나뿐이다.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class StoredValueCipher {

    private final SecretCipher secretCipher;

    /** 저장 직전. 키가 없으면 입력 그대로(암호화는 켜고 끄는 기능이다). */
    public String seal(String plaintext) {
        return plaintext == null || plaintext.isEmpty() ? plaintext : secretCipher.encrypt(plaintext);
    }

    /**
     * 읽을 때. marker 없는 값은 이 축이 생기기 전에 적힌 평문이므로 그대로 돌려준다.
     *
     * @return 평문. <b>복호 실패 시 {@code null}</b> — 호출자가 "못 읽는 값 하나"로 degrade 한다.
     */
    public String open(String stored) {
        if (!SecretCipher.isMarked(stored)) {
            return stored;
        }
        try {
            return secretCipher.decrypt(stored);
        } catch (RuntimeException e) {
            log.warn("[at-rest] 저장물 복호화 실패 — 키가 바뀌었거나 값이 손상됐다: {}", e.toString());
            return null;
        }
    }

    /** 이 배포가 at-rest 키를 들고 있는가. 기동 가드가 읽는다. */
    public boolean keyPresent() {
        return secretCipher.isEnabled();
    }
}
