package com.daquv.quviagent.nativeapp;

import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/** A link registry where the named people's apps count as linked without a socket — for a test that runs the app's side itself. */
public class LinkedPeople extends NativeLinks {

    private final Set<String> linked = ConcurrentHashMap.newKeySet();

    public LinkedPeople link(String userId) {
        linked.add(userId);
        return this;
    }

    @Override
    public boolean isLinked(String userId) {
        return linked.contains(userId) || super.isLinked(userId);
    }
}
