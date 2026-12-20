package com.example.npjava.jdbc;

import java.lang.reflect.InvocationHandler;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.sql.SQLException;
import java.sql.SQLFeatureNotSupportedException;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * The java.sql interfaces (ResultSet, Connection, DatabaseMetaData ...) have hundreds of methods.
 * Instead of stubbing all of them, every JDBC object is a dynamic proxy that forwards a call to the
 * public method with the same name and parameter types on the implementation object. Anything the
 * implementation does not provide fails with SQLFeatureNotSupportedException, as JDBC specifies.
 */
final class JdbcProxy {

    private JdbcProxy() {}

    static <T> T wrap(Class<T> iface, Object impl) {
        Object p = Proxy.newProxyInstance(JdbcProxy.class.getClassLoader(), new Class<?>[]{iface}, new Handler(impl));
        return iface.cast(p);
    }

    private static final class Handler implements InvocationHandler {
        private final Object impl;
        private final Map<Method, Method> cache = new ConcurrentHashMap<>();

        Handler(Object impl) {
            this.impl = impl;
        }

        @Override
        public Object invoke(Object proxy, Method method, Object[] args) throws Throwable {
            String name = method.getName();

            if (method.getDeclaringClass() == Object.class) {
                switch (name) {
                    case "equals":
                        return proxy == args[0];
                    case "hashCode":
                        return System.identityHashCode(proxy);
                    default:
                        return impl.toString();
                }
            }

            if (name.equals("unwrap") && args != null && args.length == 1) {
                Class<?> c = (Class<?>) args[0];
                if (c.isInstance(proxy)) return proxy;
                if (c.isInstance(impl)) return impl;
                throw new SQLException("Not a wrapper for " + c.getName());
            }
            if (name.equals("isWrapperFor") && args != null && args.length == 1) {
                Class<?> c = (Class<?>) args[0];
                return c.isInstance(proxy) || c.isInstance(impl);
            }

            Method target = cache.get(method);
            if (target == null) {
                try {
                    target = impl.getClass().getMethod(name, method.getParameterTypes());
                    target.setAccessible(true);
                    cache.put(method, target);
                } catch (NoSuchMethodException e) {
                    throw new SQLFeatureNotSupportedException(
                            method.getDeclaringClass().getSimpleName() + "." + name + " is not supported by the NP Java SQLite driver");
                }
            }
            try {
                return target.invoke(impl, args);
            } catch (InvocationTargetException e) {
                throw e.getCause() != null ? e.getCause() : e;
            }
        }
    }
}
