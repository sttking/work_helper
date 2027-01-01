package com.daquv.quviagent.llm.common;

/**
 * 현재 provider 혹은 모델이 이미지 입력을 지원하지 않는 경우 throw.
 * 사용자 요청에 이미지 파트가 포함됐으나 어댑터가 multimodal을 처리할 수 없을 때 발생.
 */
public class ImagesUnsupportedException extends LlmException {

    public ImagesUnsupportedException(String provider) {
        super("Provider '" + provider + "' does not support image input", provider);
    }

    public ImagesUnsupportedException(String provider, String detail) {
        super("Provider '" + provider + "' does not support image input: " + detail, provider);
    }
}
