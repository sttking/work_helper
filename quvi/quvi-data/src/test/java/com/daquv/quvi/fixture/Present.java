package com.daquv.quvi.fixture;

/**
 * "준비 단계가 값을 만들어냈어야 한다"를 값을 돌려주면서 잠근다.
 *
 * <p>{@code assertThat(x).isNotNull()} 은 값을 돌려주지 않아 검사와 사용이 두 줄로 갈린다.
 * 그 사이에서 도구도 사람도 x 가 nullable 로 보인다. 여기서 한 줄로 합치고, null 이면
 * NPE 스택 대신 "무엇이 없었는지"를 남긴다.
 */
public final class Present {

    private Present() {
    }

    public static <T> T of(T value, String what) {
        if (value == null) {
            throw new AssertionError(what + " 가 null 이다 — 단언 이전 준비 단계가 깨졌다");
        }
        return value;
    }
}
