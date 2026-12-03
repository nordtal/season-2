package eu.nordtal.season.steward;

import io.javalin.http.Handler;
import java.util.concurrent.locks.ReentrantLock;
import javax.sql.DataSource;
import org.jdbi.v3.core.Jdbi;

/** Serializes Steward writes that change either a building block or a resource that can use it. */
public final class EditorialWrites {

    private final Jdbi database;
    private final ReentrantLock local = new ReentrantLock();

    public EditorialWrites(final DataSource dataSource) {
        this.database = Jdbi.create(dataSource);
    }

    /** Holds the editorial lock from the dependency reads through the write. */
    public Handler lock(final Handler handler) {
        return ctx -> {
            local.lock();
            try {
                database.useTransaction(handle -> {
                    handle.createQuery("SELECT pg_advisory_xact_lock(hashtext('steward:editorial-content')) IS NULL")
                            .mapTo(Boolean.class)
                            .one();
                    handler.handle(ctx);
                });
            } finally {
                local.unlock();
            }
        };
    }
}
