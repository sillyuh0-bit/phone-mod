package dev.phonemod.phone.net;

import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.util.function.Consumer;

/**
 * Sets the relay listener without knocking out a wrapper something else put around it.
 * If the current listener wraps another one (a class with a Consumer field), the new listener
 * goes in at the end of that chain instead of replacing the wrapper.
 */
public final class ListenerFix {
    private static Field listenerField;

    private ListenerFix() {}

    @SuppressWarnings("unchecked")
    public static void set(RelayClient client, Consumer<Frames.Frame> l) {
        try {
            Field lf = listenerField();
            Consumer<Frames.Frame> cur = (Consumer<Frames.Frame>) lf.get(client);
            if (l == null || isHook(l) || cur == null || !isHook(cur)) {
                lf.set(client, l);
                return;
            }
            Object node = cur;
            for (int i = 0; i < 64; i++) {
                Field f = nextField(node.getClass());
                Object inner = f.get(node);
                if (inner == l) return;
                if (inner == null || !isHook(inner)) {
                    f.set(node, l);
                    return;
                }
                node = inner;
            }
            lf.set(client, l);
        } catch (Throwable t) {
            try {
                listenerField().set(client, l);
            } catch (Throwable ignored) {}
        }
    }

    private static Field listenerField() throws NoSuchFieldException {
        Field f = listenerField;
        if (f == null) {
            f = RelayClient.class.getDeclaredField("listener");
            f.setAccessible(true);
            listenerField = f;
        }
        return f;
    }

    private static boolean isHook(Object o) {
        return nextField(o.getClass()) != null;
    }

    private static Field nextField(Class<?> c) {
        if (c.isSynthetic() || c.isHidden()) return null;
        for (Field f : c.getDeclaredFields()) {
            if (Modifier.isStatic(f.getModifiers()) || !Consumer.class.isAssignableFrom(f.getType())) continue;
            try {
                f.setAccessible(true);
            } catch (Throwable t) {
                return null;
            }
            return f;
        }
        return null;
    }
}
