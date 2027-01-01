package com.daquv.quviagent.relay;

import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * 사람이 확인 카드에서 바꿀 수 있는 값 — 카드가 기다리는 동안 그 카드를 낸 프로세스의 메모리에만 있다.
 *
 * <p>계약: 사람이 바꾼 값도 카드를 세울 때와 같은 검사를 지난다. 여러 스레드가 부른다.
 */
public interface CardEdits {

    /** 사람이 채워야만 승인할 수 있는 카드의 확인 id 의 머리 — 다른 프로세스가 빈 채로 승인받지 않게 id 만으로 안다. */
    String PREFIX = "conf-edit-";

    static boolean asks(String confirmationId) {
        return confirmationId != null && confirmationId.startsWith(PREFIX);
    }

    record Picture(byte[] bytes, String mediaType) {
    }

    /** 사람이 넣은 값을 받지 않는다 — 카드는 그대로 기다린다. */
    final class Refused extends RuntimeException {

        /** 카드에 고를 그림이 아직 없다. */
        public static final String PICTURE_MISSING = "confirmation.pictureMissing";
        /** 그림이 비었거나 상한보다 크다. */
        public static final String PICTURE_SIZE = "confirmation.pictureSize";
        /** 받는 형식의 그림이 아니다. */
        public static final String PICTURE_TYPE = "confirmation.pictureType";
        /** 바꾼 값이 이 쓰기가 받을 것이 아니다. 까닭은 {@link #getMessage()} 가 말한다. */
        public static final String VALUE = "confirmation.valueRefused";
        /** 바꾼 값이 카드에 없던 결과를 낳는다 — {@link #getMessage()} 를 읽고 같은 값으로 다시 승인하면 받는다. */
        public static final String READ_AGAIN = "confirmation.readAgain";

        private final String code;

        public Refused(String code, String message) {
            super(message);
            this.code = code;
        }

        public String code() {
            return code;
        }
    }

    boolean mustFill();

    /**
     * 사람이 올린 그림 — 같은 칸에 앞서 올린 것은 버린다.
     *
     * @return 이 그림을 결정에 실을 때 그 칸의 값
     * @throws Refused 그 칸이 그림을 받지 않거나 그림이 받아들일 것이 아니다
     */
    String put(String field, String fileName, byte[] bytes);

    /** 카드가 새 그림으로 내건 것 — 사람이 올린 것은 들지 않는다. */
    Optional<Picture> proposed(String field);

    /**
     * @param given 칸 이름 → 사람이 바꾼 값. 바꾸지 않은 칸은 없다
     * @return 이 값으로 쓸 때의 변경 목록
     * @throws Refused 이대로는 쓸 수 없다
     */
    List<ConfirmCard.Change> check(Map<String, Object> given);
}
