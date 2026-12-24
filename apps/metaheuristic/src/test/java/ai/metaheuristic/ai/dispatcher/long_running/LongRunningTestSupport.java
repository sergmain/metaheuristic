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

package ai.metaheuristic.ai.dispatcher.long_running;

import ai.metaheuristic.ai.dispatcher.beans.ExecContextImpl;
import ai.metaheuristic.ai.dispatcher.beans.TaskImpl;
import ai.metaheuristic.ai.dispatcher.beans.Variable;
import ai.metaheuristic.ai.dispatcher.data.ExecContextData;
import ai.metaheuristic.ai.dispatcher.dispatcher_params.DispatcherParamsTopLevelService;
import ai.metaheuristic.ai.dispatcher.exec_context.ExecContextCache;
import ai.metaheuristic.ai.dispatcher.exec_context.ExecContextCreatorService;
import ai.metaheuristic.ai.dispatcher.exec_context.ExecContextCreatorTopLevelService;
import ai.metaheuristic.ai.dispatcher.function.FunctionTxService;
import ai.metaheuristic.ai.dispatcher.repositories.FunctionRepository;
import ai.metaheuristic.ai.dispatcher.repositories.GlobalVariableRepository;
import ai.metaheuristic.ai.dispatcher.repositories.TaskRepository;
import ai.metaheuristic.ai.dispatcher.repositories.VariableRepository;
import ai.metaheuristic.ai.dispatcher.variable.VariableTxService;
import ai.metaheuristic.ai.dispatcher.variable_global.GlobalVariableTxService;
import ai.metaheuristic.ai.preparing.MhInternalTaskPipelineRunner;
import ai.metaheuristic.ai.preparing.PreparingData;
import ai.metaheuristic.ai.preparing.PreparingSourceCodeInitService;
import ai.metaheuristic.ai.yaml.dispatcher.DispatcherParamsYaml;
import ai.metaheuristic.api.ConstsApi;
import ai.metaheuristic.api.EnumsApi;
import ai.metaheuristic.api.data.exec_context.ExecContextApiData;
import ai.metaheuristic.api.data.exec_context.ExecContextParams;
import ai.metaheuristic.commons.spi.GeneralBlobTxService;
import ai.metaheuristic.commons.yaml.function.FunctionConfigYaml;
import ai.metaheuristic.commons.yaml.task.TaskParamsYaml;
import lombok.RequiredArgsConstructor;
import lombok.SneakyThrows;
import org.jspecify.annotations.Nullable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Profile;
import org.springframework.core.io.ClassPathResource;
import org.springframework.stereotype.Service;

import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Plan 078 Phase 0: what the long-running tests share - SourceCodes, global variables, the external Function the
 * factorial pair calls, the simulation of that Function, and the golden text of an ExecContext tree.
 *
 * <p>The golden text has one block per ExecContext of the tree, the root first, then the others by id; an ExecContext is
 * named by its position ({@code ec0} is the root), so the text doesn't depend on ids:
 * <pre>
 * ec1 FINISHED root=ec0 parent=ec0
 *   mh.evaluation0@1=SKIPPED
 *   mh.nop@1=OK
 *   mh.evaluation1@1,2=OK index=1
 * </pre>
 * Every Task is {@code processCode@ctx=STATE}, followed by its outputs as {@code name=value} - {@code <none>} for an
 * output that isn't inited, {@code <null>} for a nullified one. The last line counts the long-running registrations of the
 * tree that are left.
 */
@Service
@Profile("dispatcher")
@RequiredArgsConstructor(onConstructor_ = {@Autowired})
public class LongRunningTestSupport {

    public static final String MULTIPLY_FUNCTION = "mh.multiply:1.2";
    /** The external Function of the lifecycle tests' waiting child - mhsc names a Function without a colon. */
    public static final String WAIT_FUNCTION = "mh.test-078-wait_1.0";

