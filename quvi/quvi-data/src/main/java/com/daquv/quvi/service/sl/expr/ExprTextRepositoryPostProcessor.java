package com.daquv.quvi.service.sl.expr;

import com.daquv.quvi.service.sl.SlTextStoreKey;
import com.daquv.quvi.entity.SemanticExpression;
import com.daquv.quvi.entity.SemanticJoin;
import com.daquv.quvi.entity.TextStoreEntityType;
import com.daquv.quvi.entity.TextStoreValue;
import com.daquv.quvi.repository.SemanticExpressionRepository;
import com.daquv.quvi.repository.SemanticJoinRepository;
import com.daquv.quvi.service.TextStoreService;

import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.config.BeanPostProcessor;
import org.springframework.stereotype.Component;

import java.lang.reflect.InvocationHandler;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Function;

/**
 * Expression·Join repository 를 감싸 expr(text_store)을 읽을 때 채우고 저장할 때 쓰고 지울 때 함께 지운다.
 *
 * <p>expr 은 컬럼이 아니라 text_store 에 있어서, 이 층이 없으면 호출자마다 채우고 쓰는 일을 빼먹을 수 있다 —
 * 빼먹은 읽기는 expression 이 조용히 비고, 빼먹은 쓰기는 본문이 조용히 사라진다. 호출자는 repository 만 부른다.
 *
 * <p>함정: 채움·쓰기는 repository 메서드를 지나야 일어난다. 같은 트랜잭션 안에서 엔티티를 고치고 {@code save}
 * 없이 flush 에 맡기면 name 은 저장돼도 expr 은 저장소에 가지 않는다.
 */
@Component
class ExprTextRepositoryPostProcessor implements BeanPostProcessor {

    static final String FIELD = "expr";

    private final ObjectProvider<TextStoreService> textStore;

    ExprTextRepositoryPostProcessor(ObjectProvider<TextStoreService> textStore) {
        this.textStore = textStore;
    }

    @Override
    public Object postProcessAfterInitialization(Object bean, String beanName) {
        if (bean instanceof SemanticExpressionRepository repository) {
            return wrap(repository, SemanticExpressionRepository.class,
                    new Kind<SemanticExpression>(TextStoreEntityType.EXPRESSION, SemanticExpression.class,
                            e -> SlTextStoreKey.of(e.getVersionId(), e.getExpressionId()),
                            pk -> pk instanceof SemanticExpression.PK p
                                    ? SlTextStoreKey.of(p.getVersionId(), p.getExpressionId()) : null,
                            SemanticExpression::exprValue, repository::findIdsByVersionId));
        }
        if (bean instanceof SemanticJoinRepository repository) {
            return wrap(repository, SemanticJoinRepository.class,
                    new Kind<SemanticJoin>(TextStoreEntityType.JOIN, SemanticJoin.class,
                            e -> SlTextStoreKey.of(e.getVersionId(), e.getJoinId()),
                            pk -> pk instanceof SemanticJoin.PK p
                                    ? SlTextStoreKey.of(p.getVersionId(), p.getJoinId()) : null,
                            SemanticJoin::exprValue, repository::findIdsByVersionId));
        }
        return bean;
    }

    @SuppressWarnings("unchecked")
    private <R> R wrap(R repository, Class<R> type, Kind<?> kind) {
        InvocationHandler handler = new Handler(repository, kind);
        return (R) Proxy.newProxyInstance(type.getClassLoader(), new Class<?>[] {type}, handler);
    }

    private record Kind<E>(TextStoreEntityType type, Class<E> entity, Function<E, String> key,
                           Function<Object, String> pkKey, Function<E, TextStoreValue<String>> expr,
                           Function<Long, List<Long>> idsOfVersion) {

        /** 복합 PK 로 지목한 행의 키. PK 가 아니면 null. */
        String keyOfPk(Object o) {
            return pkKey.apply(o);
        }

        List<String> keysOfVersion(Long versionId) {
            return idsOfVersion.apply(versionId).stream().map(id -> SlTextStoreKey.of(versionId, id)).toList();
        }

        boolean is(Object o) {
            return entity.isInstance(o);
        }

        @SuppressWarnings("unchecked")
        String keyOf(Object o) {
            return key.apply((E) o);
        }

        @SuppressWarnings("unchecked")
        TextStoreValue<String> expr(Object o) {
            return expr.apply((E) o);
        }
    }

    private final class Handler implements InvocationHandler {
        private final Object target;
        private final Kind<?> kind;

        Handler(Object target, Kind<?> kind) {
            this.target = target;
            this.kind = kind;
        }

