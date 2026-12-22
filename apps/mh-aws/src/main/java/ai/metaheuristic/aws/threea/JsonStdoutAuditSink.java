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

import ai.metaheuristic.threea.spi.MhAuditEvent;
import ai.metaheuristic.threea.spi.MhAuditSink;
import tools.jackson.databind.json.JsonMapper;

import java.io.PrintStream;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.TreeMap;

/**
 * plan 079, item 21 - the audit sink of the {@code aws} implementation: one JSON line per event on stdout, delivered
 * to CloudWatch Logs by the task's {@code awslogs} driver - no SDK call, no extra permission. Written to stdout itself,
 * not through the logging framework, so the line is the JSON alone and a CloudWatch metric filter can match its
 * fields ({@code { $.category = "mh.audit" && $.type = "AUTH_FAILURE" }}).
 *
 * <pre>
 * {"category":"mh.audit","type":"...","time":"2026-12-15T12:00:00Z","mechanism":"...","subject":"...",
 *  "company":1,"account":7,"details":{...}}
 * </pre>
 * Every field is there, {@code null} when the event has no value for it; the details are sorted by key. JSON escapes CR
 * and LF, so a subject taken from a request can't forge a second line.
 */
public final class JsonStdoutAuditSink implements MhAuditSink {

    public static final String CATEGORY = "mh.audit";

    private static final JsonMapper JSON = JsonMapper.builder().build();

    private final PrintStream out;

    /** @param out stdout - {@code System.out} */
    public JsonStdoutAuditSink(PrintStream out) {
        this.out = out;
    }

    @Override
    public void record(MhAuditEvent event) {
        final String line = lineOf(event);
        synchronized (out) {
            out.println(line);
            out.flush();
        }
    }

    static String lineOf(MhAuditEvent event) {
        final Map<String, Object> line = new LinkedHashMap<>();
        line.put("category", CATEGORY);
        line.put("type", event.type().name());
        line.put("time", event.at().toString());
        line.put("mechanism", event.mechanism());
        line.put("subject", event.subject());
        line.put("company", event.companyUniqueId());
        line.put("account", event.accountId());
        line.put("details", new TreeMap<>(event.details()));
        return JSON.writeValueAsString(line);
    }
}
