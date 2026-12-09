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
import ai.metaheuristic.ai.dispatcher.beans.ExecContextImpl;
import ai.metaheuristic.ai.dispatcher.beans.ExecContextJoin;
import ai.metaheuristic.ai.dispatcher.beans.ExecContextSegment;
import ai.metaheuristic.ai.dispatcher.beans.Variable;
import ai.metaheuristic.ai.dispatcher.exec_context.ExecContextCloneService;
import ai.metaheuristic.ai.dispatcher.repositories.ExecContextJoinRepository;
import ai.metaheuristic.ai.dispatcher.repositories.ExecContextRepository;
import ai.metaheuristic.ai.dispatcher.repositories.ExecContextSegmentRepository;
import ai.metaheuristic.ai.dispatcher.repositories.TaskRepository;
import ai.metaheuristic.ai.dispatcher.repositories.VariableRepository;
import ai.metaheuristic.ai.preparing.PreparingData;
import ai.metaheuristic.ai.preparing.PreparingSourceCode;
import ai.metaheuristic.ai.preparing.PreparingSourceCodeInitService;
import ai.metaheuristic.ai.yaml.exec_context_segment.ExecContextSegmentGraphParams;
import ai.metaheuristic.ai.yaml.exec_context_segment.ExecContextSegmentParams;
import ai.metaheuristic.api.EnumsApi;
import ai.metaheuristic.api.data.exec_context.ExecContextApiData;
import ai.metaheuristic.commons.CommonConsts;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.parallel.Execution;
import org.junit.jupiter.api.parallel.ExecutionMode;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.cache.test.autoconfigure.AutoConfigureCache;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.data.domain.PageRequest;
import org.springframework.test.context.ActiveProfiles;

import java.util.*;

import static org.junit.jupiter.api.Assertions.*;

/**
 * 072-EC-REFERENCE-CLONE-AND-ANCHORS-PLAN Phase 11: {@link ExecContextCloneService#cloneByReference} copies an
 * ExecContext with no Task record - every Task entry of the copy a reference to the source's record - and with only the
 * ExecContext-level input Variables as its own.
 *
 * <p>The source is the S6 shape ({@link SegmentFixtureShapes#S6}: three nested splitters, segments on three levels, join
 * records) run to FINISHED, with two anchors added - {@code entry} on a top-level process, {@code reset} on the head of
 * every level-1 line - and every level-1 line head reading its splitter's dynamic Variable {@code v1}. {@code v1} is listed
 * by no variable-state entry as an output (a splitter's dynamic output is not declared), so it is an input-only Variable
 * like the source-level input {@code items}; it lives in its line's context and belongs to the splitter Task (2.1.2), so
 * the copy must not own it. This is what pins the top-level-context rule of 2.2.7.
 *
 * <p>Every expectation is built from the SOURCE's records, never from the code under test: the copy's lines are the
 * source's lines with every entry marked {@code ref}; its variable-state entries are the source's with only the
 * {@code items} id swapped for the copy's.
 */
@SpringBootTest(classes = MhComplexTestConfig.class)
@ActiveProfiles({"dispatcher", "h2", "test", "mh-test-lm"})
@Execution(ExecutionMode.SAME_THREAD)
@AutoConfigureCache
public class ExecContextCloneByReferenceTest extends PreparingSourceCode {

    // 072 Phase 12: package-visible - ExecContextMaterializeTest runs the same source (was private)
    static final SegmentFixtureShapes.Shape S6_ANCHORED = new SegmentFixtureShapes.Shape("S6-anchored", """
            source "clone-by-reference-s6-anchored-1.0" {
                variables {
                    <- items
                }
                group l3 reset-point l3Head {
                    l3Head := internal mh.nop { }
                }
                group l2 reset-point l2Head {
                    l2Head := internal mh.nop { }
                    split3 := internal mh.batch-line-splitter {
                        <- items
                        meta number-of-lines-per-task = "1",
                             variable-for-splitting = "items",
                             output-is-dynamic = "true",
                             output-variable = "v3",
                             is-array = "false"
                        sequential {
                            graft l3 driver run-now
                        }
                    }
                }
                group l1 reset-point l1Head {
                    l1Head := internal mh.nop {
                        <- v1
                        anchor reset
                    }
                    split2 := internal mh.batch-line-splitter {
                        <- items
                        meta number-of-lines-per-task = "1",
                             variable-for-splitting = "items",
                             output-is-dynamic = "true",
                             output-variable = "v2",
                             is-array = "false"
                        sequential {
                            graft l2 driver run-now
                        }
                    }
                }
                start := internal mh.nop {
                    anchor entry
                }
                split1 := internal mh.batch-line-splitter {
                    <- items
                    meta number-of-lines-per-task = "1",
                         variable-for-splitting = "items",
                         output-is-dynamic = "true",
                         output-variable = "v1",
                         is-array = "false"
                    sequential {
                        graft l1 driver run-now
                    }
                }
                post := internal mh.nop {
                    tag terminal
                }
            }
            """, "L1\nL2");