    private final PreparingSourceCodeInitService preparingSourceCodeInitService;
    private final ExecContextCreatorTopLevelService execContextCreatorTopLevelService;
    private final ExecContextCache execContextCache;
    private final TaskRepository taskRepository;
    private final VariableRepository variableRepository;
    private final VariableTxService variableTxService;
    private final FunctionRepository functionRepository;
    private final FunctionTxService functionTxService;
    private final GlobalVariableRepository globalVariableRepository;
    private final GeneralBlobTxService generalBlobTxService;
    private final GlobalVariableTxService globalVariableTxService;
    private final DispatcherParamsTopLevelService dispatcherParamsTopLevelService;
    private final MhInternalTaskPipelineRunner pipelineRunner;

    /** A SourceCode, created once by uid and reused, with the shared company and account. */
    public PreparingData.PreparingSourceCodeData sourceCode(String source, EnumsApi.SourceCodeLang lang) {
        return preparingSourceCodeInitService.beforePreparingSourceCode(source, lang);
    }

    @SneakyThrows
    public static String resource(String path) {
        return new ClassPathResource(path).getContentAsString(StandardCharsets.UTF_8);
    }

    /** A global variable with this value; created once by name. */
    @SneakyThrows
    public void ensureGlobalVariable(String name, String value) {
        if (globalVariableRepository.findIdByName(name) != null) {
            return;
        }
        final byte[] bytes = value.getBytes(StandardCharsets.UTF_8);
        final Long id = generalBlobTxService.createEmptyGlobalVariable(name, name + ".txt");
        globalVariableTxService.storeData(id, new ByteArrayInputStream(bytes), bytes.length);
    }

    /** An external Function record, as the factorial pair's {@code mh.multiply:1.2}; created once by code. */
    public void ensureExternalFunction(String functionCode) {
        if (functionRepository.findIdByCode(functionCode) != null) {
            return;
        }
        final FunctionConfigYaml sc = new FunctionConfigYaml();
        sc.function.code = functionCode;
        sc.function.type = functionCode + "-type";
        sc.function.targets.put(ai.metaheuristic.commons.CommonConsts.MH_DEFAULT_OS_KEY,
                new FunctionConfigYaml.Target(ai.metaheuristic.commons.CommonConsts.DEFAULT_FUNCTION_SRC_DIR, "some-file"));
        sc.function.env = "env-for-test-function";
        sc.function.sourcing = EnumsApi.FunctionSourcing.dispatcher;
        Objects.requireNonNull(sc.function.metas).add(Map.of(ConstsApi.META_MH_TASK_PARAMS_VERSION, "2"));
        final byte[] bytes = "some code for testing".getBytes(StandardCharsets.UTF_8);
        functionTxService.persistFunction(sc, new ByteArrayInputStream(bytes), bytes.length);
    }

    /** The factorial pair's globals and Function: mh_int_0, mh_int_1, mh_int_5 and mh.multiply:1.2. */
    public void ensureFactorialInfra() {
        ensureGlobalVariable("mh_int_0", "0");
        ensureGlobalVariable("mh_int_1", "1");
        ensureGlobalVariable("mh_int_5", "5");
        ensureExternalFunction(MULTIPLY_FUNCTION);
    }

    /** Creates, produces and starts a root ExecContext of the SourceCode, its source-level inputs given by name. */
    public ExecContextImpl createAndStart(PreparingData.PreparingSourceCodeData data, Map<String, ExecContextData.VariableValue> inputs) {
        final ExecContextApiData.UserExecContext context =
                new ExecContextApiData.UserExecContext(data.account.id, data.company.getUniqueId());
        final ExecContextCreatorService.ExecContextCreationResult result = execContextCreatorTopLevelService.createExecContextAndStart(
                data.sourceCode.id, context, true, null, new ExecContextData.ExecContextCreationInfo("078 Phase 0"), inputs);
        assertTrue(result.getErrorMessagesAsList().isEmpty(), "creating the ExecContext must not error, errors: " + result.getErrorMessagesAsStr());
        final ExecContextImpl ec = execContextCache.findById(result.execContext.id, true);
        assertNotNull(ec);
        return ec;
    }

