package com.daquv.quvi.sqlast.exp;

public final class BooleanLiteral extends Condition {

    // 클래스 이름은 java.lang.Boolean 과 겹치지 않게 지었지만, 덤프·지문 라벨은 상류의 node 이름 그대로여야 한다.
    @Override
    public String kind() {
        return "Boolean";
    }
}
