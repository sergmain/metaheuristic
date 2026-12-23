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

import io.modelcontextprotocol.server.McpServerFeatures;
import io.modelcontextprotocol.spec.McpSchema.CallToolRequest;
import io.modelcontextprotocol.spec.McpSchema.CallToolResult;
import io.modelcontextprotocol.spec.McpSchema.TextContent;
import io.modelcontextprotocol.spec.McpSchema.Tool;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.parallel.Execution;
import org.junit.jupiter.api.parallel.ExecutionMode;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Pins the pairing of each static tool definition to its handler method reference.
 *
 * <p>Tool metadata and behaviour are declared separately - {@code xxxTool(this::handleXxx)} - and
 * every handler shares one signature, so swapping two method references compiles cleanly and the
 * server would answer the wrong tool. Nothing but a test catches that.
 *
 * <p>The probe: each handler resolves its required argument first, before touching any service, so
 * calling it with no arguments reports the parameter name the handler actually asked for. That name
 * must be the one its own tool declares. All services are null here - reaching one is itself a
 * wiring failure, and is reported as such rather than as an NPE.
 *
 * @author Serge
 * Date: 8/10/2026
 */
@Execution(ExecutionMode.CONCURRENT)
public class MhMcpToolWiringTest {

    /** Tool name -> the argument its handler must ask for. Kept explicit so a swap is visible here. */
    // ❗ Each value is the FIRST entry of that tool's own declared 'required' list, read off its
    // Tool.builder(...) declaration and NOT off the handler. That is what makes the assertion mean
    // something: the declaration and the handler are two independent statements of one contract, and
    // this test fails when they disagree. A value copied from the handler would only agree with itself.
    private static final Map<String, String> REQUIRED_ARG = new LinkedHashMap<>() {{
        put("mh_get_variable_info", "variableId");
        put("mh_get_variable_content", "variableId");
        put("mh_create_exec_context", "sourceCodeId");
        put("mh_create_exec_context_with_variables", "sourceCodeId");
        put("mh_exec_context_target_state", "execContextId");
        put("mh_get_task_info", "taskId");
        put("mh_reset_task", "taskId");
        put("mh_get_exec_context_info", "execContextId");
        // the long-poll resolves the ExecContext before 'until', so a swap with another execContextId tool is caught by
        // MhMcpWaitExecContextToolTest, which calls it by name and reads its own rejections
        put("mh_wait_exec_context", "execContextId");
        // 041 Phase 12: the three state tools are keyed by the ExecContext and read its segments
        put("mh_get_exec_context_graph", "execContextId");
        put("mh_get_exec_context_task_state", "execContextId");
        put("mh_get_exec_context_variable_state", "execContextId");
        put("mh_get_source_code", "sourceCodeId");
        put("mh_archive_source_code", "sourceCodeId");
        put("mh_get_meta_storage_record", "id");
        // natural-key addressed: companyId is the first segment of the key and the first argument asked for
        put("mh_select_meta_storage_record", "companyId");
        put("mh_delete_meta_storage_record", "companyId");
        put("mh_list_meta_storage_rec_keys", "companyId");
        put("mh_upsert_meta_storage_record", "companyId");
        // whole-table and registry tools: every one of them is scoped to a company, so companyId leads
        // their declared key as well - which is why a swap WITHIN this group cannot be caught by the
        // argument name alone, and test_everyToolIsRegisteredExactlyOnce carries the weight for them
        put("mh_drop_meta_storage_table", "companyId");
        put("mh_list_meta_storage_types", "companyId");
        put("mh_list_meta_storage_registry", "companyId");
        put("mh_get_meta_storage_registry", "companyId");
        put("mh_upsert_meta_storage_registry", "companyId");
        // both clone tools are scoped to a company as well, so a swap between them is caught by
        // MhMcpMetaStorageToolTest, which calls each by name and reads which store it wrote
        put("mh_clone_meta_storage_table", "companyId");
        put("mh_copy_meta_storage_table_between_domains", "companyId");
        // not an id: this one is resolved from a repo url, and 'repo' is the first argument its handler asks for
        put("mh_import_bundle_from_git", "repo");
        // the company whose Key Vault is checked - the only argument it takes
        put("mh_vault_status", "companyId");
        // both dispatcher-event tools read a range of months and lead with its start, so the argument name alone
        // can't tell them apart; MhMcpDispatcherEventToolTest calls each by name and reads its own result shape
        put("mh_list_dispatcher_event_types", "fromPeriod");
        put("mh_list_dispatcher_events", "fromPeriod");
        // four of these are keyed by the schedule, so a swap between them is caught by MhMcpScheduleToolTest, which calls
        // each by name and reads what it did
        put("mh_get_schedule", "scheduleId");
        put("mh_upsert_schedule", "name");
        put("mh_schedule_target_state", "scheduleId");
        put("mh_run_schedule_now", "scheduleId");
        put("mh_delete_schedule", "scheduleId");
        put("mh_hold_schedules", "hold");
    }};

