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

package ai.metaheuristic.ai.dispatcher.exec_context_segment;

import ai.metaheuristic.ai.MhComplexTestConfig;
import ai.metaheuristic.ai.MhSharedItTest;
import ai.metaheuristic.ai.SharedItEnv;
import ai.metaheuristic.ai.dispatcher.beans.ExecContextSegmentGraph;
import ai.metaheuristic.ai.dispatcher.beans.ExecContextSegmentTaskState;
import ai.metaheuristic.ai.dispatcher.beans.ExecContextSegmentVariableState;
import ai.metaheuristic.ai.dispatcher.repositories.ExecContextSegmentGraphRepository;
import ai.metaheuristic.ai.dispatcher.repositories.ExecContextSegmentTaskStateRepository;
import ai.metaheuristic.ai.dispatcher.repositories.ExecContextSegmentVariableStateRepository;
import ai.metaheuristic.ai.yaml.exec_context_segment.ExecContextSegmentGraphParams;
import ai.metaheuristic.ai.yaml.exec_context_segment.ExecContextSegmentTaskStateParams;
import ai.metaheuristic.ai.yaml.exec_context_segment.ExecContextSegmentVariableStateParams;
import ai.metaheuristic.api.EnumsApi;
import ai.metaheuristic.api.data.exec_context.ExecContextApiData;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.parallel.Execution;
import org.junit.jupiter.api.parallel.ExecutionMode;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.cache.test.autoconfigure.AutoConfigureCache;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.data.domain.PageRequest;
import org.springframework.test.context.ActiveProfiles;