    @Autowired private PreparingSourceCodeInitService preparingSourceCodeInitService;
    @Autowired private ExecContextBaselineSupport support;
    @Autowired private ExecContextCloneService cloneService;
    @Autowired private ExecContextAnchorService anchorService;
    @Autowired private ExecContextRepository execContextRepository;
    @Autowired private ExecContextSegmentRepository segmentRepository;
    // 076 Phases 4 - 6: a segment's content is read from its part records
    @Autowired private ExecContextSegmentPartTxService partTxService;
    @Autowired private ExecContextJoinRepository joinRepository;
    @Autowired private ExecContextSegmentReadService segmentReadService;
    @Autowired private TaskRepository taskRepository;
    @Autowired private VariableRepository variableRepository;

    @Override
    public SourceCodeUriAndLang getSourceCodeAndLang() {
        return new SourceCodeUriAndLang("inline://clone-by-reference-s6-anchored", EnumsApi.SourceCodeLang.mhsc, S6_ANCHORED.mhsc());
    }

    private Long runToFinished() {
        final PreparingData.PreparingSourceCodeData data =
                preparingSourceCodeInitService.beforePreparingSourceCode(S6_ANCHORED.mhsc(), EnumsApi.SourceCodeLang.mhsc);
        final ExecContextBaselineSupport.StepRun run = support.runStepByStep(() -> {
            final ExecContextImpl ec = support.createAndStart(data, S6_ANCHORED.items());
            setExecContextForTest(ec);
            return ec.id;
        }, 100);
        assertEquals(EnumsApi.ExecContextState.FINISHED, support.state(run.execContextId()), "FIXTURE: the source must reach FINISHED");
        return run.execContextId();
    }

    private Map<String, ExecContextSegment> segmentsByCtx(Long ecId) {
        final Map<String, ExecContextSegment> m = new TreeMap<>();
        for (Long id : segmentRepository.findIdsByExecContextId(ecId)) {
            final ExecContextSegment s = segmentRepository.findById(id).orElseThrow();
            m.put(s.lineCtxId, s);
        }
        return m;
    }

    private Map<String, String> rawParamsByCtx(Long ecId) {
        final Map<String, String> m = new TreeMap<>();
        // 076 Phases 4 - 6: and the segment's part records
        segmentsByCtx(ecId).forEach((ctx, s) -> {
            final ExecContextSegmentPartTxService.Parts p = partTxService.parts(s.id);
            m.put(ctx, s.getParams() + "|fork=" + s.forkTaskId + "|hash=" + p.graph().structureHash + "|graph=" + p.graph().getParams()
                    + "|taskState=" + p.taskState().getParams() + "|variableState=" + p.variableState().getParams());
        });
        return m;
    }

    private List<Variable> variables(Long ecId) {
        final List<Long> ids = variableRepository.findAllByExecContextId(PageRequest.of(0, 10_000), ecId);
        final List<Variable> out = new ArrayList<>();
        variableRepository.findAllById(ids).forEach(out::add);
        out.sort(Comparator.comparing(v -> v.id));
        return out;
    }

    private static List<String> variablesDescribed(List<Variable> vars) {
        return vars.stream().map(v -> v.id + ":" + v.name + "@" + v.taskContextId + " blob=" + v.variableBlobId
                + " inited=" + v.inited + " nullified=" + v.nullified).toList();
    }

    /** Join records as {@code joinTaskId: registered/finished/dead closed=...}, sorted. */
    private List<String> joinsDescribed(Long ecId) {
        final List<String> out = new ArrayList<>();
        for (Long id : joinRepository.findIdsByExecContextId(ecId)) {
            final ExecContextJoin j = joinRepository.findById(id).orElseThrow();
            out.add(j.joinTaskId + ": " + j.linesRegistered + "/" + j.linesFinished + "/" + j.linesDead + " closed=" + j.closed);
        }
        out.sort(String::compareTo);
        return out;
    }

