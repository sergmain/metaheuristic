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
package ai.metaheuristic.ai.dispatcher.exec_context;

import ai.metaheuristic.ai.MhComplexTestConfig;
import ai.metaheuristic.ai.dispatcher.DispatcherContext;
import ai.metaheuristic.ai.dispatcher.beans.ExecContextImpl;
import ai.metaheuristic.ai.dispatcher.beans.Variable;
import ai.metaheuristic.ai.dispatcher.repositories.ExecContextRepository;
import ai.metaheuristic.ai.dispatcher.repositories.VariableRepository;
import ai.metaheuristic.ai.dispatcher.test.tx.TxSupportForTestingService;
import ai.metaheuristic.ai.preparing.PreparingSourceCode;
import ai.metaheuristic.api.EnumsApi;
import ai.metaheuristic.api.data.exec_context.ExecContextApiData;
import ai.metaheuristic.commons.utils.JsonUtils;
import lombok.SneakyThrows;
import lombok.extern.slf4j.Slf4j;
import org.apache.commons.io.IOUtils;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.parallel.Execution;
import org.junit.jupiter.api.parallel.ExecutionMode;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.cache.test.autoconfigure.AutoConfigureCache;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.sql.Timestamp;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;

/**
 * Measures the REAL wall-clock cost of cloning an ExecContext's Variable rows
 * (the parallel {@code insertNewVariable} fan-out inside
 * {@link ExecContextCloneService#cloneExecContext}). Built to settle the
 * assume-vs-measure question about open_stage latency: is the clone slow, or
 * does it block on something that never returns?
 *
 * <p>Each test seeds a fresh ExecContext (NO tasks, so the task-clone passes are
 * empty and only the variable clone is timed) with a controlled number of
 * synthetic Variable rows and a matching variable-state JSON, then clones and
 * logs {@link ExecContextCloneService.CloneResult#elapsedMillis()} plus an
 * independent wall-clock measurement.
 *
 * @author Sergio Lissner
 */
@SpringBootTest(classes = MhComplexTestConfig.class)
@ActiveProfiles({"dispatcher", "h2", "test", "mh-test-lm"})
@Execution(ExecutionMode.SAME_THREAD)
@AutoConfigureCache
@Slf4j
public class ExecContextCloneVariableTimingTest extends PreparingSourceCode {

    @SneakyThrows
        public SourceCodeUriAndLang getSourceCodeAndLang() {
        return new SourceCodeUriAndLang("/source_code/yaml/default-source-code-for-batch-testing.yaml", EnumsApi.SourceCodeLang.yaml, null);
    }

    @Autowired ExecContextCloneService cloneService;
    @Autowired ExecContextRepository execContextRepository;
    @Autowired ai.metaheuristic.ai.dispatcher.repositories.ExecContextSegmentRepository segmentRepository;
    @Autowired ai.metaheuristic.ai.dispatcher.exec_context_segment.ExecContextSegmentIdService segmentIdService;
    @Autowired ai.metaheuristic.ai.dispatcher.exec_context_segment.ExecContextSegmentPartTxService partTxService;
    @Autowired VariableRepository variableRepository;
    @Autowired TxSupportForTestingService txSupport;
    @Autowired PlatformTransactionManager txManager;
    @Autowired ai.metaheuristic.ai.dispatcher.exec_context_segment.ExecContextSegmentReadService segmentReadService;

    @Test
    void test_cloneVariables_10() {
        runCloneTiming(10);
    }

    @Test
    void test_cloneVariables_100() {
        runCloneTiming(100);
    }

    private void runCloneTiming(int variableCount) {
        // arrange — fresh ExecContext (no tasks: isolates the variable-clone cost)
        DispatcherContext ctx = new DispatcherContext(getAccount(), getCompany());
        var creation = txSupport.createExecContext(getSourceCode(), ctx.asUserExecContext());
        setExecContextForTest(creation.execContext);
        Long sourceId = getExecContextForTest().id;

        // seed N synthetic Variable rows + a variable-state JSON that lists them,
        // committed BEFORE the clone (cloneExecContext asserts checkTxNotExists()).
        seedSyntheticVariables(sourceId, variableCount);

        // act — clone, guarded by a 5s preemptive timeout so a blocking hang FAILS
        // the test instead of stalling forever. CloneResult.elapsedMillis is the
        // service's own measurement.
        long wallStart = System.currentTimeMillis();
        ExecContextCloneService.CloneResult result = assertTimeoutPreemptively(
                Duration.ofSeconds(5),
                // 072 Phase 15: was cloneService.cloneExecContext(sourceId) - the copying clone is removed
                () -> cloneService.cloneByReference(sourceId),
                () -> "cloneByReference(" + sourceId + ") with " + variableCount
                        + " variables did not finish within 5s — a blocking hang, not slow I/O");
        long wallElapsed = System.currentTimeMillis() - wallStart;

        // assert — exactly N variables were discovered and cloned
        assertThat(result).isNotNull();
        assertThat(result.variableCount()).isEqualTo(variableCount);

        ExecContextImpl clone = execContextRepository.findByIdNullable(result.clonedExecContextId());
        assertThat(clone).isNotNull();
        assertThat(clone.state).isEqualTo(EnumsApi.ExecContextState.FINISHED.code);

        log.warn("CLONE-TIMING variables={} serviceElapsedMs={} wallElapsedMs={}",
                variableCount, result.elapsedMillis(), wallElapsed);
    }

