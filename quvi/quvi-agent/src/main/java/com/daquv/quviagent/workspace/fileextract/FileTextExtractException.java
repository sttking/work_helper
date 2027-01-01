package com.daquv.quviagent.workspace.fileextract;

/** 파일을 읽지 못했다. "읽었는데 내용이 없다"({@code extracted=false})와 구별된다. */
public class FileTextExtractException extends RuntimeException {

    public FileTextExtractException(String message, Throwable cause) {
        super(message, cause);
    }
}
