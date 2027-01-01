package com.daquv.quviagent.nativeapp;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.WebSocket;
import java.nio.ByteBuffer;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

class PeerChannelTest {

    private final CompletableFuture<WebSocket> questionSent = new CompletableFuture<>();
    private final WebSocket socket = mock(WebSocket.class);
    private WebSocket.Listener listener;

    // As the JDK's socket: one send at a time, a second one meanwhile is refused.
    private CompletableFuture<NetChannel> open() {
        when(socket.sendText(any(), anyBoolean())).thenReturn(questionSent);
        when(socket.sendBinary(any(), anyBoolean())).thenAnswer(i -> questionSent.isDone()
                ? CompletableFuture.completedFuture(socket)
                : CompletableFuture.failedFuture(new IllegalStateException("Send pending")));
        when(socket.sendClose(anyInt(), anyString())).thenReturn(CompletableFuture.completedFuture(socket));
        WebSocket.Builder builder = mock(WebSocket.Builder.class);
        when(builder.connectTimeout(any())).thenReturn(builder);
        when(builder.header(any(), any())).thenReturn(builder);
        when(builder.buildAsync(any(), any())).thenAnswer(i -> {
            listener = i.getArgument(1);
            listener.onOpen(socket);
            return CompletableFuture.completedFuture(socket);
        });
        HttpClient http = mock(HttpClient.class);
        when(http.newWebSocketBuilder()).thenReturn(builder);
        return PeerChannel.open(http, URI.create("ws://other/peer"), "key", new PeerChannel.Ask("maker", "db.corp", 5432, null, 1024));
    }

    @Test
    void anAnswerThatOvertakesTheEndOfItsQuestionsSendOpensNothingUntilTheSendIsOver() throws Exception {
        CompletableFuture<NetChannel> opened = open();

        listener.onText(socket, PeerChannel.OPENED, true);
        assertThat(opened).as("the socket would refuse the first bytes now").isNotDone();

        questionSent.complete(socket);
        opened.get(5, TimeUnit.SECONDS).write(new byte[] {1, 2, 3}, 0, 3);
        ArgumentCaptor<ByteBuffer> bytes = ArgumentCaptor.forClass(ByteBuffer.class);
        verify(socket).sendBinary(bytes.capture(), anyBoolean());
        assertThat(bytes.getValue()).isEqualTo(ByteBuffer.wrap(new byte[] {1, 2, 3}));
    }

    // The JDK's socket ends a send on the thread that makes the next one: a write there would wait for itself.
    @Test
    void whatWaitsForTheOpeningMayWriteAtOnceWithoutHoldingTheThreadThatEndsTheSend() throws Exception {
        CompletableFuture<Thread> wroteOn = open().thenApply(channel -> {
            try {
                channel.write(new byte[] {1}, 0, 1);
            } catch (IOException e) {
                throw new UncheckedIOException(e);
            }
            return Thread.currentThread();
        });
        listener.onText(socket, PeerChannel.OPENED, true);

        questionSent.complete(socket);

        assertThat(wroteOn.get(5, TimeUnit.SECONDS)).isNotSameAs(Thread.currentThread());
        verify(socket).sendBinary(any(), anyBoolean());
    }

    @Test
    void aQuestionThatCouldNotBeSentOpensNothingEvenWhenAnAnswerCame() {
        CompletableFuture<NetChannel> opened = open();
        listener.onText(socket, PeerChannel.OPENED, true);

        questionSent.completeExceptionally(new IllegalStateException("broken"));

        assertThat(opened).isCompletedExceptionally();
    }
}
