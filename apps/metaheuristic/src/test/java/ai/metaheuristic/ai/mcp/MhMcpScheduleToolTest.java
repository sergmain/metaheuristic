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

package ai.metaheuristic.ai.mcp;

import ai.metaheuristic.ai.MhComplexTestConfig;
import ai.metaheuristic.ai.SharedItEnv;
import ai.metaheuristic.ai.dispatcher.context.UserContextService;
import ai.metaheuristic.ai.dispatcher.schedule.ScheduleEnums;
import ai.metaheuristic.ai.dispatcher.schedule.ScheduleTestBase;
import ai.metaheuristic.ai.dispatcher.schedule.ScheduleTickService;
import ai.metaheuristic.ai.yaml.schedule.ScheduleParams;
import com.jayway.jsonpath.JsonPath;
import io.modelcontextprotocol.common.McpTransportContext;
import io.modelcontextprotocol.server.McpAsyncServerExchange;
import io.modelcontextprotocol.server.McpSyncServerExchange;
import io.modelcontextprotocol.spec.McpSchema.CallToolRequest;
import io.modelcontextprotocol.spec.McpSchema.CallToolResult;
import io.modelcontextprotocol.spec.McpSchema.TextContent;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.parallel.Execution;
import org.junit.jupiter.api.parallel.ExecutionMode;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.cache.test.autoconfigure.AutoConfigureCache;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.test.context.ActiveProfiles;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.*;

/** The seven tools of the schedules, called through their handlers as the MCP server does. */
@SpringBootTest(classes = MhComplexTestConfig.class)
@ActiveProfiles({"dispatcher", "h2", "test", "mh-test-lm"})
@Execution(ExecutionMode.SAME_THREAD)
@AutoConfigureCache
public class MhMcpScheduleToolTest extends ScheduleTestBase {

    @Autowired private UserContextService userContextService;
    @Autowired private ScheduleTickService scheduleTickService;

    private CallToolResult call(String tool, Map<String, Object> arguments) {
        final Authentication authentication = new UsernamePasswordAuthenticationToken(getAccount(), null, List.of());
        final McpSyncServerExchange exchange = new McpSyncServerExchange(new McpAsyncServerExchange(
                null, null, null, null, McpTransportContext.create(Map.of("authentication", authentication))));
        return new MhMcpToolDefinitions(null, null, null, null, null, null, null, null, null, null, userContextService, null, null,
                null, null, null, null, null, null, null, null, null, null, null, null, scheduleService, scheduleTickService)
                .getAllToolSpecifications().stream()
                .filter(s -> tool.equals(s.tool().name()))
                .findFirst()
                .orElseThrow(() -> new AssertionError("not registered: " + tool))
                .callHandler().apply(exchange, CallToolRequest.builder(tool).arguments(arguments).build());
    }

    private static String textOf(CallToolResult result) {
        return result.content().stream().map(c -> ((TextContent) c).text()).collect(Collectors.joining());
    }

    private String ok(String tool, Map<String, Object> arguments) {
        final CallToolResult result = call(tool, arguments);
        assertNotEquals(Boolean.TRUE, result.isError(), textOf(result));
        return textOf(result);
    }

    private String error(String tool, Map<String, Object> arguments) {
        final CallToolResult result = call(tool, arguments);
        assertEquals(Boolean.TRUE, result.isError(), textOf(result));
        return textOf(result);
    }

    private static <T> T read(String text, String path) {
        // the answer about a saved schedule has some lines in front of its JSON
        return JsonPath.read(text.substring(text.indexOf('{')), path);
    }

    /** Arguments which are accepted, with {@code kind} still to be added. */
    private Map<String, Object> arguments(String name) {
        final Map<String, Object> inputs = new HashMap<>();
        inputs.put("alpha", "a");
        inputs.put("nothing", null);
        inputs.put("production", null);
        final Map<String, Object> arguments = new HashMap<>();
        arguments.put("name", name);
        arguments.put("sourceCodeUid", uid);
        arguments.put("timeZone", LA);
        arguments.put("inputs", inputs);
        arguments.put("fireValues", Map.of("scheduledOn", "SCHEDULED_ON", "firedOn", "FIRED_ON", "runId", "RUN_ID"));
        return arguments;
    }

