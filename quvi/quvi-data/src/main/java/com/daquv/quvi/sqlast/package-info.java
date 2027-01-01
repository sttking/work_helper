/**
 * SQL 토크나이저·파서·AST. 방언은 우리가 소유한다.
 *
 * <p>sqlglot (Copyright (c) 2023 Toby Mao, MIT) 의 설계를 JVM 으로 이식한 것이다. node 클래스
 * 이름과 인자 키를 상류와 맞춰 두는데, 그래야 이식 기간 내내 두 구현을 같은 입력으로 대조할 수
 * 있기 때문이다. 저작권 고지는 repo 루트 {@code NOTICE}.
 *
 * <p>⛔ <b>이 패키지는 quvi domain 코드(entity·service·dto)를 import 하지 않는다.</b> 자족
 * 레이어여야 별도 모듈로 떼어낼 수도, diff harness 를 단독으로 돌릴 수도 있다.
 * {@code ArchitectureRulesTest} 가 잠근다.
 */
package com.daquv.quvi.sqlast;
