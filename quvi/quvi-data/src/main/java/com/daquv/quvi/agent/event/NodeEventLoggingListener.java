package com.daquv.quvi.agent.event;

import lombok.extern.slf4j.Slf4j;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;

@Slf4j
@Component
public class NodeEventLoggingListener {

    @EventListener
    public void onNodeLifecycle(NodeLifecycleEvent event) {
        log.info("[NodeEvent] {} — nodeId: {}", event.type(), event.nodeId());
    }
}
