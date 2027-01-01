package com.daquv.quviagent.fixture;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * A port on 127.0.0.1 that refuses every connection until this JVM ends. It stays bound without listening: a port that was
 * opened and closed again is free, and a server of this JVM or of a test JVM running beside it can be given the same number.
 */
public final class RefusingPort {

    private static final List<Socket> HELD = new CopyOnWriteArrayList<>();

    private RefusingPort() {
    }

    public static int take() {
        try {
            Socket socket = new Socket();
            socket.bind(new InetSocketAddress("127.0.0.1", 0));
            HELD.add(socket);
            return socket.getLocalPort();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}
