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

package ai.metaheuristic.ai.dispatcher.rest.v1;

import ai.metaheuristic.ai.MhComplexTestConfig;
import ai.metaheuristic.ai.SharedItEnv;
import ai.metaheuristic.ai.dispatcher.beans.SourceCodeImpl;
import ai.metaheuristic.ai.dispatcher.schedule.ScheduleTestBase;
import com.jayway.jsonpath.JsonPath;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.parallel.Execution;
import org.junit.jupiter.api.parallel.ExecutionMode;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.cache.test.autoconfigure.AutoConfigureCache;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.web.context.WebApplicationContext;

import java.time.Instant;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;
import static org.springframework.test.web.servlet.setup.MockMvcBuilders.webAppContextSetup;

/** The endpoints of the schedules over HTTP: the security filter chain, the roles and the JSON binding are the real ones. */
@SpringBootTest(classes = MhComplexTestConfig.class)
@ActiveProfiles({"dispatcher", "h2", "test", "mh-test-lm"})
@Execution(ExecutionMode.SAME_THREAD)
@AutoConfigureCache
public class ScheduleRestControllerTest extends ScheduleTestBase {

    private static final String URL = "/rest/v1/dispatcher/schedule";
    private static final String DATA = "ROLE_DATA";
    private static final String MANAGER = "ROLE_MANAGER";
    private static final String ADMIN = "ROLE_ADMIN";

    private static final String EVERY_5_MIN = "{\"kind\": \"INTERVAL\", \"timeZone\": \"America/Los_Angeles\", \"everyMinutes\": 5}";

    @Autowired private WebApplicationContext webApplicationContext;

    private MockMvc mockMvc;

    @BeforeEach
    public void setupMockMvc() {
        mockMvc = webAppContextSetup(webApplicationContext).apply(springSecurity()).build();
    }

    private String call(String role, MockHttpServletRequestBuilder request, int expectedStatus) throws Exception {
        final UsernamePasswordAuthenticationToken auth =
                new UsernamePasswordAuthenticationToken(getAccount(), null, List.of(new SimpleGrantedAuthority(role)));
        return mockMvc.perform(request.with(authentication(auth)))
                .andExpect(status().is(expectedStatus))
                .andReturn().getResponse().getContentAsString();
    }

    private String getOk(String role, String path) throws Exception {
        return call(role, get(URL + path), 200);
    }

    private String postOk(String role, String path) throws Exception {
        return call(role, post(URL + path), 200);
    }

    private static MockHttpServletRequestBuilder json(String path, String body) {
        return post(URL + path).contentType(MediaType.APPLICATION_JSON).content(body);
    }

    private String body(String name, String production, String cadence) {
        return """
                {"id": null, "name": "%s", "sourceCodeUid": "%s", "uidMatch": "EXACT", "cadence": %s,
                 "inputs": {"alpha": {"value": "a", "fireValue": null}, "nothing": {"value": null, "fireValue": null},
                            "scheduledOn": {"value": null, "fireValue": "SCHEDULED_ON"}, "firedOn": {"value": null, "fireValue": "FIRED_ON"},
                            "runId": {"value": null, "fireValue": "RUN_ID"}, "production": {"value": %s, "fireValue": null}},
                 "instances": 1, "missed": "DROP", "missedGraceSeconds": 60, "disableAfterFailures": 3, "keepRuns": 7,
                 "desc": "over HTTP", "enabled": true}
                """.formatted(name, uid, cadence, production);
    }

    private static <T> T read(String json, String path) {
        return JsonPath.read(json, path);
    }

    private static long id(String json, String path) {
        return ((Number) read(json, path)).longValue();
    }