    /** The lines of {@code p} with every Task entry marked {@code ref} - what a copy by reference must hold. */
    // 076 Phase 4: the lines of a graph record; the registration is task state and is compared on its own
    private static List<ExecContextSegmentGraphParams.Line> asReferences(SegmentContent p) {
        final List<ExecContextSegmentGraphParams.Line> out = new ArrayList<>();
        for (ExecContextSegmentGraphParams.Line line : p.graph().lines) {
            final ExecContextSegmentGraphParams.Line l = new ExecContextSegmentGraphParams.Line(line.ctx, line.forkTaskId);
            for (ExecContextSegmentGraphParams.Vertex v : line.tasks) {
                l.tasks.add(new ExecContextSegmentGraphParams.Vertex(v.taskId, v.tag, true, v.anchor));
            }
            out.add(l);
        }
        return out;
    }

    /** Variable-state entries as text, every Variable id passed through {@code idMap} (absent -> kept). */
    private static List<String> entriesDescribed(List<ExecContextApiData.VariableState> entries, Map<Long, Long> idMap) {
        final List<String> out = new ArrayList<>();
        for (ExecContextApiData.VariableState e : entries) {
            out.add("task=" + e.taskId + " ec=" + e.execContextId + " ctx=" + e.taskContextId + " process=" + e.process
                    + " in=" + ids(e.inputs, idMap) + " out=" + ids(e.outputs, idMap));
        }
        return out;
    }

    private static List<String> ids(@Nullable List<ExecContextApiData.VariableInfo> infos, Map<Long, Long> idMap) {
        if (infos == null) {
            return List.of();
        }
        return infos.stream().map(vi -> vi.name + "#" + (vi.id == null ? null : idMap.getOrDefault(vi.id, vi.id))).toList();
    }

    /** Every anchored entry of {@code ecId}'s segments, as anchor -> the Task id its entry holds. */
    private Map<ExecContextAnchor, Long> anchoredEntries(Long ecId) {
        final Map<ExecContextAnchor, Long> out = new LinkedHashMap<>();
        for (ExecContextSegment s : segmentsByCtx(ecId).values()) {
            for (ExecContextSegmentGraphParams.Line line : partTxService.graph(s.id).getExecContextSegmentGraphParams().lines) {
                for (ExecContextSegmentGraphParams.Vertex v : line.tasks) {
                    if (v.anchor != null) {
                        out.put(new ExecContextAnchor(line.ctx, v.anchor), v.taskId);
                    }
                }
            }
        }
        return out;
    }

    private static Variable sole(List<Variable> vars, String name) {
        final List<Variable> found = vars.stream().filter(v -> name.equals(v.name)).toList();
        assertEquals(1, found.size(), "exactly one Variable '" + name + "' expected, found " + variablesDescribed(found));
        return found.getFirst();
    }

