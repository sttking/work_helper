package com.daquv.quviagent.voice;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.CompletionException;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

import com.daquv.quviagent.llm.gemini.GeminiLive;

/** 실시간 음성 모델에 한 번 붙어 짧은 말과 긴 말을 한 번씩 시켜 본다 — 저장하지 않고, 받은 소리는 길이만 센다. */
public final class VoiceTrial implements GeminiLive.Listener {

    /** 긴 말이 있어야 소리가 도중에 모자라는지 보인다. */
    private static final List<String> ASKS = List.of("Say one short greeting.",
            "Count aloud from one to ten, one number at a time.");
    private static final double BYTES_PER_MS = 2 * GeminiLive.OUTPUT_RATE / 1000.0;

    /**
     * @param message      거절되거나 끊긴 까닭 — 모델이나 중계가 한 말 그대로. 되면 null
     * @param firstSoundMs 말을 시킨 때부터 첫 소리까지, 차례마다
     * @param stalledMs    첫 소리부터 바로 틀었을 때 다음 소리를 기다리며 끊긴 시간의 합, 차례마다
     * @param usage        모델이 알려 온 토큰 수, 온 차례대로
     */
    public record Result(boolean ok, String model, String message, Long readyMs, List<Long> firstSoundMs,
                         List<Long> stalledMs, long soundMs, List<Usage> usage) {
    }

    public record Usage(int turn, int prompt, int response, int total) {
    }

    private enum Step { READY, TURN_END, CLOSED }

    private final BlockingQueue<Step> steps = new LinkedBlockingQueue<>();
    private final List<Long> firstSoundMs = new ArrayList<>();
    private final List<Long> stalledMs = new ArrayList<>();
    private final List<Usage> usage = new ArrayList<>();
    private long soundBytes;
    private long askedAt;
    /** 지금까지 온 소리를 다 튼 때. */
    private double playedUntilMs;
    private int turn;
    private String closedWith = "";

    private VoiceTrial() {
    }

    /** @param waitMs 연결, 받아들임, 답 하나마다 이만큼 기다린다 — 모델은 소리를 다 튼 때까지 차례의 끝을 늦추기도 한다 */
    static Result run(VoiceService voice, String model, String spoken, long waitMs) throws InterruptedException {
        VoiceTrial trial = new VoiceTrial();
        long start = System.nanoTime();
        Long readyMs = null;
        String failure;
        GeminiLive live = null;
        try {
            live = voice.open(model, new GeminiLive.Setup(null, spoken, List.of()), trial)
                    .get(waitMs, TimeUnit.MILLISECONDS);
            live.begin();
            failure = trial.await(Step.READY, waitMs);
            if (failure == null) {
                readyMs = since(start);
                for (int i = 0; i < ASKS.size() && failure == null; i++) {
                    trial.asked();
                    live.text(ASKS.get(i));
                    failure = trial.await(Step.TURN_END, waitMs);
                }
            }
        } catch (ExecutionException | CompletionException e) {
            failure = e.getCause() == null ? e.getClass().getSimpleName() : e.getCause().getMessage();
        } catch (TimeoutException e) {
            failure = "no connection within " + waitMs / 1000 + " s";
        } finally {
            if (live != null) {
                live.close();
            }
        }
        return trial.result(model, failure, readyMs);
    }

    private String await(Step wanted, long waitMs) throws InterruptedException {
        long start = System.nanoTime();
        while (true) {
            Step step = steps.poll(Math.max(0, waitMs - since(start)), TimeUnit.MILLISECONDS);
            if (step == null) {
                return (wanted == Step.READY ? "the model did not accept the connection" : "the model did not finish answering")
                        + " within " + waitMs / 1000 + " s";
            }
            if (step == wanted) {
                return null;
            }
            if (step == Step.CLOSED) {
                return closedReason();
            }
        }
    }

    private static long since(long start) {
        return TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - start);
    }

    private synchronized String closedReason() {
        return closedWith;
    }

    private synchronized void asked() {
        turn++;
        askedAt = System.nanoTime();
        playedUntilMs = 0;
    }

    private synchronized Result result(String model, String failure, Long readyMs) {
        String message = failure == null && soundBytes == 0 ? "the model answered without sound" : failure;
        return new Result(message == null, model, message, readyMs, List.copyOf(firstSoundMs),
                List.copyOf(stalledMs), (long) (soundBytes / BYTES_PER_MS), List.copyOf(usage));
    }

    @Override
    public void ready() {
        steps.add(Step.READY);
    }

    @Override
    public synchronized void audio(byte[] pcm) {
        double now = (System.nanoTime() - askedAt) / 1e6;
        if (firstSoundMs.size() < turn) {
            firstSoundMs.add((long) now);
            stalledMs.add(0L);
        } else if (now > playedUntilMs) {
            int last = stalledMs.size() - 1;
            stalledMs.set(last, stalledMs.get(last) + Math.round(now - playedUntilMs));
        }
        playedUntilMs = Math.max(now, playedUntilMs) + pcm.length / BYTES_PER_MS;
        soundBytes += pcm.length;
    }

    @Override
    public void turnEnd() {
        steps.add(Step.TURN_END);
    }

    @Override
    public synchronized void usage(int prompt, int response, int total) {
        usage.add(new Usage(turn, prompt, response, total));
    }

    @Override
    public synchronized void closed(int code, String reason) {
        closedWith = "closed with " + code + (reason.isEmpty() ? "" : ": " + reason);
        steps.add(Step.CLOSED);
    }

    @Override
    public void heard(String text) {
    }

    @Override
    public void said(String text) {
    }

    @Override
    public void toolCalls(List<GeminiLive.ToolCall> calls) {
    }

    @Override
    public void toolCallsCancelled(List<String> ids) {
    }

    @Override
    public void interrupted() {
    }

    @Override
    public void goAway(String timeLeft) {
    }
}