    private long upserted(String answer) {
        final long id = ((Number) read(answer, "$.schedule.id")).longValue();
        scheduleIds.add(id);
        return id;
    }

    @Test
    public void test_theLifeOfASchedule() {
        final String name = SharedItEnv.uniqueCode("schedule-mcp");
        final Map<String, Object> arguments = arguments(name);
        arguments.put("kind", "CRON");
        arguments.put("cron", "0 9 * * *");

        // make
        final String answer = ok("mh_upsert_schedule", arguments);
        final long id = upserted(answer);
        assertTrue(answer.startsWith("REPEATS: cron 0 9 * * *, " + LA + ", until somebody disables it. Next times: "), answer);
        assertTrue(answer.contains("a new schedule was created"), answer);
        assertEquals("ENABLED", read(answer, "$.schedule.state"));
        assertEquals(5, ((List<?>) read(answer, "$.nextTimes")).size());
        assertTrue(((String) read(answer, "$.nextTimes[0]")).matches("\\d{4}-\\d\\d-\\d\\dT09:00:00-0[78]:00"), answer);

        // the defaults, and what was given
        final ScheduleParams params = schedule(id).getScheduleParams();
        assertEquals(1, params.instances);
        assertEquals(ScheduleEnums.Missed.FIRE_ONCE, params.missed);
        assertEquals(120, params.missedGraceSeconds);
        assertEquals(5, params.disableAfterFailures);
        assertEquals(0, params.keepRuns);
        assertEquals(ScheduleEnums.UidMatch.EXACT, params.uidMatch);
        assertEquals(new ScheduleParams.InputValue("a", null), params.inputs.get("alpha"));
        assertEquals(new ScheduleParams.InputValue(null, null), params.inputs.get("nothing"));
        assertEquals(new ScheduleParams.InputValue(null, ScheduleEnums.FireValue.RUN_ID), params.inputs.get("runId"));

        // read
        final String list = ok("mh_list_schedules", Map.of());
        assertEquals(List.of("REPEATS: cron 0 9 * * *, " + LA), read(list, "$.schedules[?(@.id==" + id + ")].fires"));
        assertEquals(Boolean.FALSE, read(list, "$.onHold"));

        // the same name - the same schedule
        arguments.put("instances", 2);
        final String changed = ok("mh_upsert_schedule", arguments);
        assertEquals(id, upserted(changed));
        assertTrue(changed.contains("the existing schedule #" + id + " was changed"), changed);
        assertEquals(2, schedule(id).getScheduleParams().instances);

        // run now
        final String now = ok("mh_run_schedule_now", Map.of("scheduleId", id));
        final String details = ok("mh_get_schedule", Map.of("scheduleId", id));
        assertEquals((Integer) read(now, "$.runId"), read(details, "$.runs[0].id"));
        assertEquals("CLAIMED", read(details, "$.runs[0].state"));

        // disable, enable, delete
        assertEquals("DISABLED", read(ok("mh_schedule_target_state", Map.of("scheduleId", id, "state", "DISABLED")), "$.state"));
        assertEquals("CANCELLED", read(ok("mh_get_schedule", Map.of("scheduleId", id, "maxRuns", 1)), "$.runs[0].state"));
        assertEquals("ENABLED", read(ok("mh_schedule_target_state", Map.of("scheduleId", id, "state", "ENABLED")), "$.state"));
        assertEquals((int) id, (int) read(ok("mh_delete_schedule", Map.of("scheduleId", id)), "$.deleted"));
        assertTrue(error("mh_get_schedule", Map.of("scheduleId", id)).contains("01.874.380"));
        scheduleIds.remove(id);
    }