    /**
     * Plan 078 Phase 6 gap: creates, produces and starts a child ExecContext of {@code parentId} in the tree of
     * {@code rootId} - not registered as long-running for any Task, as NRVV's capability step creates its run's ExecContext.
     */
    public ExecContextImpl createAndStartChild(PreparingData.PreparingSourceCodeData data, Map<String, ExecContextData.VariableValue> inputs,
                                               Long rootId, Long parentId) {
        final ExecContextApiData.UserExecContext context =
                new ExecContextApiData.UserExecContext(data.account.id, data.company.getUniqueId());
        final ExecContextCreatorService.ExecContextCreationResult result = execContextCreatorTopLevelService.createExecContextAndStart(
                data.sourceCode.id, context, true, new ExecContextData.RootAndParent(rootId, parentId),
                new ExecContextData.ExecContextCreationInfo("078 a child with a parent only"), inputs);
        assertTrue(result.getErrorMessagesAsList().isEmpty(), "creating the ExecContext must not error, errors: " + result.getErrorMessagesAsStr());
        final ExecContextImpl ec = execContextCache.findById(result.execContext.id, true);
        assertNotNull(ec);
        return ec;
    }

    /**
     * Simulates the factorial's {@code mh.multiply:1.2}: {@code result = inputValue * index}; and {@code mh.test-078-wait_1.0}
     * the same way - with one input it copies it.
     */
    public MhInternalTaskPipelineRunner.SyntheticDataProvider multiply() {
        return (functionCode, tpy) -> {
            assertTrue(MULTIPLY_FUNCTION.equals(functionCode) || WAIT_FUNCTION.equals(functionCode),
                    "only " + MULTIPLY_FUNCTION + " and " + WAIT_FUNCTION + " are external in these fixtures, not " + functionCode);
            long product = 1;
            for (TaskParamsYaml.InputVariable input : tpy.task.inputs) {
                product *= Long.parseLong(variableTxService.getVariableDataAsString(input.id).strip());
            }
            final Map<String, String> outputs = new HashMap<>();
            for (TaskParamsYaml.OutputVariable output : tpy.task.outputs) {
                outputs.put(output.name, Long.toString(product));
            }
            return outputs;
        };
    }

    public void runTree(Long rootExecContextId, int maxIterations) {
        pipelineRunner.runTreeToCompletion(rootExecContextId, multiply(), maxIterations);
    }

    /** As {@link #runTree} for a tree that may not end; true when the root ended FINISHED or ERROR. */
    public boolean runTreeAtMost(Long rootExecContextId, int maxIterations) {
        return pipelineRunner.runTree(rootExecContextId, multiply(), maxIterations);
    }

    public List<Long> treeOf(Long rootExecContextId) {
        return pipelineRunner.treeOf(rootExecContextId);
    }

    public EnumsApi.ExecContextState state(Long execContextId) {
        final ExecContextImpl ec = execContextCache.findById(execContextId, true);
        assertNotNull(ec, "ExecContext #" + execContextId + " must exist");
        return EnumsApi.ExecContextState.fromCode(ec.state);
    }

    /** The stored {@code ROOT_EXEC_CONTEXT_ID} of an ExecContext; null for a root. */
    public @Nullable Long rootExecContextIdOf(Long execContextId) {
        final ExecContextImpl ec = execContextCache.findById(execContextId, true);
        assertNotNull(ec, "ExecContext #" + execContextId + " must exist");
        return ec.rootExecContextId;
    }

    /** The value of a Task's output, as the golden text shows it. */
    public String valueOf(Long variableId) {
        final Variable v = variableRepository.findByIdAsSimple(variableId);
        if (v == null || !v.inited) {
            return "<none>";
        }
        if (v.nullified) {
            return "<null>";
        }
        return variableTxService.getVariableDataAsString(variableId).strip();
    }

