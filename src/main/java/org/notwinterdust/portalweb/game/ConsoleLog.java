package org.notwinterdust.portalweb.game;

import org.apache.logging.log4j.Level;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.core.LogEvent;
import org.apache.logging.log4j.core.LoggerContext;
import org.apache.logging.log4j.core.appender.AbstractAppender;
import org.apache.logging.log4j.core.config.Configuration;
import org.apache.logging.log4j.core.config.LoggerConfig;
import org.apache.logging.log4j.core.config.Property;
import org.notwinterdust.portalweb.web.SseHub;

import java.io.PrintWriter;
import java.io.StringWriter;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Captures the server log into a bounded ring buffer and pushes new lines to the live
 * console view. It never calls the logger itself, so it cannot recurse.
 */
public final class ConsoleLog {
    private static final int MAX_LINES = 5000;

    private final SseHub sse;
    private final AtomicLong sequence = new AtomicLong();
    private final Deque<Entry> entries = new ArrayDeque<>();
    private Appender appender;

    public ConsoleLog(SseHub sse) {
        this.sse = sse;
    }

    public synchronized void install() {
        if (appender != null) {
            return;
        }
        appender = new Appender(this);
        appender.start();
        LoggerContext context = (LoggerContext) LogManager.getContext(false);
        Configuration configuration = context.getConfiguration();
        configuration.addAppender(appender);
        LoggerConfig root = configuration.getLoggerConfig(LogManager.ROOT_LOGGER_NAME);
        root.addAppender(appender, Level.INFO, null);
        context.updateLoggers();
    }

    public synchronized void uninstall() {
        if (appender == null) {
            return;
        }
        LoggerContext context = (LoggerContext) LogManager.getContext(false);
        Configuration configuration = context.getConfiguration();
        LoggerConfig root = configuration.getLoggerConfig(LogManager.ROOT_LOGGER_NAME);
        root.removeAppender(appender.getName());
        appender.stop();
        context.updateLoggers();
        appender = null;
    }

    synchronized void add(Level level, String message) {
        long id = sequence.incrementAndGet();
        Entry entry = new Entry(id, System.currentTimeMillis(), level.name(), message);
        entries.addLast(entry);
        while (entries.size() > MAX_LINES) {
            entries.removeFirst();
        }
        sse.send("console", Map.of("seq", id, "time", entry.time, "level", entry.level, "message", entry.message));
    }

    public synchronized List<Entry> after(long afterSeq, int limit) {
        List<Entry> result = new ArrayList<>();
        for (Entry entry : entries) {
            if (entry.seq > afterSeq) {
                result.add(entry);
                if (result.size() >= limit) {
                    break;
                }
            }
        }
        return result;
    }

    public long latestSequence() {
        return sequence.get();
    }

    public record Entry(long seq, long time, String level, String message) {
    }

    private static final class Appender extends AbstractAppender {
        private final ConsoleLog owner;

        private Appender(ConsoleLog owner) {
            super("PortalWebConsole", null, null, true, Property.EMPTY_ARRAY);
            this.owner = owner;
        }

        @Override
        public void append(LogEvent event) {
            try {
                String message = event.getMessage() == null ? "" : event.getMessage().getFormattedMessage();
                Throwable thrown = event.getThrown();
                if (thrown != null) {
                    StringWriter writer = new StringWriter();
                    thrown.printStackTrace(new PrintWriter(writer));
                    String trace = writer.toString();
                    if (trace.length() > 8000) {
                        trace = trace.substring(0, 8000) + "\n... truncated";
                    }
                    message = message + "\n" + trace;
                }
                owner.add(event.getLevel(), message);
            } catch (Throwable ignored) {
                // Never let the console appender break game logging.
            }
        }
    }
}