    @Test
    public void test_once() {
        final Map<String, Object> arguments = arguments(SharedItEnv.uniqueCode("schedule-mcp"));
        arguments.put("kind", "ONCE");
        arguments.put("startAt", "2099-01-01T09:00");

        final String answer = ok("mh_upsert_schedule", arguments);
        upserted(answer);
        assertTrue(answer.startsWith("fires once at 2099-01-01 09:00, " + LA + "\n"), answer);
        assertEquals(List.of("2099-01-01T09:00:00-08:00"), read(answer, "$.nextTimes"));
        assertEquals("2099-01-01T09:00:00-08:00", read(answer, "$.startOn"));
    }

    @Test
    public void test_newProductionSchedule_isDisabled() {
        final Map<String, Object> arguments = arguments(SharedItEnv.uniqueCode("schedule-mcp"));
        arguments.put("kind", "INTERVAL");
        arguments.put("everyMinutes", 5);
        arguments.put("enabled", true);
        //noinspection unchecked
        ((Map<String, Object>) arguments.get("inputs")).put("production", "true");

        final String answer = ok("mh_upsert_schedule", arguments);
        final long id = upserted(answer);
        assertTrue(answer.contains("is DISABLED: nothing fires until mh_schedule_target_state enables it"), answer);
        assertEquals("DISABLED", read(answer, "$.schedule.state"));
        assertEquals(Boolean.TRUE, read(answer, "$.schedule.production"));

        ok("mh_schedule_target_state", Map.of("scheduleId", id, "state", "ENABLED"));
        assertEquals(ScheduleEnums.State.ENABLED, stateOf(id));
    }

    private void assertUpsertRefused(String expected, Map<String, Object> change) {
        final String name = SharedItEnv.uniqueCode("schedule-mcp");
        final Map<String, Object> arguments = arguments(name);
        arguments.putAll(change);
        final String text = error("mh_upsert_schedule", arguments);
        assertTrue(text.contains(expected), "expected: " + expected + ", actual: " + text);
        assertNull(scheduleRepository.findByCompanyIdAndName(getCompany().getUniqueId(), name));
    }

    @Test
    public void test_whatIsRefused() {
        assertUpsertRefused("Required parameter 'kind' is missing", Map.of("everyMinutes", 5));
        assertUpsertRefused("01.260.920", Map.of("kind", "DAILY"));
        assertUpsertRefused("01.872.080", Map.of("kind", "ONCE", "startAt", "2099-01-01T09:00", "cron", "0 9 * * *"));
        assertUpsertRefused("01.260.930", Map.of("kind", "ONCE", "startAt", "2099-01-01T09:00:00-08:00"));
        assertUpsertRefused("01.260.860", Map.of("kind", "INTERVAL", "everyMinutes", 5, "fireValues", Map.of("alpha", "RUN_ID")));
        assertUpsertRefused("01.260.920", Map.of("kind", "INTERVAL", "everyMinutes", 5, "fireValues", Map.of("runId", "NOW")));
        assertUpsertRefused("01.260.870", Map.of("kind", "INTERVAL", "everyMinutes", 5, "inputs", "alpha=a"));
        assertUpsertRefused("01.562.120", Map.of("kind", "INTERVAL", "everyMinutes", 5, "inputs", Map.of()));

        final long id = saveAndGetId(new Request());
        assertTrue(error("mh_schedule_target_state", Map.of("scheduleId", id, "state", "COMPLETED")).contains("01.874.100"));
        assertTrue(error("mh_get_schedule", Map.of("scheduleId", id, "maxRuns", 0)).contains("01.260.840"));
    }

    @Test
    public void test_hold() {
        final long id = saveAndGetId(new Request());
        assertEquals(Boolean.TRUE, read(ok("mh_hold_schedules", Map.of("hold", true)), "$.onHold"));
        assertEquals(Boolean.TRUE, read(ok("mh_list_schedules", Map.of()), "$.onHold"));
        assertTrue(error("mh_run_schedule_now", Map.of("scheduleId", id)).contains("01.874.160"));
        assertEquals(Boolean.FALSE, read(ok("mh_hold_schedules", Map.of("hold", false)), "$.onHold"));
        ok("mh_run_schedule_now", Map.of("scheduleId", id));
    }
}
