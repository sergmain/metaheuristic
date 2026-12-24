/*
 * Metaheuristic, Copyright (C) 2017-2025, Innovation platforms, LLC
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

package ai.metaheuristic.ai.dispatcher.variable;

import ai.metaheuristic.ai.dispatcher.beans.Variable;
import ai.metaheuristic.ai.dispatcher.data.VariableData;
import ai.metaheuristic.ai.dispatcher.variable_global.SimpleGlobalVariable;
import ai.metaheuristic.ai.exceptions.VariableImmutabilityException;
import ai.metaheuristic.commons.utils.ContextUtils;
import ai.metaheuristic.commons.utils.JsonUtils;
import ai.metaheuristic.commons.yaml.data_storage.DataStorageParamsUtils;
import ai.metaheuristic.api.EnumsApi;
import ai.metaheuristic.api.data.exec_context.ExecContextParams;
import ai.metaheuristic.api.data_storage.DataStorageParams;
import ai.metaheuristic.commons.S;
import ai.metaheuristic.commons.yaml.task.TaskParamsYaml;
import ai.metaheuristic.commons.yaml.variable.VariableArrayParamsYaml;
import lombok.Data;
import lombok.NoArgsConstructor;
import org.jspecify.annotations.Nullable;

import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

/**
 * @author Serge
 * Date: 7/30/2020
 * Time: 10:48 AM
 */
public class VariableUtils {

    public static VariableArrayParamsYaml toVariableArrayParamsYaml(List<VariableHolder> permutedVariables) {
        VariableArrayParamsYaml vapy = new VariableArrayParamsYaml();
        for (VariableHolder pv : permutedVariables) {
            VariableArrayParamsYaml.Variable v = new VariableArrayParamsYaml.Variable();
            if (pv.globalVariable!=null) {
                v.id = pv.globalVariable.id.toString();
                v.name = pv.globalVariable.variable;

                DataStorageParams dsp = DataStorageParamsUtils.UTILS.to(pv.globalVariable.params);
                v.sourcing = dsp.sourcing;
                v.git = dsp.git;
                v.disk = dsp.disk;
                v.filename = pv.globalVariable.filename;
                v.dataType = EnumsApi.DataType.global_variable;
            }
            else {
                Variable variable = Objects.requireNonNull(pv.variable);
                v.id = variable.id.toString();
                v.name = variable.name;

                DataStorageParams dsp = variable.getDataStorageParams();
                v.sourcing = dsp.sourcing;
                v.git = dsp.git;
                v.disk = dsp.disk;
                v.filename = variable.filename;
                v.dataType = EnumsApi.DataType.variable;
            }
            vapy.array.add(v);
        }
        return vapy;
    }

    public static String getNameForVariableInArray() {
        return S.f("mh.array-element-%s-%d", UUID.randomUUID().toString(), System.currentTimeMillis());
    }

    public static String permutationAsString(VariableData.Permutation ps) {
        String s = JsonUtils.getMapper().writeValueAsString(ps);
        return s;
    }

    public static VariableData.Permutation asStringAsPermutation(String json) {
        VariableData.Permutation p = JsonUtils.getMapper().readValue(json, VariableData.Permutation.class);
        return p;
    }

    @Nullable
    public static String getParentContext(String taskContextId) {
        return ContextUtils.deriveParentTaskContextId(taskContextId);
    }

    /**
     * Resolves output variables for a task, creating new DB variables when needed and skipping
     * outputs that are already present in taskOutputs (e.g. after a task reset).
     *
     * @param processOutputs output variable definitions from the process
     * @param taskOutputs existing output variables in the task (may already have entries after reset)
     * @param taskContextId the task's context ID
     * @param findVariable function that finds an existing variable by name and contextId, returns its ID or null
     * @param createVariable function that creates a new uninitialized variable by name and contextId, returns its ID
     */
    public static void initOutputVariables(
            List<ExecContextParams.Variable> processOutputs,
            List<TaskParamsYaml.OutputVariable> taskOutputs,
            String taskContextId,
            VariableResolver findVariable,
            VariableCreator createVariable) {
        initOutputVariables(processOutputs, taskOutputs, taskContextId, findVariable, createVariable, id -> false);
    }

