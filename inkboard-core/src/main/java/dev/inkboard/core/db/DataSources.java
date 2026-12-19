package dev.inkboard.core.db;

import dev.inkboard.spi.db.Jdbc;
import jakarta.annotation.Resource;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.context.Dependent;
import jakarta.enterprise.inject.Produces;
import javax.sql.DataSource;

/**
 * The two container-provided DataSources of Inkboard, both declared in
 * {@code WEB-INF/resources.xml} on the same PostgreSQL database:
 * <ul>
 *   <li>{@value #JTA} is JTA-managed. JPA (persistence units with {@code jta-data-source}) and the
 *       {@link Jdbc} helper use it, so both take part in the container transaction of the calling
 *       EJB.</li>
 *   <li>{@value #NON_JTA} is not managed. Flyway uses it (migrations run at startup outside of any JTA
 *       transaction), and the backup export (one {@code REPEATABLE READ} transaction of its own).</li>
 * </ul>
 */
@ApplicationScoped
public class DataSources {

    public static final String JTA = "jdbc/inkboard";
    public static final String NON_JTA = "jdbc/inkboardNonJta";

    @Resource(name = JTA)
    private DataSource managed;

    @Resource(name = NON_JTA)
    private DataSource unmanaged;

    /** The JTA-managed DataSource. */
    public DataSource managed() {
        return require(managed, JTA);
    }

    /** The DataSource outside of JTA: schema migrations and the backup export (own local transactions). */
    public DataSource unmanaged() {
        return require(unmanaged, NON_JTA);
    }

    /**
     * The JDBC helper on the JTA-managed DataSource. {@code @Dependent}: the helper is a final,
     * thread-safe class and needs no client proxy.
     */
    @Produces
    @Dependent
    public Jdbc jdbc() {
        return new Jdbc(managed());
    }

    private static DataSource require(DataSource dataSource, String name) {
        if (dataSource == null) {
            throw new IllegalStateException("DataSource '" + name + "' was not injected");
        }
        return dataSource;
    }
}