    /** Take no arguments, so the probe above cannot reach them. */
    private static final Set<String> NO_ARG_TOOLS = Set.of("mh_list_source_codes", "mh_list_processors", "mh_execution_gate_status", "mh_list_schedules");

    private static List<McpServerFeatures.SyncToolSpecification> specs() {
        return new MhMcpToolDefinitions(null, null, null, null, null, null, null, null, null, null, null, null, null, null, null, null, null, null, null, null, null, null, null, null, null, null, null)
                .getAllToolSpecifications();
    }

    private static String textOf(CallToolResult result) {
        return result.content().stream()
                .map(c -> ((TextContent) c).text())
                .collect(Collectors.joining());
    }

    /**
     * Tool metadata is constant data, so it is built once at class-init and handed out by reference.
     * Two calls must yield the very same {@link io.modelcontextprotocol.spec.McpSchema.Tool} instances -
     * equal-but-distinct objects would mean the declarations are being rebuilt per call again.
     */
    @Test
    public void test_toolMetadataIsBuiltOnceNotPerCall() {
        Map<String, Tool> first = specs().stream()
                .collect(Collectors.toMap(s -> s.tool().name(), McpServerFeatures.SyncToolSpecification::tool));

        specs().forEach(s -> assertSame(first.get(s.tool().name()), s.tool(), s.tool().name()));
    }

    @Test
    public void test_everyToolIsRegisteredExactlyOnce() {
        List<String> names = specs().stream().map(s -> s.tool().name()).toList();

        assertEquals(names.size(), Set.copyOf(names).size(), "duplicate tool registered: " + names);
        Set<String> expected = new java.util.HashSet<>(REQUIRED_ARG.keySet());
        expected.addAll(NO_ARG_TOOLS);
        assertEquals(expected, Set.copyOf(names));
    }

    /** The wiring pin: a handler paired with the wrong tool asks for the wrong argument. */
    @Test
    public void test_eachHandlerIsPairedWithItsOwnTool() {
        specs().stream()
                .filter(s -> !NO_ARG_TOOLS.contains(s.tool().name()))
                .forEach(s -> {
                    String toolName = s.tool().name();
                    String expectedArg = REQUIRED_ARG.get(toolName);
                    assertNotNull(expectedArg, "unknown tool, update this test: " + toolName);

                    CallToolResult result = s.callHandler()
                            .apply(null, CallToolRequest.builder(toolName).arguments(Map.of()).build());

                    assertEquals(Boolean.TRUE, result.isError(), toolName);
                    String text = textOf(result);
                    assertTrue(text.contains("Required parameter '" + expectedArg + "' is missing"),
                            toolName + " is wired to a handler that asked for something else: " + text);
                });
    }

    /** The no-argument tools still reach a handler rather than failing to resolve one. */
    @Test
    public void test_noArgToolsAreWired() {
        for (String toolName : NO_ARG_TOOLS) {
            McpServerFeatures.SyncToolSpecification spec = specs().stream()
                    .filter(s -> toolName.equals(s.tool().name()))
                    .findFirst()
                    .orElseThrow(() -> new AssertionError("not registered: " + toolName));

            CallToolResult result = spec.callHandler()
                    .apply(null, CallToolRequest.builder(toolName).arguments(Map.of()).build());

            // no required argument to probe, so it runs on to the null service - reaching it proves
            // a handler is attached, and the guard turns the failure into a readable tool error
            assertEquals(Boolean.TRUE, result.isError(), toolName);
            assertFalse(textOf(result).isBlank(), toolName);
        }
    }
}