import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Phase 2 of 076-EXEC-CONTEXT-SEGMENT-SPLIT-PLAN: the {@code MH_EXEC_CONTEXT_SEGMENT_GRAPH},
 * {@code MH_EXEC_CONTEXT_SEGMENT_TASK_STATE} and {@code MH_EXEC_CONTEXT_SEGMENT_VARIABLE_STATE} tables of the H2
 * {@code 00010} script, their entities and repositories, against the real shared H2 of UT harness V3. Nothing in
 * production reads or writes these tables yet; this pins the schema contract the later phases build on: a record of each
 * part round-trips its params, is versioned, is the only one of its part for its segment, and needs both keys.
 *
 * <p>Every segment id and ExecContext id comes from {@link SharedItEnv#uniqueLong()}, so records written by one
 * {@code @Test} never meet another's in the shared DB.
 */
@SpringBootTest(classes = MhComplexTestConfig.class)
@ActiveProfiles({"dispatcher", "h2", "test", "mh-test-lm"})
@Execution(ExecutionMode.SAME_THREAD)
@AutoConfigureCache
public class ExecContextSegmentPartsSchemaTest extends MhSharedItTest {

    @Autowired private ExecContextSegmentGraphRepository graphRepository;
    @Autowired private ExecContextSegmentTaskStateRepository taskStateRepository;
    @Autowired private ExecContextSegmentVariableStateRepository variableStateRepository;

    private static ExecContextSegmentGraph graph(@Nullable Long segmentId, @Nullable Long ecId) {
        ExecContextSegmentGraphParams p = new ExecContextSegmentGraphParams();
        ExecContextSegmentGraphParams.Line line = new ExecContextSegmentGraphParams.Line("1,2#1", 7L);
        line.tasks.add(new ExecContextSegmentGraphParams.Vertex(11L, null));
        line.tasks.add(new ExecContextSegmentGraphParams.Vertex(12L, "terminal", false, "END"));
        p.lines.add(line);
        ExecContextSegmentGraph g = new ExecContextSegmentGraph();
        g.execContextSegmentId = segmentId;
        g.execContextId = ecId;
        g.structureHash = "a".repeat(64);
        g.updateParams(p);
        return g;
    }

    private static ExecContextSegmentTaskState taskState(@Nullable Long segmentId, @Nullable Long ecId) {
        ExecContextSegmentTaskStateParams p = new ExecContextSegmentTaskStateParams();
        p.states.put(11L, EnumsApi.TaskExecState.OK);
        p.states.put(12L, EnumsApi.TaskExecState.NONE);
        p.registeredLines.add("1,2#1");
        ExecContextSegmentTaskState t = new ExecContextSegmentTaskState();
        t.execContextSegmentId = segmentId;
        t.execContextId = ecId;
        t.updateParams(p);
        return t;
    }

    private static ExecContextSegmentVariableState variableState(@Nullable Long segmentId, @Nullable Long ecId) {
        ExecContextApiData.VariableState vs = new ExecContextApiData.VariableState();
        vs.taskId = 11L;
        vs.execContextId = ecId;
        vs.taskContextId = "1,2#1";
        vs.process = "p1";
        vs.functionCode = "mh.nop";
        vs.outputs = List.of(new ExecContextApiData.VariableInfo(21L, "out1", EnumsApi.VariableContext.local, "txt"));
        ExecContextSegmentVariableStateParams p = new ExecContextSegmentVariableStateParams();
        p.variableStates.add(vs);
        ExecContextSegmentVariableState v = new ExecContextSegmentVariableState();
        v.execContextSegmentId = segmentId;
        v.execContextId = ecId;
        v.updateParams(p);
        return v;
    }

    @Test
    public void test_graph_savedAndReadBySegment_paramsIntact_versioned_ecReads() {
        final Long segmentId = SharedItEnv.uniqueLong();
        final Long ecId = SharedItEnv.uniqueLong();
        final ExecContextSegmentGraph saved = graphRepository.save(graph(segmentId, ecId));
        assertNotNull(saved.id, "the database generates the id");

        final ExecContextSegmentGraph read = graphRepository.findByExecContextSegmentId(segmentId);
        assertNotNull(read, "the graph record must be found by its segment");
        assertNotNull(read.version, "the record must be versioned");
        assertEquals(ecId, read.execContextId);
        assertEquals("a".repeat(64), read.structureHash);
        final ExecContextSegmentGraphParams p = read.getExecContextSegmentGraphParams();
        assertEquals(1, p.lines.size());
        assertEquals("1,2#1", p.lines.getFirst().ctx);
        assertEquals(7L, p.lines.getFirst().forkTaskId);
        assertEquals(List.of(11L, 12L), p.lines.getFirst().tasks.stream().map(v -> v.taskId).toList());
        assertEquals("terminal", p.lines.getFirst().tasks.get(1).tag);
        assertEquals("END", p.lines.getFirst().tasks.get(1).anchor);

        assertEquals(List.of(read.id), graphRepository.findAllByExecContextSegmentIdIn(List.of(segmentId)).stream().map(g -> g.id).toList());
        assertEquals(List.of(read.id), graphRepository.findIdsPageByExecContextId(PageRequest.of(0, 500), ecId));
        assertEquals(1L, graphRepository.countByExecContextId(ecId));
        assertEquals(Long.valueOf(read.version), graphRepository.sumVersionByExecContextId(ecId));
        assertNull(graphRepository.findByExecContextSegmentId(SharedItEnv.uniqueLong()));
    }

    @Test
    public void test_taskState_savedAndReadBySegment_paramsIntact_versioned_ecReads() {
        final Long segmentId = SharedItEnv.uniqueLong();
        final Long ecId = SharedItEnv.uniqueLong();
        taskStateRepository.save(taskState(segmentId, ecId));

        final ExecContextSegmentTaskState read = taskStateRepository.findByExecContextSegmentId(segmentId);
        assertNotNull(read, "the task-state record must be found by its segment");
        assertNotNull(read.version, "the record must be versioned");
        assertEquals(ecId, read.execContextId);
        final ExecContextSegmentTaskStateParams p = read.getExecContextSegmentTaskStateParams();
        assertEquals(EnumsApi.TaskExecState.OK, p.states.get(11L));
        assertEquals(EnumsApi.TaskExecState.NONE, p.states.get(12L));
        assertEquals(Set.of("1,2#1"), p.registeredLines);

        assertEquals(List.of(read.id), taskStateRepository.findAllByExecContextSegmentIdIn(List.of(segmentId)).stream().map(t -> t.id).toList());
        assertEquals(List.of(read.id), taskStateRepository.findIdsPageByExecContextId(PageRequest.of(0, 500), ecId));
        assertEquals(1L, taskStateRepository.countByExecContextId(ecId));
        assertEquals(Long.valueOf(read.version), taskStateRepository.sumVersionByExecContextId(ecId));
    }

    @Test
    public void test_variableState_savedAndReadBySegment_paramsIntact_versioned_ecReads() {
        final Long segmentId = SharedItEnv.uniqueLong();
        final Long ecId = SharedItEnv.uniqueLong();
        variableStateRepository.save(variableState(segmentId, ecId));

        final ExecContextSegmentVariableState read = variableStateRepository.findByExecContextSegmentId(segmentId);
        assertNotNull(read, "the variable-state record must be found by its segment");
        assertNotNull(read.version, "the record must be versioned");
        assertEquals(ecId, read.execContextId);
        final ExecContextSegmentVariableStateParams p = read.getExecContextSegmentVariableStateParams();
        assertEquals(1, p.variableStates.size());
        assertEquals(11L, p.variableStates.getFirst().taskId);
        assertEquals("1,2#1", p.variableStates.getFirst().taskContextId);
        assertNotNull(p.variableStates.getFirst().outputs);
        assertEquals("out1", p.variableStates.getFirst().outputs.getFirst().name);

        assertEquals(List.of(read.id), variableStateRepository.findAllByExecContextSegmentIdIn(List.of(segmentId)).stream().map(v -> v.id).toList());
        assertEquals(List.of(read.id), variableStateRepository.findIdsPageByExecContextId(PageRequest.of(0, 500), ecId));
        assertEquals(1L, variableStateRepository.countByExecContextId(ecId));
        assertEquals(Long.valueOf(read.version), variableStateRepository.sumVersionByExecContextId(ecId));
    }

    @Test
    public void test_secondRecordOfAPartForTheSameSegment_rejected() {
        final Long segmentId = SharedItEnv.uniqueLong();
        final Long ecId = SharedItEnv.uniqueLong();
        graphRepository.save(graph(segmentId, ecId));
        taskStateRepository.save(taskState(segmentId, ecId));
        variableStateRepository.save(variableState(segmentId, ecId));

        assertThrows(DataIntegrityViolationException.class, () -> graphRepository.save(graph(segmentId, ecId)),
                "UNIQUE(EXEC_CONTEXT_SEGMENT_ID) must refuse a second graph record for the same segment");
        assertThrows(DataIntegrityViolationException.class, () -> taskStateRepository.save(taskState(segmentId, ecId)),
                "UNIQUE(EXEC_CONTEXT_SEGMENT_ID) must refuse a second task-state record for the same segment");
        assertThrows(DataIntegrityViolationException.class, () -> variableStateRepository.save(variableState(segmentId, ecId)),
                "UNIQUE(EXEC_CONTEXT_SEGMENT_ID) must refuse a second variable-state record for the same segment");

        assertEquals(1L, graphRepository.countByExecContextId(ecId));
        assertEquals(1L, taskStateRepository.countByExecContextId(ecId));
        assertEquals(1L, variableStateRepository.countByExecContextId(ecId));
    }

    @Test
    public void test_nullSegmentId_rejected() {
        final Long ecId = SharedItEnv.uniqueLong();
        assertThrows(DataIntegrityViolationException.class, () -> graphRepository.save(graph(null, ecId)),
                "EXEC_CONTEXT_SEGMENT_ID is NOT NULL on the graph table");
        assertThrows(DataIntegrityViolationException.class, () -> taskStateRepository.save(taskState(null, ecId)),
                "EXEC_CONTEXT_SEGMENT_ID is NOT NULL on the task-state table");
        assertThrows(DataIntegrityViolationException.class, () -> variableStateRepository.save(variableState(null, ecId)),
                "EXEC_CONTEXT_SEGMENT_ID is NOT NULL on the variable-state table");
        assertEquals(0L, graphRepository.countByExecContextId(ecId));
        assertEquals(0L, taskStateRepository.countByExecContextId(ecId));
        assertEquals(0L, variableStateRepository.countByExecContextId(ecId));
    }

    @Test
    public void test_nullExecContextId_rejected() {
        final Long segmentId = SharedItEnv.uniqueLong();
        assertThrows(DataIntegrityViolationException.class, () -> graphRepository.save(graph(segmentId, null)),
                "EXEC_CONTEXT_ID is NOT NULL on the graph table");
        assertThrows(DataIntegrityViolationException.class, () -> taskStateRepository.save(taskState(segmentId, null)),
                "EXEC_CONTEXT_ID is NOT NULL on the task-state table");
        assertThrows(DataIntegrityViolationException.class, () -> variableStateRepository.save(variableState(segmentId, null)),
                "EXEC_CONTEXT_ID is NOT NULL on the variable-state table");
        assertNull(graphRepository.findByExecContextSegmentId(segmentId));
        assertNull(taskStateRepository.findByExecContextSegmentId(segmentId));
        assertNull(variableStateRepository.findByExecContextSegmentId(segmentId));
    }
}
