package io.quarkiverse.reactive.messaging.nats.jetstream.client;

import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.logging.Handler;
import java.util.logging.Level;
import java.util.logging.LogRecord;
import java.util.logging.Logger;

import org.jboss.logmanager.ExtLogRecord;

/**
 * Captures the formatted messages logged under a category while the application is running, for tests asserting what
 * the extension logs. The category's level must be enabled in the application configuration.
 */
public final class LogCapture extends Handler implements AutoCloseable {
    private final Logger logger;
    private final List<LogRecord> records = new CopyOnWriteArrayList<>();

    private LogCapture(String category) {
        this.logger = Logger.getLogger(category);
        setLevel(Level.ALL);
        logger.addHandler(this);
    }

    public static LogCapture of(String category) {
        return new LogCapture(category);
    }

    /** The formatted messages logged at exactly the given level. */
    public List<String> messages(Level level) {
        return records.stream()
                .filter(record -> record.getLevel().equals(level))
                .map(LogCapture::format)
                .toList();
    }

    @Override
    public void publish(LogRecord record) {
        records.add(record);
    }

    @Override
    public void flush() {
    }

    @Override
    public void close() {
        logger.removeHandler(this);
    }

    private static String format(LogRecord record) {
        final var message = record instanceof ExtLogRecord extLogRecord ? extLogRecord.getFormattedMessage()
                : record.getMessage();
        return record.getThrown() == null ? message : message + " " + record.getThrown();
    }
}