    private void seedSyntheticVariables(Long sourceEcId, int n) {
        // 076 Phase 7: the variable-state record of the root segment is written under its lock; a root segment created
        // by the transaction is held as created
        ai.metaheuristic.ai.dispatcher.exec_context_segment.SegmentLocks.withLocksVoid(
                segmentReadService.partRecordIdsOfExecContext(sourceEcId, ai.metaheuristic.ai.dispatcher.exec_context_segment.SegmentLocks.PARTS_VARIABLE_STATE),
                () -> seedSyntheticVariablesTx(sourceEcId, n));
    }

    private void seedSyntheticVariablesTx(Long sourceEcId, int n) {
        new TransactionTemplate(txManager).executeWithoutResult(status -> {
            ExecContextImpl ec = execContextRepository.findById(sourceEcId).orElseThrow();

            ExecContextApiData.VariableState state = new ExecContextApiData.VariableState();
            state.taskId = 1L;
            state.execContextId = sourceEcId;
            state.taskContextId = "1";
            state.process = "synthetic-process";
            state.functionCode = "synthetic-fn";
            List<ExecContextApiData.VariableInfo> outs = new ArrayList<>(n);

            for (int i = 0; i < n; i++) {
                Variable v = new Variable();
                v.inited = true;
                v.nullified = false;
                v.variableBlobId = null;
                v.name = "synthetic-var-" + i;
                v.execContextId = sourceEcId;
                v.taskContextId = "1";
                v.uploadTs = new Timestamp(System.currentTimeMillis());
                v.setParams("");
                Variable saved = variableRepository.save(v);
                outs.add(new ExecContextApiData.VariableInfo(
                        saved.id, v.name, EnumsApi.VariableContext.local, ".txt"));
            }
            // 072 Phase 15 (fixture): was state.outputs = outs; - a copy by reference copies the ExecContext-level inputs
            // (input-only Variables at the top-level context, 2.2.7), so the N Variables are seeded as inputs
            state.inputs = outs;

            // 041 Phase 21: the variable-state entries live in the segments - the entry goes into the root segment,
            // created here when the fresh ExecContext has none yet
            // 076 Phases 4 - 6: a fresh root segment is created with its part records; the entry goes into the root
            // segment's variable-state record
            ai.metaheuristic.ai.dispatcher.beans.ExecContextSegment s = segmentRepository.findByExecContextIdAndLineCtxId(sourceEcId, "1");
            if (s == null) {
                s = new ai.metaheuristic.ai.dispatcher.beans.ExecContextSegment();
                s.id = segmentIdService.allocate();
                s.execContextId = ec.id;
                s.lineCtxId = "1";
                s.createdOn = System.currentTimeMillis();
                final ai.metaheuristic.ai.yaml.exec_context_segment.ExecContextSegmentGraphParams g =
                        new ai.metaheuristic.ai.yaml.exec_context_segment.ExecContextSegmentGraphParams();
                final ai.metaheuristic.ai.yaml.exec_context_segment.ExecContextSegmentGraphParams.Line line =
                        new ai.metaheuristic.ai.yaml.exec_context_segment.ExecContextSegmentGraphParams.Line("1", null);
                line.tasks.add(new ai.metaheuristic.ai.yaml.exec_context_segment.ExecContextSegmentGraphParams.Vertex(state.taskId, null));
                g.lines.add(line);
                // 076 Phase 9: the hash goes to the graph record only - the segment record has no STRUCTURE_HASH
                final String structureHash = ai.metaheuristic.ai.dispatcher.exec_context_segment.SegmentStructureHash.structureHash(
                        ai.metaheuristic.ai.dispatcher.exec_context_segment.SegmentParamsConverter.segment(s.lineCtxId, s.forkTaskId, g));
                s.updateParams(new ai.metaheuristic.ai.yaml.exec_context_segment.ExecContextSegmentParams());
                segmentRepository.save(s);
                partTxService.createParts(s, g, structureHash,
                        new ai.metaheuristic.ai.yaml.exec_context_segment.ExecContextSegmentTaskStateParams(),
                        new ai.metaheuristic.ai.yaml.exec_context_segment.ExecContextSegmentVariableStateParams());
            }
            final ai.metaheuristic.ai.dispatcher.beans.ExecContextSegmentVariableState vs = partTxService.variableState(s.id);
            final ai.metaheuristic.ai.yaml.exec_context_segment.ExecContextSegmentVariableStateParams vp = vs.getExecContextSegmentVariableStateParams();
            vp.variableStates.add(state);
            partTxService.saveVariableState(vs, vp);
        });
    }
}
