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

package ai.metaheuristic.aws.threea;

import ai.metaheuristic.ai.sec.ThreeAConfig;
import ai.metaheuristic.threea.spi.MhAuditEvent;
import ai.metaheuristic.threea.spi.MhAuditEventType;
import ai.metaheuristic.threea.spi.MhAuditSink;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.parallel.Execution;
import org.junit.jupiter.api.parallel.ExecutionMode;
import org.springframework.beans.factory.config.BeanFactoryPostProcessor;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.mock.env.MockEnvironment;
import tools.jackson.databind.json.JsonMapper;

import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.junit.jupiter.api.Assertions.*;

/**
 * plan 079, Phase 21 - the AWS audit sink: each event is one JSON line on stdout with type, time, mechanism, subject and
 * company; a subject with a line break stays one line; lines of events recorded at once never interleave; and one
 * switch, {@code mh.3a.audit.sink}, picks the sink - the log one by default, the JSON one instead of it.
 *
 * @author Sergio Lissner
 * Date: 12/15/2026
 */
@Execution(ExecutionMode.CONCURRENT)
public class JsonStdoutAuditSinkTest {

    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final Instant AT = Instant.parse("2026-12-15T12:00:00.123Z");

    @Test
    public void test_eachEventIsOneJsonLine() {
        for (MhAuditEventType type : MhAuditEventType.values()) {
            final List<String> lines = recorded(new MhAuditEvent(type, AT, "iam", IamTestSigning.PROCESSOR_ROLE, 1L, 701L,
                    Map.of("reason", "no-mapping", "path", "/rest/v1/srv-v2/x")));

            assertEquals(1, lines.size(), type.name());
            final Map<String, Object> line = parse(lines.getFirst());
            assertEquals(List.of("category", "type", "time", "mechanism", "subject", "company", "account", "details"), List.copyOf(line.keySet()));
            assertEquals("mh.audit", line.get("category"));
            assertEquals(type.name(), line.get("type"), "PHASE #21: type");
            assertEquals("2026-12-15T12:00:00.123Z", line.get("time"), "PHASE #21: time");
            assertEquals("iam", line.get("mechanism"), "PHASE #21: mechanism");
            assertEquals(IamTestSigning.PROCESSOR_ROLE, line.get("subject"), "PHASE #21: subject");
            assertEquals(1, ((Number) line.get("company")).intValue(), "PHASE #21: company");
            assertEquals(701, ((Number) line.get("account")).intValue());
            assertEquals(Map.of("path", "/rest/v1/srv-v2/x", "reason", "no-mapping"), line.get("details"));
            assertTrue(lines.getFirst().indexOf("\"path\"") < lines.getFirst().indexOf("\"reason\""), "the details sorted by key");
        }
    }

    @Test
    public void test_whatTheEventDoesntHaveIsNull() {
        final Map<String, Object> line = parse(recorded(new MhAuditEvent(MhAuditEventType.AUTH_FAILURE, AT, null, null, null, null, Map.of())).getFirst());

        for (String field : List.of("mechanism", "subject", "company", "account")) {
            assertTrue(line.containsKey(field), field);
            assertNull(line.get(field), field);
        }
        assertEquals(Map.of(), line.get("details"));
    }

    @Test
    public void test_aSubjectWithALineBreakStaysOneLine() {
        final String forged = "bob@079.test\n{\"category\":\"mh.audit\",\"type\":\"LOGIN\"}\r";

        final List<String> lines = recorded(new MhAuditEvent(MhAuditEventType.AUTH_FAILURE, AT, "local", forged, null, null,
                Map.of("reason", "a\nb")));

        assertEquals(1, lines.size(), "PHASE #21: a subject taken from a request can't forge a second line");
        assertEquals(forged, parse(lines.getFirst()).get("subject"));
    }

    @Test
    public void test_eventsRecordedAtOnceNeverInterleave() throws Exception {
        final ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        final JsonStdoutAuditSink sink = new JsonStdoutAuditSink(new PrintStream(bytes, false, UTF_8));
        final ExecutorService pool = Executors.newFixedThreadPool(8);
        try {
            for (int t = 0; t < 8; t++) {
                final int thread = t;
                pool.submit(() -> {
                    for (int i = 0; i < 200; i++) {
                        sink.record(new MhAuditEvent(MhAuditEventType.ACCESS_DENIED, AT, "sso", "user-" + thread + "-" + i, 2L, null,
                                Map.of("path", "/rest/v1/dispatcher/" + "x".repeat(100))));
                    }
                });
            }
        }
        finally {
            pool.shutdown();
            assertTrue(pool.awaitTermination(30, TimeUnit.SECONDS));
        }
        final List<String> lines = lines(bytes);
        assertEquals(1600, lines.size());
        lines.forEach(l -> assertEquals("ACCESS_DENIED", parse(l).get("type"), l));
    }

    @Test
    public void test_oneSwitchPicksTheSink() {
        assertEquals(List.of("logAuditSink"), sinks(null), "the default - the log category mh.audit");
        assertEquals(List.of("logAuditSink"), sinks("log"));
        assertEquals(List.of("jsonStdoutAuditSink"), sinks("json-stdout"), "PHASE #21: the AWS assembly's - and only it");
    }

    // ---------------------------------------------------------------------------------------------------------

    /** The MhAuditSink beans of srv's ThreeAConfig and this module's configuration, none of them created. */
    private static List<String> sinks(String value) {
        final MockEnvironment environment = new MockEnvironment();
        if (value != null) {
            environment.setProperty(ThreeAConfig.AUDIT_SINK, value);
        }
        try (AnnotationConfigApplicationContext context = new AnnotationConfigApplicationContext()) {
            context.setEnvironment(environment);
            context.register(ThreeAConfig.class, AwsAuditConfiguration.class);
            // ThreeAConfig's other beans need Globals - nothing is created, the definitions are what is checked
            context.addBeanFactoryPostProcessor((BeanFactoryPostProcessor) bf ->
                    Arrays.stream(bf.getBeanDefinitionNames()).forEach(n -> bf.getBeanDefinition(n).setLazyInit(true)));
            context.refresh();
            return List.of(context.getBeanNamesForType(MhAuditSink.class, true, false));
        }
    }

    private static List<String> recorded(MhAuditEvent event) {
        final ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        new JsonStdoutAuditSink(new PrintStream(bytes, false, UTF_8)).record(event);
        return lines(bytes);
    }

    private static List<String> lines(ByteArrayOutputStream bytes) {
        final String all = bytes.toString(UTF_8);
        assertTrue(all.endsWith(System.lineSeparator()), "every line ends");
        return new ArrayList<>(all.lines().toList());
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> parse(String line) {
        return (Map<String, Object>) JSON.readValue(line, LinkedHashMap.class);
    }
}
