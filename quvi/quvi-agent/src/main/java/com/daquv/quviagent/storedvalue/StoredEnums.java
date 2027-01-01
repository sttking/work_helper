package com.daquv.quviagent.storedvalue;

import java.lang.reflect.Field;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.stream.Stream;

import org.hibernate.boot.model.TypeContributor;
import org.hibernate.engine.spi.SessionFactoryImplementor;
import org.hibernate.event.service.spi.EventListenerRegistry;
import org.hibernate.event.spi.EventType;
import org.hibernate.jpa.boot.spi.JpaSettings;
import org.hibernate.jpa.boot.spi.TypeContributorList;
import org.hibernate.persister.entity.EntityPersister;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.SmartInitializingSingleton;
import org.springframework.boot.autoconfigure.orm.jpa.HibernatePropertiesCustomizer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.orm.jpa.persistenceunit.PersistenceManagedTypes;
import org.springframework.util.ClassUtils;
import org.springframework.util.ReflectionUtils;

import jakarta.persistence.EntityManagerFactory;
import jakarta.persistence.Enumerated;

/**
 * 저장되는 enum 모두를 {@link StoredEnumType} 으로 읽게 한다 — entity 의 {@link Enumerated} 칸에서 찾으므로 새 enum 도 저절로 들고,
 * {@code UNREAD} 를 두지 않은 것은 기동에서 멈춘다.
 */
@Configuration(proxyBeanMethods = false)
class StoredEnums {

    @Bean
    static HibernatePropertiesCustomizer storedEnumTypes(ObjectProvider<PersistenceManagedTypes> managed,
                                                         ObjectProvider<TypeContributor> others) {
        return properties -> properties.put(JpaSettings.TYPE_CONTRIBUTORS, (TypeContributorList) () -> Stream.concat(
                Stream.of((contributions, registry) -> {
                    for (Class<?> type : in(managed.getObject().getManagedClassNames())) {
                        contributions.contributeJavaType(typeOf(type));
                    }
                }), others.orderedStream()).toList());
    }

    @Bean
    static SmartInitializingSingleton readFirstValuesAreNotStored(EntityManagerFactory factory) {
        return () -> {
            EventListenerRegistry listeners = factory.unwrap(SessionFactoryImplementor.class).getServiceRegistry()
                    .getService(EventListenerRegistry.class);
            listeners.appendListeners(EventType.PRE_INSERT, event -> refuse(event.getPersister(), event.getState()));
            listeners.appendListeners(EventType.PRE_UPDATE, event -> refuse(event.getPersister(), event.getState()));
        };
    }

    private static boolean refuse(EntityPersister persister, Object[] state) {
        assert codesAreDeclared(persister.getMappedClass(), persister.getPropertyNames(), state);
        return refuseReadFirst(state);
    }

    /**
     * 적는 코드가 그 칸의 {@link StoredCodes} 에 있는가 — 목록에서 빠진 값은 배포 전의 검사가 보지 못한다. assert 로만 부른다: 시험에서는
     * 실패하고, 운영에서는 빠진 목록 하나 때문에 저장을 막지 않는다.
     */
    static boolean codesAreDeclared(Class<?> entity, String[] names, Object[] state) {
        for (int i = 0; i < names.length; i++) {
            Field field = state[i] instanceof String ? ReflectionUtils.findField(entity, names[i]) : null;
            StoredCodes codes = field == null ? null : field.getAnnotation(StoredCodes.class);
            if (codes != null && codes.value().length > 0 && !List.of(codes.value()).contains(state[i])) {
                throw new AssertionError(entity.getSimpleName() + "." + names[i] + " is stored as '" + state[i]
                        + "', which its @StoredCodes does not list");
            }
        }
        return true;
    }

    static boolean refuseReadFirst(Object[] state) {
        for (Object value : state) {
            if (value instanceof Enum<?> e && readFirst(e)) {
                throw new IllegalStateException(e.getDeclaringClass().getSimpleName() + "." + e.name()
                        + " is only read in this version; the next deploy stores it");
            }
        }
        return false;
    }

    private static boolean readFirst(Enum<?> value) {
        try {
            return value.getDeclaringClass().getField(value.name()).isAnnotationPresent(ReadFirst.class);
        } catch (NoSuchFieldException e) {
            throw new IllegalStateException(e);
        }
    }

    static Set<Class<?>> in(List<String> entities) {
        Set<Class<?>> out = new LinkedHashSet<>();
        for (String name : entities) {
            for (Class<?> c = ClassUtils.resolveClassName(name, null); c != null && c != Object.class; c = c.getSuperclass()) {
                for (Field field : c.getDeclaredFields()) {
                    if (field.isAnnotationPresent(Enumerated.class)) {
                        out.add(field.getType());
                    }
                }
            }
        }
        return out;
    }

    @SuppressWarnings({"unchecked", "rawtypes"})
    private static StoredEnumType<?> typeOf(Class<?> type) {
        return new StoredEnumType(type);
    }
}