    @Test
    public void test_theLifeOfASchedule() throws Exception {
        final String name = SharedItEnv.uniqueCode("schedule-http");

        // save
        final String saved = call(DATA, json("/schedule-save-commit", body(name, "null", EVERY_5_MIN)), 200);
        assertFalse(saved.contains("errorMessages"), saved);
        final long id = id(saved, "$.schedule.id");
        scheduleIds.add(id);
        assertEquals("ENABLED", read(saved, "$.schedule.state"));
        assertEquals("every 5 min", read(saved, "$.schedule.cadence"));
        assertEquals(5, ((List<?>) read(saved, "$.nextTimes")).size());
        assertEquals("RUN_ID", read(saved, "$.params.inputs.runId.fireValue"));
        assertEquals("DROP", read(saved, "$.params.missed"));

        // list, details
        final String list = getOk(MANAGER, "/schedules");
        assertEquals(List.of(name), read(list, "$.items[?(@.id==" + id + ")].name"));
        assertEquals(Boolean.FALSE, read(list, "$.onHold"));
        final String details = getOk(MANAGER, "/schedule/" + id);
        assertEquals(name, read(details, "$.schedule.name"));
        assertEquals("over HTTP", read(details, "$.params.desc"));

        // disable, enable
        assertEquals("OK", read(postOk(DATA, "/schedule-target-state-commit/" + id + "/DISABLED"), "$.status"));
        assertEquals("DISABLED", read(getOk(DATA, "/schedule/" + id), "$.schedule.state"));
        assertEquals("OK", read(postOk(DATA, "/schedule-target-state-commit/" + id + "/ENABLED"), "$.status"));
        assertEquals("ENABLED", read(getOk(DATA, "/schedule/" + id), "$.schedule.state"));
        call(DATA, post(URL + "/schedule-target-state-commit/" + id + "/PAUSED"), 400);

        // run now, runs
        final long runId = id(postOk(DATA, "/schedule-run-now-commit/" + id), "$.runId");
        final String runs = getOk(MANAGER, "/schedule/" + id + "/runs?page=0");
        assertEquals(runId, id(runs, "$.runs.content[0].id"));
        assertEquals("MANUAL", read(runs, "$.runs.content[0].kind"));
        assertEquals("CLAIMED", read(runs, "$.runs.content[0].state"));

        // delete
        assertEquals("OK", read(postOk(DATA, "/schedule-delete-commit/" + id), "$.status"));
        assertErrorCode("01.874.380", getOk(DATA, "/schedule/" + id));
        assertErrorCode("01.874.380", getOk(DATA, "/schedule/" + id + "/runs"));
        assertErrorCode("01.874.380", postOk(DATA, "/schedule-run-now-commit/" + id));
        assertErrorCode("01.874.380", postOk(DATA, "/schedule-delete-commit/" + id));
        scheduleIds.remove(id);
    }

    private static void assertErrorCode(String code, String json) {
        assertError(code, read(json, "$.errorMessages"));
    }

    @Test
    public void test_newProductionSchedule_comesBackDisabled() throws Exception {
        final String saved = call(ADMIN, json("/schedule-save-commit", body(SharedItEnv.uniqueCode("schedule-http"), "\"true\"", EVERY_5_MIN)), 200);
        scheduleIds.add(id(saved, "$.schedule.id"));
        assertEquals("DISABLED", read(saved, "$.schedule.state"));
        assertEquals(Boolean.TRUE, read(saved, "$.schedule.production"));
        final List<String> info = read(saved, "$.infoMessages");
        assertTrue(info.getFirst().contains("has to be enabled by an act of its own"), saved);
    }

    @Test
    public void test_preview() throws Exception {
        final String once = call(DATA, json("/schedule-preview",
                "{\"kind\": \"ONCE\", \"timeZone\": \"America/Los_Angeles\", \"startAt\": \"2099-01-01T09:00\"}"), 200);
        assertEquals("ONCE", read(once, "$.kind"));
        assertEquals(List.of(Instant.parse("2099-01-01T17:00:00Z").toEpochMilli()),
                JsonPath.<List<Number>>read(once, "$.nextTimes").stream().map(Number::longValue).toList());

        final String cron = call(DATA, json("/schedule-preview", "{\"kind\": \"CRON\", \"timeZone\": \"UTC\", \"cron\": \"0 9 * * *\"}"), 200);
        assertEquals(5, ((List<?>) read(cron, "$.nextTimes")).size());

        assertErrorCode("01.872.020", call(DATA, json("/schedule-preview", "{\"timeZone\": \"UTC\", \"everyMinutes\": 5}"), 200));
    }