    /** The Task of the ExecContext with this process code at this ctx; fails unless there is exactly one. */
    public TaskImpl task(Long execContextId, String processCode, String ctx) {
        final List<TaskImpl> found = taskRepository.findByExecContextIdReadOnly(execContextId).stream()
                .filter(t -> processCode.equals(t.getTaskParamsYaml().task.processCode) && ctx.equals(t.getTaskParamsYaml().task.taskContextId))
                .toList();
        assertEquals(1, found.size(), "exactly one Task " + processCode + "@" + ctx + " expected in ExecContext #" + execContextId);
        return found.getFirst();
    }

    /** The value of the named output of a Task. */
    public String outputOf(TaskImpl task, String outputName) {
        return task.getTaskParamsYaml().task.outputs.stream()
                .filter(o -> o.name.equals(outputName))
                .map(o -> valueOf(o.id))
                .findFirst()
                .orElseThrow(() -> new AssertionError("Task #" + task.id + " has no output " + outputName));
    }

    /** The ExecContext's own inputs, as its SourceCode declares them, in order: {@code name=value} separated by spaces. */
    public String inputsOf(Long execContextId) {
        final ExecContextImpl ec = execContextCache.findById(execContextId, true);
        assertNotNull(ec, "ExecContext #" + execContextId + " must exist");
        return ec.getExecContextParamsYaml().variables.inputs.stream()
                .map(input -> {
                    final var v = variableTxService.findVariableInAllInternalContexts(
                            input.name, ai.metaheuristic.commons.CommonConsts.TOP_LEVEL_CONTEXT_ID, execContextId);
                    return input.name + "=" + (v == null ? "<absent>" : valueOf(v.id));
                })
                .collect(Collectors.joining(" "));
    }

    /** The long-running registrations left for the ExecContexts of the tree. */
    public List<DispatcherParamsYaml.LongRunningExecContext> registrationsOf(Long rootExecContextId) {
        final Set<Long> tree = new HashSet<>(treeOf(rootExecContextId));
        return dispatcherParamsTopLevelService.getLongRunningExecContexts().stream()
                .filter(r -> tree.contains(r.execContextId))
                .toList();
    }

    /** The golden text of the tree - see the class comment. */
    public String describeTree(Long rootExecContextId) {
        final List<Long> tree = treeOf(rootExecContextId);
        final Map<Long, String> label = new HashMap<>();
        for (int i = 0; i < tree.size(); i++) {
            label.put(tree.get(i), "ec" + i);
        }
        final StringBuilder sb = new StringBuilder();
        for (Long ecId : tree) {
            final ExecContextImpl ec = execContextCache.findById(ecId, true);
            assertNotNull(ec);
            final ExecContextParams.@Nullable ExecContextGraph g = ec.getExecContextParamsYaml().execContextGraph;
            sb.append(label.get(ecId)).append(' ').append(EnumsApi.ExecContextState.fromCode(ec.state))
                    .append(" root=").append(g == null ? "-" : label.getOrDefault(g.rootExecContextId, "?"))
                    .append(" parent=").append(g == null ? "-" : label.getOrDefault(g.parentExecContextId, "?"))
                    .append('\n');
            final List<String> lines = new ArrayList<>();
            for (TaskImpl t : taskRepository.findByExecContextIdReadOnly(ecId)) {
                final TaskParamsYaml tpy = t.getTaskParamsYaml();
                final String outputs = tpy.task.outputs.stream()
                        .map(o -> " " + o.name + "=" + valueOf(o.id))
                        .collect(Collectors.joining());
                lines.add("  " + tpy.task.processCode + "@" + tpy.task.taskContextId + "=" + EnumsApi.TaskExecState.from(t.execState) + outputs);
            }
            Collections.sort(lines);
            lines.forEach(l -> sb.append(l).append('\n'));
        }
        sb.append("registrations=").append(registrationsOf(rootExecContextId).size());
        return sb.toString();
    }
}
