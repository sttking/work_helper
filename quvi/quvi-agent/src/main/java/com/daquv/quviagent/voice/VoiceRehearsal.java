package com.daquv.quviagent.voice;

import java.io.ByteArrayOutputStream;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.CompletionException;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

import com.daquv.quviagent.llm.gemini.GeminiLive;
import com.daquv.quviagent.support.JsonMappers;

/**
 * 사람 없이 한 장면을 겪어 본다: 모델이 말하는 동안 누군가의 말이 들리면 무엇을 하는가. 들려줄 말도 같은 모델이 글에서 소리로 만든다.
 * 소리는 저장하지 않고 돌려주지도 않는다 — 길이와 때만 남긴다.
 */
public final class VoiceRehearsal {

    /**
     * @param instructions 모델이 받는 지시
     * @param begin        모델이 말을 시작하게 하는 글. 비면 말없이 듣고 있던 때를 본다
     * @param hear         그다음 들려줄 말
     * @param afterMs      첫 소리가 온 뒤 이만큼 지나 들려준다
     * @param keepsTalking 들리는 말이 모델이 하던 말을 끊지 않는다
     * @param tools        모델이 부를 수 있는 도구 — 불리면 되었다고만 답한다
     */
    public record Scene(String instructions, String begin, String hear, long afterMs, boolean keepsTalking,
                        List<GeminiLive.Tool> tools) {
    }

    /** @param at 들려준 말이 멎은 때부터의 ms(끝났다고 알리는 것은 그 뒤다) — 그 전이면 음수. @param ms 이어진 소리의 길이, 소리가 아니면 null */
    public record Event(long at, String what, String detail, Long ms) {
    }

    /** @param message 되지 않은 까닭, 되면 null. @param spoken 들려준 말을 모델이 실제로 읽은 글 */
    public record Result(boolean ok, String model, String message, String spoken, List<Event> events) {
    }

    private static final String READER = "Read the user's text aloud exactly as it is written, in its own language, "
            + "like a person talking. Say nothing else.";
    private static final int CHUNK_MS = 100;
    /** 말이 끝났다고 알리기 전의 조용한 동안 — 말의 시작과 끝을 부르는 쪽이 알릴 때 Gemini 의 문서가 이만큼은 두라고 한다. */
    private static final int SILENCE_MS = 500;
    private static final long QUIET_MS = 4_000;
    private static final long LONGEST_AFTER_MS = 15_000;

    private VoiceRehearsal() {
    }

    static Result run(VoiceService voice, String model, String spokenBy, Scene scene, long waitMs) throws InterruptedException {
        Ear reader = new Ear();
        String failure = reader.open(voice, model, new GeminiLive.Setup(READER, spokenBy, List.of()), waitMs);
        if (failure == null) {
            reader.live.text(scene.hear());
            failure = reader.waitFor(reader.turnEnded, waitMs, "the words to be heard were not spoken");
        }
        reader.close();
        String spoken = reader.words();
        if (failure != null) {
            return new Result(false, model, failure, spoken, List.of());
        }
        byte[] heard = toInputRate(reader.sound());

        Ear ear = new Ear();
        failure = ear.open(voice, model, new GeminiLive.Setup(scene.instructions(), spokenBy, scene.tools(),
                scene.keepsTalking(), null), waitMs);
        try {
            if (failure == null && !scene.begin().isBlank()) {
                ear.live.text(scene.begin());
                failure = ear.waitFor(ear.firstSound, waitMs, "the model did not begin to speak");
                Thread.sleep(failure == null ? scene.afterMs() : 0);
            }
            if (failure == null) {
                ear.hear(heard, new byte[GeminiLive.INPUT_RATE * 2 * SILENCE_MS / 1000]);
                ear.waitUntilQuiet();
                failure = ear.refusal();
            }
        } finally {
            ear.close();
        }
        return new Result(failure == null, model, failure, spoken, ear.events());
    }

    /** 24kHz → 16kHz. 표본 셋을 둘로 — 말뜻을 듣는 데는 이것으로 넉넉하다. */
    static byte[] toInputRate(byte[] pcm) {
        int groups = pcm.length / 6;
        byte[] out = new byte[groups * 4];
        for (int g = 0; g < groups; g++) {
            int a = sample(pcm, g * 3);
            int b = sample(pcm, g * 3 + 1);
            int c = sample(pcm, g * 3 + 2);
            put(out, g * 2, (2 * a + b) / 3);
            put(out, g * 2 + 1, (b + 2 * c) / 3);
        }
        return out;
    }

    private static int sample(byte[] pcm, int i) {
        return (short) ((pcm[2 * i] & 0xff) | (pcm[2 * i + 1] << 8));
    }

    private static void put(byte[] pcm, int i, int value) {
        pcm[2 * i] = (byte) value;
        pcm[2 * i + 1] = (byte) (value >> 8);
    }

    private static final class Ear implements GeminiLive.Listener {

        final CountDownLatch ready = new CountDownLatch(1);
        final CountDownLatch firstSound = new CountDownLatch(1);
        final CountDownLatch turnEnded = new CountDownLatch(1);
        private final CountDownLatch over = new CountDownLatch(1);
        private final ByteArrayOutputStream sound = new ByteArrayOutputStream();
        private final StringBuilder words = new StringBuilder();
        private final List<Event> events = new ArrayList<>();
        private final long start = System.nanoTime();
        private long spokenEnd;
        private long lastAt;
        private String refusal;
        volatile GeminiLive live;

