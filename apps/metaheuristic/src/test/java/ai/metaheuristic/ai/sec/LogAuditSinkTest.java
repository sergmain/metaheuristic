/*
 * Metaheuristic, Copyright (C) 2017-2026, Innovation platforms, LLC
 *
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU General Public License as published by
 * the Free Software Foundation, version 3 of the License.
 *
 * This program is distributed in the hope that it will be useful,
 * but WITHOUT ANY WARRANTY; without even the implied warranty of
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the
 * GNU General Public License for more details.
 *
 * You should have received a copy of the GNU General Public License
 * along with this program.  If not, see <https://www.gnu.org/licenses/>.
 */

package ai.metaheuristic.ai.sec;

import ai.metaheuristic.threea.spi.MhAuditEvent;
import ai.metaheuristic.threea.spi.MhAuditEventType;
import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.parallel.Execution;
import org.junit.jupiter.api.parallel.ExecutionMode;
import org.slf4j.LoggerFactory;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Plan 079, Phase 7 - the line {@link LogAuditSink} writes. Every {@code @Test} filters the shared logger's lines by a
 * subject of its own.
 *
 * @author Sergio Lissner
 * Date: 12/15/2026
 */
@Execution(ExecutionMode.CONCURRENT)
public class LogAuditSinkTest {

    private static List<String> recordAndRead(MhAuditEvent event, String marker) {
        final Logger logger = (Logger) LoggerFactory.getLogger(LogAuditSink.AUDIT_LOGGER);
        logger.setLevel(Level.INFO);
        final ListAppender<ILoggingEvent> appender = new ListAppender<>();
        appender.start();
        logger.addAppender(appender);
        try {
            new LogAuditSink().record(event);
        }
        finally {
            logger.detachAppender(appender);
        }
        final List<ILoggingEvent> events;
        synchronized (appender) {
            events = List.copyOf(appender.list);
        }
        return events.stream().map(ILoggingEvent::getFormattedMessage).filter(m -> m.contains(marker)).toList();
    }

    @Test
    public void test_oneLineWithEveryField() {
        final String subject = "subject-" + UUID.randomUUID();
        final List<String> lines = recordAndRead(new MhAuditEvent(MhAuditEventType.LOGIN, Instant.EPOCH, "local", subject, 2L, 42L,
                Map.of("b", "2", "a", "1")), subject);

        assertEquals(List.of("type=LOGIN mechanism=local subject=" + subject + " company=2 account=42 details={a=1, b=2}"), lines);
    }

    @Test
    public void test_aSubjectCannotForgeASecondLine() {
        final String marker = "forge-" + UUID.randomUUID();
        final List<String> lines = recordAndRead(new MhAuditEvent(MhAuditEventType.AUTH_FAILURE, Instant.EPOCH, null,
                marker + "\r\ntype=LOGIN subject=admin", null, null, Map.of("reason", "x\ny")), marker);

        assertEquals(1, lines.size(), lines.toString());
        assertFalse(lines.getFirst().contains("\n") || lines.getFirst().contains("\r"), lines.getFirst());
        assertTrue(lines.getFirst().contains("subject=" + marker + "__type=LOGIN subject=admin"), lines.getFirst());
        assertTrue(lines.getFirst().contains("reason=x_y"), lines.getFirst());
    }
}
