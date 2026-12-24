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

package ai.metaheuristic.ai.variable;

import ai.metaheuristic.ai.MhComplexTestConfig;
import ai.metaheuristic.ai.MhSharedItTest;
import ai.metaheuristic.ai.dispatcher.beans.ExecContextImpl;
import ai.metaheuristic.ai.dispatcher.beans.Variable;
import ai.metaheuristic.ai.dispatcher.exec_context.ExecContextCache;
import ai.metaheuristic.ai.dispatcher.variable.VariableTxService;
import ai.metaheuristic.api.EnumsApi;
import jakarta.persistence.EntityManagerFactory;
import org.hibernate.SessionFactory;
import org.hibernate.stat.Statistics;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.parallel.Execution;
import org.junit.jupiter.api.parallel.ExecutionMode;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.cache.test.autoconfigure.AutoConfigureCache;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.annotation.Transactional;

import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.IntStream;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Pins {@link VariableTxService#findVariableInAllInternalContexts(List, String, Long)} - the lookup of an input of a
 * Task over the ctxs of its parents' lines, which TaskVariableInitTxService runs in its transaction for every input:
 * the first ctx of the list that holds the Variable wins, and how many queries the lookup runs. Each of those queries
 * auto-flushes the session of that transaction.
 *
 * The ExecContexts here have no reference, so only their own rows are read.
 *
 * @author Sergio Lissner
 */
@SpringBootTest(classes = MhComplexTestConfig.class)
@ActiveProfiles({"dispatcher", "h2", "test", "mh-test-lm"})
@Execution(ExecutionMode.SAME_THREAD)
@AutoConfigureCache
@Transactional
public class VariableLookupInParentContextsTest extends MhSharedItTest {

    private static final int CTXS_PER_QUERY = VariableTxService.MAX_CONTEXTS_PER_LOOKUP;

    private static final AtomicInteger counter = new AtomicInteger(0);

    @Autowired private VariableTxService variableTxService;
    @Autowired private ExecContextCache execContextCache;
    @Autowired private EntityManagerFactory entityManagerFactory;

    private String varName;
    private Statistics statistics;
    private boolean statisticsWereEnabled;

    @BeforeEach
    public void before() {
        varName = "test-var-lookup-" + counter.incrementAndGet();
        statistics = entityManagerFactory.unwrap(SessionFactory.class).getStatistics();
        statisticsWereEnabled = statistics.isStatisticsEnabled();
        statistics.setStatisticsEnabled(true);
    }

    @AfterEach
    public void after() {
        statistics.setStatisticsEnabled(statisticsWereEnabled);
    }

    @Test
    public void test_lookup_findsTheLastCtxOfTheList() {
        final Long execContextId = createExecContext();
        final List<String> ctxs = ctxs(20);
        final Variable created = createVariable(varName, ctxs.getLast(), execContextId);

        final Object[] found = lookup(ctxs, execContextId);

        assertNotNull(found, "the Variable at the last ctx of the list must be found");
        assertEquals(created.id, found[0]);
        assertEquals(created.filename, found[1]);
        assertEquals(1L, lookupQueries(), "one query for the ctxs of the list, not one per ctx");
    }

    @Test
    public void test_lookup_theFirstCtxOfTheListWins() {
        final Long execContextId = createExecContext();
        final List<String> ctxs = ctxs(20);
        final Variable nearer = createVariable(varName, ctxs.get(2), execContextId);
        createVariable(varName, ctxs.get(5), execContextId);

        final Object[] found = lookup(ctxs, execContextId);

        assertNotNull(found);
        assertEquals(nearer.id, found[0], "the first ctx of the list which holds the Variable wins");
        assertEquals(1L, lookupQueries(), "one query for the ctxs of the list, not one per ctx");
    }

    @Test
    public void test_lookup_seesOnlyTheNameTheExecContextAndTheCtxsOfTheList() {
        final Long execContextId = createExecContext();
        final Long otherExecContextId = createExecContext();
        final List<String> ctxs = ctxs(20);
        createVariable(varName, ctxs.getFirst(), otherExecContextId);
        createVariable(varName + "-other", ctxs.getFirst(), execContextId);
        createVariable(varName, "2,9", execContextId);

        final Object[] found = lookup(ctxs, execContextId);

        assertNull(found, "no Variable of this name, ExecContext and ctxs");
        assertEquals(1L, lookupQueries(), "one query for the ctxs of the list, not one per ctx");
    }

    @Test
    public void test_lookup_overMoreCtxsThanOneQueryTakes() {
        final Long execContextId = createExecContext();
        final List<String> ctxs = ctxs(CTXS_PER_QUERY + 1);
        final Variable created = createVariable(varName, ctxs.getLast(), execContextId);

        final Object[] found = lookup(ctxs, execContextId);

        assertNotNull(found, "the Variable at the last ctx of the list must be found");
        assertEquals(created.id, found[0]);
        assertEquals(2L, lookupQueries(), "a query per CTXS_PER_QUERY ctxs of the list");
    }

    @Test
    public void test_lookup_aVariableAtTheFirstCtx_readsNoOtherCtx() {
        final Long execContextId = createExecContext();
        final List<String> ctxs = ctxs(CTXS_PER_QUERY + 1);
        final Variable created = createVariable(varName, ctxs.getFirst(), execContextId);

        final Object[] found = lookup(ctxs, execContextId);

        assertNotNull(found);
        assertEquals(created.id, found[0]);
        assertEquals(1L, lookupQueries(), "one query: the first CTXS_PER_QUERY ctxs of the list hold the Variable");
    }

    private Object @Nullable [] lookup(List<String> ctxs, Long execContextId) {
        statistics.clear();
        return variableTxService.findVariableInAllInternalContexts(ctxs, varName, execContextId);
    }

    // the executions of the lookup's queries: by name and ctx in the ExecContext
    private long lookupQueries() {
        return Arrays.stream(statistics.getQueries())
                .filter(VariableLookupInParentContextsTest::isLookupQuery)
                .mapToLong(q -> statistics.getQueryStatistics(q).getExecutionCount())
                .sum();
    }

    private static boolean isLookupQuery(String query) {
        final String q = query.toLowerCase(Locale.ROOT);
        return q.contains("from variable v") && q.contains("v.name") && q.contains("v.taskcontextid") && q.contains("v.execcontextid");
    }

    private static List<String> ctxs(int count) {
        return IntStream.rangeClosed(1, count).mapToObj(i -> "1,2," + i).toList();
    }

    private Variable createVariable(String name, String taskContextId, Long execContextId) {
        final byte[] data = "ACTIVE".getBytes(StandardCharsets.UTF_8);
        return variableTxService.createInitializedTx(
                new ByteArrayInputStream(data), data.length, name, null, execContextId, taskContextId, EnumsApi.VariableType.text);
    }

    private Long createExecContext() {
        ExecContextImpl ec = new ExecContextImpl();
        ec.sourceCodeId = 1L;
        ec.companyId = 1L;
        ec.accountId = 1L;
        ec.createdOn = System.currentTimeMillis();
        // NOT started: a fixture of a lookup, which never reads the state. A STARTED one would make the shared-IT
        // per-test cleanup stop it, and this class is @Transactional (see MhSharedItTest.resetSharedItStatePerTest)
        ec.state = EnumsApi.ExecContextState.FINISHED.code;
        ec.setParams("{\"version\":1,\"processes\":[],\"variables\":{\"inline\":{},\"inputs\":[],\"outputs\":[]}}");
        return execContextCache.save(ec).id;
    }
}