        String open(VoiceService voice, String model, GeminiLive.Setup setup, long waitMs) throws InterruptedException {
            try {
                live = voice.open(model, setup, this).get(waitMs, TimeUnit.MILLISECONDS);
            } catch (ExecutionException | CompletionException e) {
                return e.getCause() == null ? e.getClass().getSimpleName() : e.getCause().getMessage();
            } catch (TimeoutException e) {
                return "no connection within " + waitMs / 1000 + " s";
            }
            live.begin();
            return waitFor(ready, waitMs, "the model did not accept the connection");
        }

        String waitFor(CountDownLatch step, long waitMs, String otherwise) throws InterruptedException {
            long until = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(waitMs);
            while (!step.await(50, TimeUnit.MILLISECONDS)) {
                if (over.getCount() == 0) {
                    return refusal();
                }
                if (System.nanoTime() > until) {
                    return otherwise + " within " + waitMs / 1000 + " s";
                }
            }
            return null;
        }

        // 마이크처럼 제 빠르기로 보낸다 — 한꺼번에 주면 모델이 듣는 시간이 답 시간에서 빠진다.
        void hear(byte[] words, byte[] silence) throws InterruptedException {
            add("speechStart", null, null);
            live.speechStart();
            stream(words);
            synchronized (this) {
                spokenEnd = now();
            }
            add("speechStop", null, null);
            stream(silence);
            // 알리기 전에 적는다 — 모델은 알리는 일이 끝나기 전에도 답할 수 있다.
            add("speechEnd", null, null);
            live.speechEnd();
        }

        private void stream(byte[] pcm) throws InterruptedException {
            int chunk = GeminiLive.INPUT_RATE * 2 * CHUNK_MS / 1000;
            long begun = System.nanoTime();
            for (int at = 0, n = 1; at < pcm.length; at += chunk, n++) {
                live.audio(Arrays.copyOfRange(pcm, at, Math.min(pcm.length, at + chunk)));
                long ahead = n * (long) CHUNK_MS - TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - begun);
                Thread.sleep(Math.max(0, ahead));
            }
        }

        void waitUntilQuiet() throws InterruptedException {
            long until = now() + LONGEST_AFTER_MS;
            while (now() < until && !over.await(100, TimeUnit.MILLISECONDS)) {
                synchronized (this) {
                    if (now() - lastAt > QUIET_MS) {
                        return;
                    }
                }
            }
        }

        private long now() {
            return TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - start);
        }

        // 잇달아 온 소리와 글은 한 줄로 잇는다.
        private synchronized void add(String what, String detail, Long ms) {
            lastAt = now();
            Event last = events.isEmpty() ? null : events.get(events.size() - 1);
            if (last != null && last.what().equals(what) && (ms != null || "said".equals(what) || "heard".equals(what))) {
                events.set(events.size() - 1, new Event(last.at(), what,
                        detail == null ? null : last.detail() + detail, ms == null ? null : last.ms() + ms));
                return;
            }
            events.add(new Event(lastAt, what, detail, ms));
        }

        synchronized List<Event> events() {
            return events.stream().map(e -> new Event(e.at() - spokenEnd, e.what(), e.detail(), e.ms())).toList();
        }

        synchronized byte[] sound() {
            return sound.toByteArray();
        }

        synchronized String words() {
            return words.toString().strip();
        }

        synchronized String refusal() {
            return refusal;
        }

        void close() {
            if (live != null) {
                live.close();
            }
        }

        @Override
        public void ready() {
            ready.countDown();
        }

        @Override
        public void audio(byte[] pcm) {
            synchronized (this) {
                sound.writeBytes(pcm);
            }
            add("sound", null, pcm.length * 1000L / (2 * GeminiLive.OUTPUT_RATE));
            firstSound.countDown();
        }

        @Override
        public void heard(String text) {
            add("heard", text, null);
        }

        @Override
        public void said(String text) {
            synchronized (this) {
                words.append(text);
            }
            add("said", text, null);
        }

        @Override
        public void toolCalls(List<GeminiLive.ToolCall> calls) {
            for (GeminiLive.ToolCall call : calls) {
                add("toolCall", call.name() + " " + call.args(), null);
                live.toolResult(call.id(), call.name(), JsonMappers.DEFAULT.createObjectNode().put("ok", true),
                        GeminiLive.Scheduling.SILENT);
            }
        }

        @Override
        public void toolCallsCancelled(List<String> ids) {
            add("toolCancelled", null, null);
        }

        @Override
        public void interrupted() {
            add("interrupted", null, null);
        }

        @Override
        public void turnEnd() {
            add("turnEnd", null, null);
            turnEnded.countDown();
        }

        @Override
        public void goAway(String timeLeft) {
        }

        @Override
        public void usage(int prompt, int response, int total) {
            add("usage", prompt + "+" + response + "=" + total, null);
        }

        @Override
        public void closed(int code, String reason) {
            synchronized (this) {
                refusal = "closed with " + code + (reason.isEmpty() ? "" : ": " + reason);
            }
            over.countDown();
        }
    }
}
