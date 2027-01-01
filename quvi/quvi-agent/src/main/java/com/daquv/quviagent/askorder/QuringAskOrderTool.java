package com.daquv.quviagent.askorder;

import java.io.Serializable;

import com.daquv.quviagent.support.InsertedRow;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.IdClass;
import jakarta.persistence.Table;
import lombok.AccessLevel;
import lombok.AllArgsConstructor;
import lombok.EqualsAndHashCode;
import lombok.Getter;
import lombok.NoArgsConstructor;

/** Ask Order 로 결정을 물을 수 있는 도구 하나. */
@Entity
@Table(name = "quring_ask_order_tool")
@IdClass(QuringAskOrderTool.Key.class)
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
class QuringAskOrderTool extends InsertedRow<QuringAskOrderTool.Key> {

    @Id
    @Column(name = "order_id", nullable = false)
    private Long orderId;

    @Id
    @Column(name = "tool_no", nullable = false)
    private Integer toolNo;

    @Column(name = "server_nm", length = 64, nullable = false)
    private String server;

    @Column(name = "tool_nm", length = 255, nullable = false)
    private String tool;

    QuringAskOrderTool(Long orderId, int toolNo, AskOrder.Tool tool) {
        this.orderId = orderId;
        this.toolNo = toolNo;
        this.server = tool.server();
        this.tool = tool.tool();
    }

    @Override
    public Key getId() {
        return new Key(orderId, toolNo);
    }

    @NoArgsConstructor
    @AllArgsConstructor
    @EqualsAndHashCode
    static class Key implements Serializable {
        private Long orderId;
        private Integer toolNo;
    }
}