        @Override
        public Object invoke(Object proxy, Method method, Object[] args) throws Throwable {
            if (method.getDeclaringClass() == Object.class) {
                return switch (method.getName()) {
                    case "equals" -> proxy == args[0];
                    case "hashCode" -> System.identityHashCode(proxy);
                    default -> method.invoke(target, args);
                };
            }
            String name = method.getName();
            if (name.startsWith("delete")) return delete(method, args);
            Object result = call(method, args);
            if (name.startsWith("save")) {
                carryExpr(args, result);
                writeAll(result);
            } else {
                hydrateAll(result);
            }
            return result;
        }

        private Object call(Method method, Object[] args) throws Throwable {
            try {
                return method.invoke(target, args);
            } catch (InvocationTargetException e) {
                throw e.getCause();
            }
        }

        private Object delete(Method method, Object[] args) throws Throwable {
            String name = method.getName();
            List<String> keys = new ArrayList<>();
            if (args != null && args.length == 1 && args[0] != null) {
                Object a = args[0];
                if (kind.is(a)) {
                    keys.add(kind.keyOf(a));
                } else if (kind.keyOfPk(a) != null) {
                    keys.add(kind.keyOfPk(a));
                } else if (a instanceof Iterable<?> it) {
                    for (Object o : it) {
                        if (kind.is(o)) {
                            keys.add(kind.keyOf(o));
                        } else if (kind.keyOfPk(o) != null) {
                            keys.add(kind.keyOfPk(o));
                        }
                    }
                }
            }
            if ("deleteByVersionId".equals(name) && args != null && args.length == 1) {
                // 접두 LIKE 로 지우지 않는다 — PostgreSQL 은 C 가 아닌 collation 에서 접두 LIKE 에 (entity_type,
                // entity_id) 인덱스를 범위로 쓰지 못해 그 종류의 모든 version 행을 훑는다. 범위 조건('12:' 이상 '12;'
                // 미만)으로 바꾸지도 않는다 — 구두점을 무시하는 collation 에서는 다른 version 의 키가 범위에 섞인다.
                // 행이 지워지기 전에 키를 읽어 등호로 지운다.
                keys.addAll(kind.keysOfVersion((Long) args[0]));
            }
            // 본문 저장소가 행의 자식이다 — 자식을 먼저 지우고 행을 지운다.
            if (!keys.isEmpty()) {
                textStore.getObject().deleteByEntityIds(kind.type(), keys);
            }
            return call(method, args);
        }

        private void hydrateAll(Object result) {
            List<Object> entities = new ArrayList<>();
            collect(result, entities);
            if (entities.isEmpty()) return;
            Map<String, Object> byKey = new LinkedHashMap<>();
            for (Object e : entities) byKey.put(kind.keyOf(e), e);
            Map<String, String> texts = textStore.getObject()
                    .readBatch(kind.type(), new ArrayList<>(byKey.keySet()), FIELD);
            byKey.forEach((key, e) -> kind.expr(e).hydrated(texts.get(key)));
        }

        /**
         * Spring Data 는 복합 PK 엔티티를 {@code merge} 로 저장해 <b>돌려주는 것이 넘긴 것과 다른 인스턴스</b>다 —
         * 비영속 필드인 expr 은 사본으로 건너가지 않는다. 넘긴 것의 값을 돌려받은 인스턴스에 옮겨 둬야 저장도, 호출자가
         * 받은 값도 맞다.
         */
        private void carryExpr(Object[] args, Object result) {
            if (args == null || args.length != 1) return;
            List<Object> inputs = new ArrayList<>();
            collect(args[0], inputs);
            List<Object> outputs = new ArrayList<>();
            collect(result, outputs);
            if (inputs.size() != outputs.size()) return;
            for (int i = 0; i < inputs.size(); i++) {
                Object in = inputs.get(i);
                Object out = outputs.get(i);
                if (in == out) continue;
                TextStoreValue<String> from = kind.expr(in);
                TextStoreValue<String> to = kind.expr(out);
                if (from.loaded() && !to.loaded()) {
                    to.set(from.get());
                }
            }
        }

        private void writeAll(Object result) {
            List<Object> entities = new ArrayList<>();
            collect(result, entities);
            for (Object e : entities) {
                TextStoreValue<String> expr = kind.expr(e);
                if (expr.dirty()) {
                    textStore.getObject().write(kind.type(), kind.keyOf(e), FIELD, expr.get());
                    expr.written();
                }
            }
        }

        private void collect(Object result, List<Object> out) {
            if (result == null) return;
            if (kind.is(result)) {
                out.add(result);
            } else if (result instanceof Optional<?> opt) {
                opt.ifPresent(o -> collect(o, out));
            } else if (result instanceof Collection<?> c) {
                for (Object o : c) if (kind.is(o)) out.add(o);
            } else if (result instanceof Iterable<?> it) {
                for (Object o : it) if (kind.is(o)) out.add(o);
            }
        }
    }
}
