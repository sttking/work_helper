package com.daquv.quviagent.nativeapp;

import java.io.IOException;
import java.io.InputStream;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;

/**
 * One TCP connection the person's desktop app opened from their PC for a conversation — bytes both ways, over the app's link.
 * The server and the PC see only bytes: whatever encrypts them (TLS) is made between this side's caller and the address.
 *
 * <p>Contract: {@link #input()} blocks until bytes arrive or the connection ends (then it reads -1). {@link #write} waits while
 * the link is backed up, so a writer is held back by a slow PC. The app's bytes have no flow control of their own on the
 * link, so more than {@code readCap} unread bytes end the connection — a bound on this process's memory, not a policy.
 */
public final class NetChannel implements AutoCloseable {

    /** What takes this connection's bytes toward the app. */
    interface Carrier {
        void send(int channel, byte[] bytes, int off, int len) throws IOException;

        /** The connection ended; {@code tellApp} when it was this side that ended it. */
        void release(int channel, boolean tellApp);
    }

    private static final byte[] END = new byte[0];
    private static final int MAX_FRAME_PAYLOAD = 64 * 1024;

    private final int channel;
    private final Carrier owner;
    private final long readCap;
    private final BlockingQueue<byte[]> arrived = new LinkedBlockingQueue<>();
    private final AtomicLong unread = new AtomicLong();
    private final AtomicBoolean ended = new AtomicBoolean();
    private final InputStream in = new InputStream() {
        private byte[] current = new byte[0];
        private int at;

        @Override
        public int read() throws IOException {
            byte[] one = new byte[1];
            int n = read(one, 0, 1);
            return n < 0 ? -1 : one[0] & 0xff;
        }

        @Override
        public int read(byte[] into, int off, int len) throws IOException {
            if (len == 0) {
                return 0;
            }
            while (at >= current.length) {
                try {
                    byte[] next = arrived.take();
                    if (next == END) {
                        arrived.add(END);
                        return -1;
                    }
                    unread.addAndGet(-next.length);
                    current = next;
                    at = 0;
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    throw new IOException("interrupted while reading the connection", e);
                }
            }
            int n = Math.min(len, current.length - at);
            System.arraycopy(current, at, into, off, n);
            at += n;
            return n;
        }

        @Override
        public void close() {
            NetChannel.this.close();
        }
    };

    NetChannel(int channel, Carrier owner, long readCap) {
        this.channel = channel;
        this.owner = owner;
        this.readCap = readCap;
    }

    /** The bytes the app sends; ends (-1) when the connection does. */
    public InputStream input() {
        return in;
    }

    /** Sends bytes toward the address. @throws IOException the connection or the link is gone */
    public void write(byte[] bytes, int off, int len) throws IOException {
        for (int sent = 0; sent < len; sent += MAX_FRAME_PAYLOAD) {
            if (ended.get()) {
                throw new IOException("the connection is closed");
            }
            owner.send(channel, bytes, off + sent, Math.min(MAX_FRAME_PAYLOAD, len - sent));
        }
    }

    public boolean isOpen() {
        return !ended.get();
    }

    /** Ends the connection from this side; the app is told to close its end. */
    @Override
    public void close() {
        if (ended.compareAndSet(false, true)) {
            arrived.add(END);
            owner.release(channel, true);
        }
    }

    /** The app's bytes for this connection. */
    void remoteData(byte[] bytes) {
        if (ended.get()) {
            return;
        }
        if (unread.addAndGet(bytes.length) > readCap) {
            close();
            return;
        }
        arrived.add(bytes);
    }

    /** The app closed it, or the link ended. */
    void remoteEnded() {
        if (ended.compareAndSet(false, true)) {
            arrived.add(END);
            owner.release(channel, false);
        }
    }
}
