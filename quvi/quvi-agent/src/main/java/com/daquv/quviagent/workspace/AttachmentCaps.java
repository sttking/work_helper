package com.daquv.quviagent.workspace;

/** 작업 공간이 지키는 첨부의 상한과, 첨부를 받고도 디스크에 남겨 둘 공간. 물을 때마다 지금의 설정을 답한다. 0 은 없다는 뜻이다. */
public interface AttachmentCaps {

    AttachmentCaps NONE = new Fixed(0, 0, 0, 0, 0, 0);

    /** 바뀌지 않는 상한. */
    record Fixed(long maxFileBytes, long maxMediaBytes, long minFreeBytes, long maxZipEntries, long maxZipBytes,
                 long maxPreviewBytes) implements AttachmentCaps {
    }

    /** 글·문서·그림 파일 하나. */
    long maxFileBytes();

    /** 동영상·소리 파일 하나. */
    long maxMediaBytes();

    long minFreeBytes();

    /** zip 하나에서 푸는 파일 수. */
    long maxZipEntries();

    /** zip 하나에서 푼 파일을 모두 더한 것. */
    long maxZipBytes();

    /** 내려받지 않고 보여 주는 파일 하나. */
    long maxPreviewBytes();
}
