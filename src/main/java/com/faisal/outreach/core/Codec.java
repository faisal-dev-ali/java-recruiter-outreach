package com.faisal.outreach.core;

import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.lang.reflect.ParameterizedType;
import java.lang.reflect.RecordComponent;
import java.lang.reflect.Type;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Turns this package's records and data holders into {@link Json} values and back. It reads the
 * classes themselves, so a field added later is saved without anyone having to remember it.
 */
final class Codec {

    private Codec() {
    }

    static Object encode(Object value) {
        if (value == null || value instanceof String || value instanceof Boolean || value instanceof Number) {
            return value;
        }
        if (value instanceof Enum<?> constant) {
            return constant.name();
        }
        if (value instanceof Instant instant) {
            return instant.toString();
        }
        if (value instanceof byte[] bytes) {
            return Base64.getEncoder().encodeToString(bytes);
        }
        if (value instanceof Iterable<?> items) {
            List<Object> list = new ArrayList<>();
            items.forEach(item -> list.add(encode(item)));
            return list;
        }
        Map<String, Object> map = new LinkedHashMap<>();
        try {
            if (value.getClass().isRecord()) {
                for (RecordComponent part : value.getClass().getRecordComponents()) {
                    part.getAccessor().setAccessible(true);
                    map.put(part.getName(), encode(part.getAccessor().invoke(value)));
                }
            } else {
                for (Field field : value.getClass().getFields()) {
                    if (!Modifier.isStatic(field.getModifiers())) {
                        map.put(field.getName(), encode(field.get(value)));
                    }
                }
            }
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException("Cannot save " + value.getClass().getSimpleName(), e);
        }
        return map;
    }

    static <T> T decode(Class<T> type, Object json) {
        @SuppressWarnings("unchecked")
        T value = (T) decodeAny(type, json);
        return value;
    }

    private static Object decodeAny(Type type, Object json) {
        if (type instanceof ParameterizedType generic) {
            if (json == null) {
                return null;
            }
            List<Object> list = new ArrayList<>();
            ((List<?>) json).forEach(item -> list.add(decodeAny(generic.getActualTypeArguments()[0], item)));
            return list;
        }
        Class<?> raw = (Class<?>) type;
        if (json == null) {
            if (raw == int.class) {
                return 0;
            }
            if (raw == long.class) {
                return 0L;
            }
            return raw == boolean.class ? false : null;
        }
        if (raw == String.class || raw == boolean.class || raw == Boolean.class) {
            return json;
        }
        if (raw == int.class || raw == Integer.class) {
            return ((Number) json).intValue();
        }
        if (raw == long.class || raw == Long.class) {
            return ((Number) json).longValue();
        }
        if (raw == Instant.class) {
            return Instant.parse((String) json);
        }
        if (raw == byte[].class) {
            return Base64.getDecoder().decode((String) json);
        }
        if (raw.isEnum()) {
            for (Object constant : raw.getEnumConstants()) {
                if (((Enum<?>) constant).name().equals(json)) {
                    return constant;
                }
            }
            return null;
        }
        Map<?, ?> map = (Map<?, ?>) json;
        try {
            if (raw.isRecord()) {
                RecordComponent[] parts = raw.getRecordComponents();
                Class<?>[] types = new Class<?>[parts.length];
                Object[] values = new Object[parts.length];
                for (int i = 0; i < parts.length; i++) {
                    types[i] = parts[i].getType();
                    values[i] = decodeAny(parts[i].getGenericType(), map.get(parts[i].getName()));
                }
                var constructor = raw.getDeclaredConstructor(types);
                constructor.setAccessible(true);
                return constructor.newInstance(values);
            }
            var constructor = raw.getDeclaredConstructor();
            constructor.setAccessible(true);
            Object object = constructor.newInstance();
            for (Field field : raw.getFields()) {
                // A field missing from older data keeps its default.
                if (!Modifier.isStatic(field.getModifiers()) && map.containsKey(field.getName())) {
                    field.set(object, decodeAny(field.getGenericType(), map.get(field.getName())));
                }
            }
            return object;
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException("Cannot load " + raw.getSimpleName(), e);
        }
    }
}
