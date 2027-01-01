package com.daquv.quvi.service.workspace.shell;

import java.io.Writer;

/** 명령의 stdout·stderr. 한도를 넘는 쓰기는 run 을 멈추는 예외로 빠져나간다 — 삼키지 않는다. */
public final class ShellWriter extends Writer {

    private final ShellSink sink;

    ShellWriter(ShellSink sink) {
        this.sink = sink;
    }

    public void print(String text) {
        if (!text.isEmpty()) sink.write(text);
    }

    public void println(String line) {
        sink.write(line + "\n");
    }

    @Override
    public void write(char[] buf, int off, int len) {
        if (len > 0) sink.write(new String(buf, off, len));
    }

    @Override
    public void write(String text) {
        print(text);
    }

    @Override
    public void write(String text, int off, int len) {
        print(text.substring(off, off + len));
    }

    @Override
    public void write(int c) {
        sink.write(String.valueOf((char) c));
    }

    @Override
    public void flush() {
    }

    @Override
    public void close() {
    }
}
