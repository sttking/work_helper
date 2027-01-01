package com.daquv.quvi.service.sl.io;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Purpose: invariant — DDL 에서는 CREATE TABLE 의 테이블·컬럼 이름, type, comment 만 읽고, 본문을 가진 정의(view,
 * CREATE TABLE … AS SELECT)와 컬럼 목록이 없거나 컬럼이 겹치는 정의는 거절로 돌려준다. 그 밖의 문장은 건너뛰고 센다.
 *
 * Rule: SL-I70
 */
class CreateTableDdlTest {

    @Test
    void aDdlExtractReadsNamesTypesAndCommentsAndSkipsTheRest() {
        CreateTableDdl.Result r = CreateTableDdl.parse("""
                -- table spec v3
                CREATE TABLE "SALES"."ORDERS" (
                  "ORDER_ID" NUMBER(10,0) NOT NULL ENABLE,
                  "ORDER_DT" VARCHAR2(8 BYTE) DEFAULT '19000101',
                  "CREATED_AT" TIMESTAMP(6) WITH TIME ZONE,
                  CONSTRAINT "PK_ORDERS" PRIMARY KEY ("ORDER_ID")
                ) TABLESPACE "USERS"
                /
                COMMENT ON TABLE "SALES"."ORDERS" IS '주문';
                COMMENT ON COLUMN "SALES"."ORDERS"."ORDER_DT" IS '주문일자 YYYYMMDD';
                CREATE INDEX IX_ORDERS_DT ON ORDERS (ORDER_DT);
                GRANT SELECT ON ORDERS TO REPORTER;
                """);

        assertThat(r.refusals()).isEmpty();
        assertThat(r.ignoredStatements()).isEqualTo(2);
        assertThat(r.tables()).singleElement().satisfies(t -> {
            assertThat(t.schema()).isEqualTo("SALES");
            assertThat(t.name()).isEqualTo("ORDERS");
            assertThat(t.comment()).isEqualTo("주문");
            assertThat(t.columns()).extracting(CreateTableDdl.Column::name)
                    .containsExactly("ORDER_ID", "ORDER_DT", "CREATED_AT");
            assertThat(t.columns()).extracting(CreateTableDdl.Column::type)
                    .containsExactly("NUMBER(10,0)", "VARCHAR2(8 BYTE)", "TIMESTAMP(6) WITH TIME ZONE");
            assertThat(t.columns().get(1).comment()).isEqualTo("주문일자 YYYYMMDD");
        });
    }

    @Test
    void inlineCommentsAndUnqualifiedNamesKeepTheirSpelling() {
        CreateTableDdl.Result r = CreateTableDdl.parse("""
                CREATE TABLE IF NOT EXISTS `tb_cust` (
                  `cust_id` bigint unsigned NOT NULL AUTO_INCREMENT COMMENT '고객 번호',
                  `grade` varchar(2) COMMENT 'it''s a code',
                  PRIMARY KEY (`cust_id`),
                  KEY `ix_grade` (`grade`)
                ) ENGINE=InnoDB COMMENT='고객';
                """);

        assertThat(r.tables()).singleElement().satisfies(t -> {
            assertThat(t.schema()).isNull();
            assertThat(t.name()).isEqualTo("tb_cust");
            assertThat(t.comment()).isEqualTo("고객");
            assertThat(t.columns()).extracting(CreateTableDdl.Column::name).containsExactly("cust_id", "grade");
            assertThat(t.columns().get(0).type()).isEqualTo("bigint unsigned");
            assertThat(t.columns().get(1).comment()).isEqualTo("it's a code");
        });
    }

    @Test
    void aDefinitionWithABodyIsRefused() {
        CreateTableDdl.Result r = CreateTableDdl.parse("""
                CREATE OR REPLACE VIEW V_ORDERS AS SELECT * FROM ORDERS WHERE DEL_YN = 'N';
                CREATE TABLE ORDERS_2024 AS SELECT * FROM ORDERS;
                CREATE TABLE OK_ONE (ID INT);
                """);

        assertThat(r.refusals()).extracting(CreateTableDdl.Refusal::statement).containsExactly(1, 2);
        assertThat(r.tables()).extracting(CreateTableDdl.Table::name).containsExactly("OK_ONE");
    }

    @Test
    void aTableWithoutColumnsOrWithARepeatedColumnIsRefused() {
        CreateTableDdl.Result r = CreateTableDdl.parse("""
                CREATE TABLE T1 LIKE T0;
                CREATE TABLE T2 (A INT, a VARCHAR(10));
                CREATE TABLE T3 (A INT);
                """);

        assertThat(r.refusals()).extracting(CreateTableDdl.Refusal::statement).containsExactly(1, 2);
        assertThat(r.tables()).extracting(CreateTableDdl.Table::statement).containsExactly(3);
    }

    @Test
    void threePartNamesCarryTheDatabase() {
        CreateTableDdl.Result r = CreateTableDdl.parse("CREATE TABLE [Acme].[dbo].[Orders] ([Id] int)\nGO\n");

        assertThat(r.tables()).singleElement().satisfies(t -> {
            assertThat(t.database()).isEqualTo("Acme");
            assertThat(t.schema()).isEqualTo("dbo");
            assertThat(t.name()).isEqualTo("Orders");
        });
    }
}
