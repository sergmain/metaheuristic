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

import ai.metaheuristic.ai.Globals;
import ai.metaheuristic.ai.MhComplexTestConfig;
import ai.metaheuristic.ai.SharedItEnv;
import ai.metaheuristic.ai.dispatcher.context.UserContextService;
import ai.metaheuristic.ai.dispatcher.source_code.SourceCodeService;
import ai.metaheuristic.ai.dispatcher.source_code.SourceCodeTxService;
import ai.metaheuristic.ai.preparing.PreparingSourceCode;
import ai.metaheuristic.api.EnumsApi;
import ai.metaheuristic.api.data.source_code.SourceCodeApiData;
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
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.*;

/**
 * {@code mh_list_source_codes} against the real {@code SourceCodeTxService} and a company that holds more SourceCodes
 * than one page of the dispatcher's source-code table ({@code mh.dispatcher.rows-limit.source-code}). The service pins
 * the page size to that limit whatever the caller asks for, which is how the UI pages; the tool must page the same way,
 * or every SourceCode past the first page is invisible to an MCP caller.
 *
 * <p>The MCP tool bean exists only under the 'mcp' profile, which this context doesn't run, so the definitions are
 * built here with the two real services the tool reads; every other collaborator is null and reaching one would
 * fail the test. The caller's company comes from an authenticated principal in the exchange's transport context,
 * exactly where {@code MhMcpServerConfig} puts it.
 *
 * @author Serge
 * Date: 12/4/2026
 */
@SpringBootTest(classes = MhComplexTestConfig.class)
@ActiveProfiles({"dispatcher", "h2", "test", "mh-test-lm"})
@Execution(ExecutionMode.SAME_THREAD)
@AutoConfigureCache
public class MhMcpListSourceCodesToolTest extends PreparingSourceCode {

    private static final String TOOL = "mh_list_source_codes";
    private static final ObjectMapper JSON = new ObjectMapper();

    @Autowired private Globals globals;
    @Autowired private SourceCodeService sourceCodeService;
    @Autowired private SourceCodeTxService sourceCodeTxService;
    @Autowired private UserContextService userContextService;

    @Override
    public SourceCodeUriAndLang getSourceCodeAndLang() {
        return new SourceCodeUriAndLang("inline://mcp-list-source-codes", EnumsApi.SourceCodeLang.mhsc, mhsc("test-mcp-list-source-codes-1.0"));
    }

    private static String mhsc(String uid) {
        return """
                source "%s" {
                    step := internal mh.nop {
                    }
                }
                """.formatted(uid);
    }

    private CallToolResult call(Map<String, Object> arguments) {
        final Authentication authentication = new UsernamePasswordAuthenticationToken(getAccount(), null, List.of());
        final McpSyncServerExchange exchange = new McpSyncServerExchange(new McpAsyncServerExchange(
                null, null, null, null, McpTransportContext.create(Map.of("authentication", authentication))));
        return new MhMcpToolDefinitions(null, null, null, null, null, null, null, null, null, null, userContextService, null, null, null, null, null, null, sourceCodeTxService, null, null, null, null, null, null, null, null, null)
                .getAllToolSpecifications().stream()
                .filter(s -> TOOL.equals(s.tool().name()))
                .findFirst()
                .orElseThrow(() -> new AssertionError("not registered: " + TOOL))
                .callHandler().apply(exchange, CallToolRequest.builder(TOOL).arguments(arguments).build());
    }

    private static String textOf(CallToolResult result) {
        return result.content().stream().map(c -> ((TextContent) c).text()).collect(Collectors.joining());
    }

    private JsonNode listOf(Map<String, Object> arguments) {
        final CallToolResult result = call(arguments);
        assertNotEquals(Boolean.TRUE, result.isError(), textOf(result));
        return JSON.readTree(textOf(result));
    }

    private static Set<String> uidsOf(JsonNode items) {
        final Set<String> uids = new LinkedHashSet<>();
        for (JsonNode item : items) {
            uids.add(item.get("uid").asString());
        }
        return uids;
    }

    /**
     * @return the uids in creation order - ascending id, so the first one is the oldest
     */
    private List<String> createSourceCodes(int count) {
        final String run = SharedItEnv.uniqueCode("test-mcp-list-sc").replace('_', '-');
        final List<String> uids = new ArrayList<>();
        for (int i = 0; i < count; i++) {
            final String uid = run + "-" + i + "-1.0";
            final SourceCodeApiData.SourceCodeResult r = sourceCodeService.createSourceCode(mhsc(uid), EnumsApi.SourceCodeLang.mhsc, getCompany().uniqueId);
            assertFalse(r.isErrorMessages(), r.getErrorMessagesAsStr());
            uids.add(uid);
        }
        return uids;
    }

    @Test
    public void test_listSourceCodes_pagesTheWayTheUiDoes() {
        final int pageSize = globals.dispatcher.rowsLimit.sourceCode;
        final List<String> uids = createSourceCodes(pageSize + 1);
        final String oldest = uids.getFirst();

        // the listing is id-descending, so the first page holds the newest pageSize SourceCodes of the company;
        // no 'page' argument is page 0, as for the UI
        final JsonNode first = listOf(Map.of());
        assertTrue(first.isObject(), "a page - {content, page} as the UI gets it from REST: " + first);
        final JsonNode firstPage = first.get("page");
        assertEquals(pageSize, firstPage.get("size").asInt(), "the page size is the dispatcher's, not the caller's");
        assertEquals(0, firstPage.get("number").asInt());
        final long total = firstPage.get("totalElements").asLong();
        assertTrue(total >= uids.size(), "the company holds at least the " + uids.size() + " SourceCodes created here, totalElements: " + total);
        final int totalPages = firstPage.get("totalPages").asInt();
        assertEquals((total + pageSize - 1) / pageSize, totalPages);
        assertEquals(pageSize, first.get("content").size());
        final Set<String> firstUids = uidsOf(first.get("content"));
        assertFalse(firstUids.contains(oldest), "the oldest of the " + uids.size() + " SourceCodes must fall off the first page");
        assertTrue(firstUids.containsAll(uids.subList(1, uids.size())), "the newest " + pageSize + " must all be on the first page: " + firstUids);

        // page 1 continues where page 0 stopped - the oldest of the run is the next one by descending id
        final JsonNode second = listOf(Map.of("page", 1));
        assertEquals(1, second.get("page").get("number").asInt());
        assertEquals(total, second.get("page").get("totalElements").asLong());
        assertEquals(oldest, second.get("content").get(0).get("uid").asString(), "'" + oldest + "' must open page 1");

        // walking every page, as the UI does, lists each SourceCode of the company exactly once
        final List<String> all = new ArrayList<>();
        for (int p = 0; p < totalPages; p++) {
            for (JsonNode item : listOf(Map.of("page", p)).get("content")) {
                all.add(item.get("uid").asString());
            }
        }
        assertEquals(total, all.size(), "every page walked, every SourceCode listed once: " + all);
        assertEquals(all.size(), Set.copyOf(all).size(), "no SourceCode listed twice: " + all);
        assertTrue(all.containsAll(uids), "every SourceCode created here is reachable: " + all);

        // past the last page: nothing to list, the same totals - not an error, as with the UI
        final JsonNode past = listOf(Map.of("page", totalPages));
        assertEquals(0, past.get("content").size());
        assertEquals(total, past.get("page").get("totalElements").asLong());

        // a negative page names nothing
        final CallToolResult negative = call(Map.of("page", -1));
        assertEquals(Boolean.TRUE, negative.isError(), textOf(negative));
    }
}