    /**
     * As above. Plan 078 Phase 2, defect 8: a Variable is immutable - a Task's output is a Variable made for that Task. A
     * Variable of the output's name already at the output's ctx and holding a value ({@code holdsValue}) was created
     * before the Task (a graft's binding, another Task's output): it is an input, never written, never abandoned - so the
     * output can't be it (171.865).
     */
    public static void initOutputVariables(
            List<ExecContextParams.Variable> processOutputs,
            List<TaskParamsYaml.OutputVariable> taskOutputs,
            String taskContextId,
            VariableResolver findVariable,
            VariableCreator createVariable,
            VariableHoldsValue holdsValue) {

        Set<String> existingOutputNames = taskOutputs.stream()
                .map(o -> o.name)
                .collect(Collectors.toSet());

        for (ExecContextParams.Variable variable : processOutputs) {
            if (existingOutputNames.contains(variable.name)) {
                continue;
            }
            String contextId = Boolean.TRUE.equals(variable.parentContext) ? VariableUtils.getParentContext(taskContextId) : taskContextId;
            if (S.b(contextId)) {
                throw new IllegalStateException(
                        S.f("171.860 (S.b(contextId)), variableContext: %s, taskContextId: %s",
                                variable.context, taskContextId));
            }

            // Check immutability: walk up parent contexts to see if a variable with the same name
            // already exists in an outer context. If it does and variable is not mutable, reject.
            //
            // The walk stops at the first dynamic-subprocess instance boundary. A taskContextId that
            // carries a '#' instance-path was materialized as a fan-out / graft instance, so its
            // parent belongs to a DIFFERENT runtime instance. Same name + different instance = a
            // different variable key by construction (splitter fan-out, recursive graft), not a
            // shadow — so it is NOT an immutability violation (MHSC-DSL-V2-001 §3b-note, §7). Only a
            // redeclaration WITHIN one instance's lexical scope (no '#' crossed) shadows an
            // immutable variable and is rejected here.
            String childCtxId = contextId;
            String parentCtxId = VariableUtils.getParentContext(childCtxId);
            while (!S.b(parentCtxId) && ContextUtils.getPath(childCtxId) == null) {
                Long existingInParent = findVariable.find(variable.name, parentCtxId);
                if (existingInParent != null) {
                    throw new VariableImmutabilityException(
                            S.f("171.863 Variable '%s' already exists in outer context '%s' and cannot be " +
                                    "redeclared in context '%s'. Variables are immutable by default.",
                                    variable.name, parentCtxId, contextId),
                            variable.name, parentCtxId, contextId);
                }
                childCtxId = parentCtxId;
                parentCtxId = VariableUtils.getParentContext(parentCtxId);
            }

            Long variableId = findVariable.find(variable.name, contextId);
            if (variableId != null && holdsValue.test(variableId)) {
                throw new VariableImmutabilityException(
                        S.f("171.865 Variable '%s' at context '%s' holds a value - it was created before the Task, so it is " +
                                "an input and can't be the Task's output. Variables are immutable.", variable.name, contextId),
                        variable.name, contextId, contextId);
            }
            if (variableId == null) {
                variableId = createVariable.create(variable.name, contextId);
            }

            taskOutputs.add(
                    new TaskParamsYaml.OutputVariable(
                            variableId, EnumsApi.VariableContext.local, variable.name, variable.sourcing,
                            ExecContextParams.GitParams.toGitInfo(variable.git),
                            ExecContextParams.DiskParams.toDiskInfo(variable.disk),
                            null, false, variable.type, true, variable.getNullable(), variable.ext
                    ));
        }
    }

    /**
     * Ensures every declared nullable INPUT variable has a backing Variable row before tasks are
     * produced. A nullable input that nothing provided gets a nullified (null-blob) row created via
     * {@code createNullVariable}, so the rest of the pipeline resolves it like every other nullable
     * variable - a real id pointing at a null blob - in both the cache and non-cache paths.
     * Non-nullable inputs and global inputs are left untouched.
     *
     * @param inputs top-level input variable definitions from the ExecContext
     * @param topLevelContextId the top-level taskContextId to create the rows in
     * @param findVariable finds an existing variable by name and contextId, returns its ID or null
     * @param createNullVariable creates a nullified (null-blob) variable by name and contextId, returns its ID
     */
    public static void initAbsentNullableInputVariables(
            List<ExecContextParams.Variable> inputs,
            String topLevelContextId,
            VariableResolver findVariable,
            VariableCreator createNullVariable) {

        for (ExecContextParams.Variable input : inputs) {
            if (input.context==EnumsApi.VariableContext.global) {
                // global variables are managed separately; never auto-created here
                continue;
            }
            if (!Boolean.TRUE.equals(input.getNullable())) {
                // a non-nullable input must be provided; if it's missing, fail later (179.120)
                continue;
            }
            if (findVariable.find(input.name, topLevelContextId) != null) {
                // already seeded (provided, or explicitly set as null): keep the existing row
                continue;
            }
            createNullVariable.create(input.name, topLevelContextId);
        }
    }

    @FunctionalInterface
    public interface VariableResolver {
        @Nullable Long find(String name, String contextId);
    }

    @FunctionalInterface
    public interface VariableCreator {
        Long create(String name, String contextId);
    }

    /** Plan 078 Phase 2, defect 8: whether the Variable holds a value (it is inited). */
    @FunctionalInterface
    public interface VariableHoldsValue {
        boolean test(Long variableId);
    }

    @Data
    @NoArgsConstructor
    public static class VariableHolder {
        @Nullable
        public Variable variable;

        @Nullable
        public SimpleGlobalVariable globalVariable;

        public VariableHolder(SimpleGlobalVariable globalVariable) {
            this.globalVariable = globalVariable;
        }

        public VariableHolder(Variable variable) {
            this.variable = variable;
        }

        public String getName() {
            return globalVariable!=null ? globalVariable.variable : Objects.requireNonNull(variable).name;
        }

        @Nullable
        public String getFilename() {
            return globalVariable!=null ? globalVariable.filename : Objects.requireNonNull(variable).filename;
        }

        public boolean notInited() {
            return (variable==null || !variable.inited) && globalVariable==null;
        }
    }
}
