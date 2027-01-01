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

/**
 * 한 연결에서 여러 번 말하게 해, 목소리가 그대로인지 본다. 이름을 보내도 모델이 다른 목소리로 답하는 일이 있어, 이름이 받아들여졌는지로는 알 수 없고
 * 소리를 재야 안다. 소리는 저장하지 않고 돌려주지도 않는다 — 길이와 높이만 남긴다.
 */
public final class VoiceSteadiness implements GeminiLive.Listener {

    public static final int MOST = 12;
    /** 목소리 이름 자리에 이것을 주면 이름을 보내지 않는다. */
    public static final String UNNAMED = "-";

    /** @param language 비면 보내지 않는다. @param moves 첫 글 뒤의 글마다, 오래 이어진 대화가 그러듯 새 연결로 옮겨 이은 뒤에 말하게 한다 */
    public record Script(String instructions, List<String> say, String language, boolean moves) {
    }

    /** @param pitchHz 가운데 값, 말소리가 없었으면 null. @param lowHz·highHz 아래·위 십분의 일을 뺀 폭 */
    public record Spoken(String said, long ms, Integer pitchHz, Integer lowHz, Integer highHz) {
    }

    /** @param voice 모델에게 준 이름, 주지 않았으면 null. @param message 되지 않은 까닭, 되면 null — 그 전에 말한 것은 {@code spoken} 에 있다 */
    public record Result(boolean ok, String model, String voice, String message, List<Spoken> spoken) {
    }

    private enum Step { READY, TURN_END, RESUMABLE, CLOSED }

    private final BlockingQueue<Step> steps = new LinkedBlockingQueue<>();
    private VoicePitch pitch = new VoicePitch();
    private StringBuilder said = new StringBuilder();
    private long bytes;
    private String closedWith = "";
    /** 마지막에 한 말까지를 잇는 값, 아직 없으면 빈 글. */
    private String handle = "";

    private VoiceSteadiness() {
    }

    /** @param waitMs 연결, 받아들임, 답 하나마다 이만큼 기다린다 */
    static Result run(VoiceService service, String model, String voice, Script script, long waitMs)
            throws InterruptedException {
        VoiceSteadiness ear = new VoiceSteadiness();
        List<Spoken> spoken = new ArrayList<>();
        String failure;
        GeminiLive live = null;
        try {
            live = open(service, model, voice, script, script.moves() ? "" : null, ear, waitMs);
            failure = ear.await(Step.READY, waitMs);
            for (int i = 0; i < script.say().size() && failure == null; i++) {
                if (script.moves() && i > 0) {
                    failure = ear.handle().isEmpty() ? ear.await(Step.RESUMABLE, waitMs) : null;
                    if (failure != null) {
                        break;
                    }
                    String from = ear.handle();
                    live.close();
                    ear = new VoiceSteadiness();
                    live = open(service, model, voice, script, from, ear, waitMs);
                    failure = ear.await(Step.READY, waitMs);
                    if (failure != null) {
                        break;
                    }
                }
                live.text(script.say().get(i));
                failure = ear.await(Step.TURN_END, waitMs);
                if (failure == null) {
                    spoken.add(ear.taken());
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
        return new Result(failure == null, model, voice, failure, List.copyOf(spoken));
    }

    private static GeminiLive open(VoiceService service, String model, String voice, Script script, String resume,
                                   VoiceSteadiness ear, long waitMs)
            throws InterruptedException, ExecutionException, TimeoutException {
        GeminiLive live = service.open(model, new GeminiLive.Setup(script.instructions(), voice, List.of(), false,
                script.language(), resume), ear).get(waitMs, TimeUnit.MILLISECONDS);
        live.begin();
        return live;
    }

    private synchronized String handle() {
        return handle;
    }

    private String await(Step wanted, long waitMs) throws InterruptedException {
        long until = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(waitMs);
        while (true) {
            Step step = steps.poll(Math.max(0, until - System.nanoTime()), TimeUnit.NANOSECONDS);
            if (step == wanted) {
                return null;
            }
            if (step == null) {
                return switch (wanted) {
                    case READY -> "the model did not accept the connection";
                    case RESUMABLE -> "the model gave nothing to go on from on another connection";
                    default -> "the model did not finish speaking";
                } + " within " + waitMs / 1000 + " s";
            }
            if (step == Step.CLOSED) {
                synchronized (this) {
                    return closedWith;
                }
            }
        }
    }

    private synchronized Spoken taken() {
        VoicePitch.Range range = pitch.range();
        Spoken spoken = new Spoken(said.toString().strip(), bytes * 1000 / (2 * GeminiLive.OUTPUT_RATE),
                range == null ? null : range.hz(), range == null ? null : range.low(), range == null ? null : range.high());
        pitch = new VoicePitch();
        said = new StringBuilder();
        bytes = 0;
        return spoken;
    }

    @Override
    public void ready() {
        steps.add(Step.READY);
    }

    @Override
    public synchronized void audio(byte[] pcm) {
        pitch.hear(pcm);
        bytes += pcm.length;
        handle = "";
    }

    @Override
    public synchronized void said(String text) {
        said.append(text);
        handle = "";
    }

    @Override
    public void resumable(String given) {
        synchronized (this) {
            handle = given;
        }
        steps.add(Step.RESUMABLE);
    }

    @Override
    public void turnEnd() {
        steps.add(Step.TURN_END);
    }

    @Override
    public void closed(int code, String reason) {
        synchronized (this) {
            closedWith = "closed with " + code + (reason.isEmpty() ? "" : ": " + reason);
        }
        steps.add(Step.CLOSED);
    }

    @Override
    public void heard(String text) {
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

    @Override
    public void usage(int prompt, int response, int total) {
    }
}
