# Oracle 19c DDL 검증 도구

`dump_ddl.py` 가 만든 것 같은 DDL 덤프를 **실제 Oracle 19c 없이** 검증한다.

## 왜 두 단계인가 — 핵심
로컬에서 띄울 수 있는 Oracle은 **23ai / 21c** 뿐인데, 둘 다 **19c의 superset**이다.
- 23ai: `BOOLEAN` 컬럼 타입, `IF [NOT] EXISTS` DDL 등을 통과시킴 → 19c에선 `ORA-00902`/`ORA-00922`
- 21c: 네이티브 `JSON` 타입을 통과시킴 → 19c에선 실패

즉 **컨테이너 실행만으로는 19c 호환을 보장 못 한다(false-pass).** 그래서:

| 도구 | 역할 |
|------|------|
| `validate_ddl.py` (정적 린터) | **19c 호환 게이트.** 23ai/21c가 통과시키는 19c-비호환 문법을 차단 + 의존성 순서/중복/구조 |
| `run_on_oracle.sh` (실제 실행) | 구조·순서·오타·제약을 실제 엔진으로 검증 (필요조건, 19c 게이트는 아님) |

## 1) 정적 린터 (DB 불필요, 즉시)
```bash
python3 script/db_validation/validate_ddl.py <ddl.sql>
# 대상 스키마를 알면 스키마 하드코딩 불일치를 ERROR로 강조:
python3 script/db_validation/validate_ddl.py <ddl.sql> --target-schema QUVITEST
# 여러 파일은 적용 순서대로 이어 한 번에 검사(본체 뒤 FK 사이드카 — dump_ddl.py 가 이렇게 건다):
python3 script/db_validation/validate_ddl.py <ddl.sql> <ddl_fk.sql>
```
검사: 19c-비호환 타입/문법(BOOLEAN·JSON·VECTOR·IF EXISTS), `schema.seq.nextval` 하드코딩,
DEFAULT 시퀀스/ALTER·INDEX·FK 대상 테이블의 생성 순서, 중복 오브젝트명, 괄호/따옴표 균형, 식별자 길이(>128B).
ERROR가 있으면 exit 1.

## 2) 실제 Oracle 실행 (Docker)
```bash
bash script/db_validation/run_on_oracle.sh <ddl.sql>                                  # 23ai (기본)
bash script/db_validation/run_on_oracle.sh <ddl.sql> --image gvenzl/oracle-xe:21-slim # 21c (19c에 더 근접)
bash script/db_validation/run_on_oracle.sh <ddl.sql> --schema QUVITEST --keep          # 컨테이너 유지하고 직접 접속
```
실행마다 고유한 compose 프로젝트(외부와 끊긴 네트워크)에 임시 컨테이너를 띄워 지정 스키마로 DDL을 실행하고 `ORA-/SP2-/PLS-` 오류를 수집한다. 끝나면 그 프로젝트만 자동 삭제(`--keep`로 유지) — 다른 실행·메인 프로젝트의 컨테이너는 건드리지 않는다.

> 주의: DDL 에 `DEFAULT <스키마>.seq_xxx.nextval` 처럼 스키마 한정자가 들어 있으면, **DDL을 실행하는 스키마**와
> 일치하지 않을 때 시퀀스를 못 찾아 깨진다(린터가 잡음).