    @Test
    public void test_cloneByReference_noTaskRecord_segmentsAsReferences_onlyExecContextLevelInputsOwned() {
        final Long sourceId = runToFinished();

        // ---- the source, before the copy
        final Map<String, String> sourceSegmentsBefore = rawParamsByCtx(sourceId);
        final List<String> sourceJoinsBefore = joinsDescribed(sourceId);
        final List<String> sourceVariablesBefore = variablesDescribed(variables(sourceId));
        final int sourceTaskCount = taskRepository.findByExecContextIdReadOnly(sourceId).size();
        final List<Variable> sourceVars = variables(sourceId);
        final Variable items = sole(sourceVars, "items");
        assertEquals(CommonConsts.TOP_LEVEL_CONTEXT_ID, items.taskContextId, "FIXTURE: 'items' is the source-level input");
        System.out.println("=== source Variables ===\n  " + String.join("\n  ", variablesDescribed(sourceVars)));
        final List<Variable> v1Vars = sourceVars.stream().filter(v -> "v1".equals(v.name)).toList();
        assertFalse(v1Vars.isEmpty(), "FIXTURE: split1 made 'v1' Variables");
        assertTrue(v1Vars.stream().noneMatch(v -> CommonConsts.TOP_LEVEL_CONTEXT_ID.equals(v.taskContextId)),
                "FIXTURE: every 'v1' lives in a level-1 line's context: " + variablesDescribed(v1Vars));
        final Set<Long> inputOnly = segmentReadService.inputOnlyVariableIds(sourceId);
        System.out.println("=== input-only Variable ids: " + inputOnly);
        assertTrue(inputOnly.contains(items.id), "FIXTURE: 'items' is input-only: " + inputOnly);
        assertTrue(v1Vars.stream().anyMatch(v -> inputOnly.contains(v.id)),
                "FIXTURE: a level-1 line head reads a 'v1' that no entry lists as an output - the case the top-level rule "
                        + "exists for: " + variablesDescribed(v1Vars) + ", input-only " + inputOnly);
        assertFalse(sourceJoinsBefore.isEmpty(), "FIXTURE: the splitters' joins must have records");
        final Map<ExecContextAnchor, Long> sourceAnchors = anchoredEntries(sourceId);
        assertEquals(3, sourceAnchors.size(), "FIXTURE: 'entry' on start, 'reset' on the head of both level-1 lines: " + sourceAnchors);

        // ---- the copy
        final List<ExecContextCloneService.CloneStep> steps = new ArrayList<>();
        final ExecContextCloneService.CloneResult r = cloneService.cloneByReference(sourceId,
                ExecContextCloneService.CloneOptions.DEFAULTS.withStepTimer((step, body) -> {
                    steps.add(step);
                    body.run();
                }));
        final Long copyId = r.clonedExecContextId();
        assertNotEquals(sourceId, copyId);
        assertEquals(List.of(ExecContextCloneService.CloneStep.EC, ExecContextCloneService.CloneStep.VARIABLES,
                        ExecContextCloneService.CloneStep.SEGMENTS, ExecContextCloneService.CloneStep.JOINS,
                        ExecContextCloneService.CloneStep.FINALIZE), steps,
                "the steps of a copy by reference, in order - no Task step");
        final ExecContextImpl copyEc = execContextRepository.findByIdNullable(copyId);
        assertNotNull(copyEc);
        assertEquals(EnumsApi.ExecContextState.FINISHED.code, copyEc.state, "the copy ends FINISHED, as a clone does");

        // no Task record
        assertTrue(taskRepository.findByExecContextIdReadOnly(copyId).isEmpty(), "a copy by reference has no Task record");
        assertEquals(0, r.taskCount());
        assertTrue(r.taskIdMap().isEmpty());

        // only the ExecContext-level input
        final List<Variable> copyVars = variables(copyId);
        assertEquals(1, copyVars.size(), "the copy owns only the ExecContext-level input 'items' - not the splitters' 'v1': "
                + variablesDescribed(copyVars));
        final Variable copyItems = copyVars.getFirst();
        assertEquals("items", copyItems.name);
        assertNotEquals(items.id, copyItems.id, "the copy's 'items' is a record of its own");
        assertEquals(copyId, copyItems.execContextId);
        assertEquals(CommonConsts.TOP_LEVEL_CONTEXT_ID, copyItems.taskContextId);
        assertEquals(items.variableBlobId, copyItems.variableBlobId, "the blob is shared, not copied");
        assertEquals(items.inited, copyItems.inited);
        assertEquals(Map.of(items.id, copyItems.id), r.variableIdMap());
        assertEquals(1, r.variableCount());

        // every segment equals the source's but for ref = true
        final Map<String, ExecContextSegment> source = segmentsByCtx(sourceId);
        final Map<String, ExecContextSegment> copy = segmentsByCtx(copyId);
        assertEquals(source.keySet(), copy.keySet(), "one copy segment per source segment, same LINE_CTX_ID");
        assertEquals(1 + 2 + 4 + 8, copy.size(), "the root segment and one per grafted line on three levels");
        final Map<Long, Long> itemsToCopy = Map.of(items.id, copyItems.id);
        for (String ctx : source.keySet()) {
            final ExecContextSegment s = source.get(ctx);
            final ExecContextSegment c = copy.get(ctx);
            assertEquals(copyId, c.execContextId);
            assertEquals(s.forkTaskId, c.forkTaskId, ctx + ": the fork is the source's Task");
            assertEquals(partTxService.graph(s.id).structureHash, partTxService.graph(c.id).structureHash, ctx + ": the structure hash ignores ref - equal to the source's");
            final SegmentContent sp = partTxService.content(s);
            final SegmentContent cp = partTxService.content(c);
            assertEquals(asReferences(sp), cp.graph().lines, ctx + ": the source's lines, every Task entry a reference");
            assertEquals(sp.taskState().registeredLines, cp.taskState().registeredLines, ctx + ": the source's registered lines");
            assertEquals(sp.taskState().states, cp.taskState().states, ctx + ": the states of the source's Tasks");
            assertEquals(sp.triesWasMade(), cp.triesWasMade(), ctx + ": the tries of the source's Tasks");
            assertEquals(entriesDescribed(sp.variableState().variableStates, itemsToCopy), entriesDescribed(cp.variableState().variableStates, Map.of()),
                    ctx + ": the owner's Task ids, ExecContext id and Variable ids, but the copy's 'items'");
        }
        assertEquals(sourceJoinsBefore, joinsDescribed(copyId), "the join records, under the source's join Tasks");

        // an anchor of the source resolves in the copy to the source's Task
        sourceAnchors.forEach((anchor, taskId) -> {
            assertEquals(taskId, anchorService.resolveTaskId(sourceId, anchor), anchor + " in the source");
            assertEquals(taskId, anchorService.resolveTaskId(copyId, anchor), anchor + " in the copy: the source's Task");
        });

        // the source is untouched
        assertEquals(sourceSegmentsBefore, rawParamsByCtx(sourceId), "the source's segment records are unchanged");
        assertEquals(sourceJoinsBefore, joinsDescribed(sourceId), "the source's join records are unchanged");
        assertEquals(sourceVariablesBefore, variablesDescribed(variables(sourceId)), "the source's Variables are unchanged");
        assertEquals(sourceTaskCount, taskRepository.findByExecContextIdReadOnly(sourceId).size(), "the source's Tasks are unchanged");
    }

