package com.relang.worker;

import javax.sql.DataSource;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Proxy;
import java.sql.Connection;
import java.sql.SQLTransientConnectionException;

/** Drop one write or its confirmation without changing the JDBC implementation or production worker. */
final class CommitCut {
    private int remaining;
    private boolean after;
    private final DataSource source;

    CommitCut(DataSource delegate) {
        source = (DataSource) Proxy.newProxyInstance(getClass().getClassLoader(), new Class<?>[]{DataSource.class},
                (proxy, method, args) -> {
                    try {
                        var result = method.invoke(delegate, args);
                        return result instanceof Connection c ? wrap(c) : result;
                    } catch (InvocationTargetException failure) {
                        throw failure.getCause();
                    }
                });
    }

    WorkerDatabase database() {
        return new WorkerDatabase(source);
    }

    void arm(int commit, boolean after) {
        if (remaining != 0 || commit < 1) throw new IllegalStateException("Unexpected fault schedule");
        remaining = commit;
        this.after = after;
    }

    private Connection wrap(Connection connection) {
        return (Connection) Proxy.newProxyInstance(getClass().getClassLoader(), new Class<?>[]{Connection.class},
                (proxy, method, args) -> {
                    if (method.getName().equals("commit") && remaining > 0 && --remaining == 0) {
                        if (after) connection.commit();
                        throw new SQLTransientConnectionException(after ? "Lost commit acknowledgment" : "Lost write");
                    }
                    try {
                        return method.invoke(connection, args);
                    } catch (InvocationTargetException failure) {
                        throw failure.getCause();
                    }
                });
    }
}
