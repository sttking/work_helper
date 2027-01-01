package com.daquv.quviagent.nativeapp;

import java.util.List;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;

import com.daquv.quviagent.nativeapp.NativeLinks.Device;
import com.daquv.quviagent.nativeapp.NativeLinks.NetTag;

/** The apps linked to the other instance while one replaces the other. A deployment of one instance has none. */
interface OtherLinks {

    OtherLinks NONE = new OtherLinks() {
        @Override
        public List<Device> devices(String userId) {
            return List.of();
        }

        @Override
        public Optional<CompletableFuture<NetChannel>> openNet(String userId, String host, int port, NetTag tag, long readCap) {
            return Optional.empty();
        }
    };

    /** The person's apps there, oldest first; empty too when that instance does not answer. */
    List<Device> devices(String userId);

    /** One connection through the person's app there; empty when no app of the person is. */
    Optional<CompletableFuture<NetChannel>> openNet(String userId, String host, int port, NetTag tag, long readCap);
}
