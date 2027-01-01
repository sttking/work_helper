package com.daquv.quviagent.askorder;

import org.springframework.stereotype.Component;

import com.daquv.quviagent.coordination.Sweeper;

/** 기다린 시간이 지난 Ask 를 다음 사람에게 넘기고, 결정을 보내다 끊긴 것을 끝낸다. */
@Component
final class AskSweeper implements Sweeper {

    private final Asks asks;

    AskSweeper(Asks asks) {
        this.asks = asks;
    }

    @Override
    public String name() {
        return "ask";
    }

    @Override
    public int sweep() {
        return asks.moveDue() + asks.endCutOff();
    }
}
