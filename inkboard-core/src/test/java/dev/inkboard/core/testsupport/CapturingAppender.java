package dev.inkboard.core.testsupport;

import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import org.apache.logging.log4j.Level;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.core.LogEvent;
import org.apache.logging.log4j.core.LoggerContext;
import org.apache.logging.log4j.core.appender.AbstractAppender;
import org.apache.logging.log4j.core.config.Configuration;
import org.apache.logging.log4j.core.config.Property;

/**
 * Log4j2 appender that remembers what was logged. Attaching it requires Log4j2 <em>core</em> to
 * be the active logging backend, so a test that uses it also proves that.
 */
public final class CapturingAppender extends AbstractAppender implements AutoCloseable {

    public record Entry(String loggerName, Level level, String message) {
    }

    private final List<Entry> entries = new CopyOnWriteArrayList<>();
    private final List<Throwable> thrown = new CopyOnWriteArrayList<>();

    private CapturingAppender(String name) {
        super(name, null, null, true, Property.EMPTY_ARRAY);
    }

    /** Creates the appender and attaches it to the root logger of the current Log4j2 context. */
    public static CapturingAppender attach() {
        LoggerContext context = (LoggerContext) LogManager.getContext(false);
        Configuration configuration = context.getConfiguration();
        CapturingAppender appender = new CapturingAppender("capture-" + System.nanoTime());
        appender.start();
        configuration.addAppender(appender);
        configuration.getRootLogger().addAppender(appender, Level.ALL, null);
        context.updateLoggers();
        return appender;
    }

    @Override
    public void append(LogEvent event) {
        entries.add(new Entry(event.getLoggerName(), event.getLevel(),
                event.getMessage().getFormattedMessage()));
        if (event.getThrown() != null) {
            thrown.add(event.getThrown());
        }
    }

    /** Exceptions that were logged with a stack trace. */
    public List<Throwable> thrown() {
        return List.copyOf(thrown);
    }

    public List<Entry> entries() {
        return List.copyOf(entries);
    }

    @Override
    public void close() {
        LoggerContext context = (LoggerContext) LogManager.getContext(false);
        context.getConfiguration().getRootLogger().removeAppender(getName());
        context.updateLoggers();
        stop();
    }
}
