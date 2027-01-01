package com.daquv.quviweb.agent;

import java.io.IOException;
import java.net.ServerSocket;

/** Two free ports that differ: both are held while they are picked. Picked one after the other, the second can be the first again. */
record FreePorts(int first, int second) {

    static FreePorts pick() {
        try (ServerSocket a = new ServerSocket(0); ServerSocket b = new ServerSocket(0)) {
            return new FreePorts(a.getLocalPort(), b.getLocalPort());
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }
}
