package com.daquv.quviagent.nativeapp;

import java.util.Optional;

import org.springframework.stereotype.Component;

import com.daquv.quviagent.coordination.AgentInstance;
import com.daquv.quviagent.coordination.InstanceRole;

/** Which instance a new PC call of a person is made on: the one their app is linked to, this one first. */
@Component
public class LinkHolder {

    private final NativeLinks links;
    private final PeerLinks peers;
    private final AgentInstance self;
    private final InstanceRole role;

    LinkHolder(NativeLinks links, PeerLinks peers, AgentInstance self, InstanceRole role) {
        this.links = links;
        this.peers = peers;
        this.self = self;
        this.role = role;
    }

    /** Empty when the app is linked nowhere, or there is one instance. */
    public Optional<AgentInstance> of(String userId) {
        if (!role.shared()) {
            return Optional.empty();
        }
        return links.isLinked(userId) ? Optional.of(self) : peers.instanceOf(userId);
    }
}