    @Test
    public void test_whatWasLeftOutIsRefusedByAMessage() throws Exception {
        final String saved = call(DATA, json("/schedule-save-commit",
                "{\"name\": \"x\", \"sourceCodeUid\": \"" + uid + "\", \"instances\": 1, \"missedGraceSeconds\": 0, " +
                        "\"disableAfterFailures\": 0, \"keepRuns\": 0, \"enabled\": true}"), 200);
        final List<String> errors = read(saved, "$.errorMessages");
        assertEquals(List.of("01.562.120", "01.872.020"), errors.stream().map(e -> e.substring(0, 10)).toList(), saved);
    }

    @Test
    public void test_sourceCodes_withoutArchivedOnes() throws Exception {
        final SourceCodeImpl second = deploy(uid + "-b", 0);
        final SourceCodeImpl archived = deploy(uid + "-a", 0);
        assertFalse(sourceCodeTxServiceLocal.archiveSourceCodeById(archived.id, context()).isErrorMessages());

        final String answer = getOk(DATA, "/source-codes");
        final List<String> uids = JsonPath.<List<String>>read(answer, "$.items[*].uid").stream().filter(o -> o.startsWith(uid)).toList();
        assertEquals(List.of(uid, second.uid), uids);
        assertEquals(List.of(second.id), JsonPath.<List<Number>>read(answer, "$.items[?(@.uid=='" + second.uid + "')].id").stream().map(Number::longValue).toList());
        call(MANAGER, get(URL + "/source-codes"), 403);
    }

    @Test
    public void test_sourceCodeInputs() throws Exception {
        final String inputs = getOk(DATA, "/source-code-inputs/" + getSourceCode().id);
        assertEquals(uid, read(inputs, "$.sourceCodeUid"));
        assertEquals(List.of("alpha", "nothing", "scheduledOn", "firedOn", "runId", "production"), read(inputs, "$.inputs[*].name"));
        assertEquals(List.of(false, true, true, true, true, true), read(inputs, "$.inputs[*].nullable"));
        assertEquals(0, (int) read(inputs, "$.instances"));

        assertErrorCode("01.874.440", getOk(DATA, "/source-code-inputs/-1"));
    }

    @Test
    public void test_hold_isOfTheAdmin() throws Exception {
        call(DATA, post(URL + "/schedules-hold-commit/true"), 403);
        call(MANAGER, post(URL + "/schedules-hold-commit/true"), 403);
        assertFalse(scheduleService.isOnHold());

        assertEquals("OK", read(postOk(ADMIN, "/schedules-hold-commit/true"), "$.status"));
        assertEquals(Boolean.TRUE, read(getOk(MANAGER, "/schedules"), "$.onHold"));
        assertEquals("OK", read(postOk(ADMIN, "/schedules-hold-commit/false"), "$.status"));
        assertFalse(scheduleService.isOnHold());
    }

    @Test
    public void test_managerReadsOnly() throws Exception {
        final long id = saveAndGetId(new Request());
        call(MANAGER, json("/schedule-save-commit", body(SharedItEnv.uniqueCode("schedule-http"), "null", EVERY_5_MIN)), 403);
        call(MANAGER, json("/schedule-preview", EVERY_5_MIN), 403);
        call(MANAGER, post(URL + "/schedule-target-state-commit/" + id + "/DISABLED"), 403);
        call(MANAGER, post(URL + "/schedule-run-now-commit/" + id), 403);
        call(MANAGER, post(URL + "/schedule-delete-commit/" + id), 403);
        call("ROLE_OPERATOR", get(URL + "/schedules"), 403);
        assertEquals("ENABLED", read(getOk(MANAGER, "/schedule/" + id), "$.schedule.state"));
    }
}