    @Test
    public void test_cloneByReference_ofACopy_ownsTheCopysInputs_entriesStillNameTheOwner() {
        final Long sourceId = runToFinished();
        final Variable items = sole(variables(sourceId), "items");

        final ExecContextCloneService.CloneResult r1 = cloneService.cloneByReference(sourceId);
        final Long copy1 = r1.clonedExecContextId();
        final Variable copy1Items = sole(variables(copy1), "items");

        final ExecContextCloneService.CloneResult r2 = cloneService.cloneByReference(copy1);
        final Long copy2 = r2.clonedExecContextId();
        assertTrue(taskRepository.findByExecContextIdReadOnly(copy2).isEmpty(), "a copy of a copy has no Task record either");

        final List<Variable> copy2Vars = variables(copy2);
        assertEquals(1, copy2Vars.size(), "the copy of a copy owns only 'items': " + variablesDescribed(copy2Vars));
        final Variable copy2Items = copy2Vars.getFirst();
        assertEquals("items", copy2Items.name);
        assertEquals(Map.of(copy1Items.id, copy2Items.id), r2.variableIdMap(),
                "the copy of a copy copies the FIRST copy's 'items' - the input its source owns, not the original's");
        assertEquals(items.variableBlobId, copy2Items.variableBlobId, "the blob is still shared");

        final Map<String, ExecContextSegment> source = segmentsByCtx(sourceId);
        final Map<String, ExecContextSegment> c2 = segmentsByCtx(copy2);
        assertEquals(source.keySet(), c2.keySet());
        final Map<Long, Long> itemsToCopy2 = Map.of(items.id, copy2Items.id);
        for (String ctx : source.keySet()) {
            final SegmentContent sp = partTxService.content(source.get(ctx));
            final SegmentContent cp = partTxService.content(c2.get(ctx));
            assertEquals(asReferences(sp), cp.graph().lines, ctx + ": still the original's Task ids, every entry a reference");
            assertEquals(partTxService.graph(source.get(ctx).id).structureHash, partTxService.graph(c2.get(ctx).id).structureHash, ctx);
            assertEquals(entriesDescribed(sp.variableState().variableStates, itemsToCopy2), entriesDescribed(cp.variableState().variableStates, Map.of()),
                    ctx + ": the entries name the original owner's Tasks and ExecContext, and the second copy's 'items'");
        }

        anchoredEntries(sourceId).forEach((anchor, taskId) ->
                assertEquals(taskId, anchorService.resolveTaskId(copy2, anchor), anchor + " in the copy of a copy: the original Task"));
    }
}
