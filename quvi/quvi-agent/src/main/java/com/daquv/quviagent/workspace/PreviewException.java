package com.daquv.quviagent.workspace;

/** 미리 볼 수 없는 까닭 — 화면은 {@link Reason#code()} 로 글을 고른다. */
public class PreviewException extends RuntimeException {

    public enum Reason {
        /** 미리 보는 형식이 아니다. */
        UNSUPPORTED("preview.unsupported"),
        /** 파일이 설정한 크기 상한을 넘는다. */
        TOO_LARGE("preview.tooLarge"),
        /** 파일은 작아도 여는 데 드는 시간·메모리·결과가 상한을 넘는다. */
        TOO_HEAVY("preview.tooHeavy"),
        LOCKED("preview.locked"),
        BROKEN("preview.broken"),
        /** 변환할 자리가 없고 뽑을 글도 없다. */
        UNAVAILABLE("preview.unavailable"),
        BUSY("preview.busy"),
        FAILED("preview.failed");

        private final String code;

        Reason(String code) {
            this.code = code;
        }

        public String code() {
            return code;
        }
    }

    private final Reason reason;

    public PreviewException(Reason reason, String message) {
        this(reason, message, null);
    }

    public PreviewException(Reason reason, String message, Throwable cause) {
        super(message, cause);
        this.reason = reason;
    }

    public Reason reason() {
        return reason;
    }
}
