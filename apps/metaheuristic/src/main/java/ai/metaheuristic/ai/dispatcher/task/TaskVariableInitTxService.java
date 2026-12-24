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

package ai.metaheuristic.ai.dispatcher.task;

import ai.metaheuristic.ai.dispatcher.beans.TaskImpl;
import ai.metaheuristic.ai.dispatcher.event.EventPublisherService;
import ai.metaheuristic.ai.dispatcher.event.events.InitVariablesEvent;
import ai.metaheuristic.ai.dispatcher.event.events.UpdateTaskExecStatesInExecContextTxEvent;
import ai.metaheuristic.ai.dispatcher.exec_context_segment.ExecContextSegmentReadService;
import ai.metaheuristic.ai.dispatcher.repositories.GlobalVariableRepository;
import ai.metaheuristic.ai.dispatcher.repositories.TaskRepository;
import ai.metaheuristic.ai.dispatcher.variable.VariableTxService;
import ai.metaheuristic.ai.dispatcher.variable.VariableUtils;
import ai.metaheuristic.ai.dispatcher.variable_global.SimpleGlobalVariable;
import ai.metaheuristic.commons.exceptions.CommonRollbackException;
import ai.metaheuristic.ai.exceptions.TaskCreationException;
import ai.metaheuristic.commons.utils.ContextUtils;
import ai.metaheuristic.ai.utils.TxUtils;
import ai.metaheuristic.api.EnumsApi;
import ai.metaheuristic.api.data.exec_context.ExecContextParams;
import ai.metaheuristic.commons.S;
import ai.metaheuristic.commons.yaml.task.TaskParamsYaml;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.jspecify.annotations.Nullable;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * @author Sergio Lissner
 * Date: 6/10/2023
 * Time: 9:08 PM
 */
@Service
@Slf4j
@Profile("dispatcher")
@RequiredArgsConstructor
public class TaskVariableInitTxService {

    private final VariableTxService variableTxService;
    private final TaskExecStateService taskExecStateService;
    private final TaskRepository taskRepository;
    private final GlobalVariableRepository globalVariableRepository;
    private final EventPublisherService eventPublisherService;
    private final TaskTxService taskTxService;

    /**
     * The context of this write is prepared before its transaction, by {@link TaskVariableInitService#intiVariables}
     * (SPRING-TX-RULES sec 1): the Task was checked to be INIT, and its parents' ctxs and its next state were read.
     * The INIT check is repeated on the Task this transaction updates: the write is INIT -> nextState, and a Task that
     * left INIT after the caller's read (e.g. SKIPPED by a graft committed in between) must not be overwritten.
     *
     * @param allParentTaskContextIds the ctxs the Task's inputs are looked up in; null when the ExecContext has no line -
     *                                the inputs aren't initialized then
     * @param nextState               the state the Task's {@code init} moves it to
     */
    @Transactional(rollbackFor = CommonRollbackException.class)
    public void intiVariables(InitVariablesEvent event, ExecContextParams execContextParamsYaml,
                              @Nullable List<String> allParentTaskContextIds, EnumsApi.TaskExecState nextState) {
        TaskImpl task = taskRepository.findById(event.taskId).orElse(null);
        if (task==null) {
            throw new CommonRollbackException();
        }
        if (task.execState!=EnumsApi.TaskExecState.INIT.value) {
            throw new CommonRollbackException();
        }
        if (allParentTaskContextIds!=null) {
            prepareVariables(execContextParamsYaml, task, allParentTaskContextIds);
        }
        task.execState = nextState.value;
        taskExecStateService.updateTaskExecStates(task, nextState, false);
        taskTxService.save(task);

        eventPublisherService.publishUpdateTaskExecStatesInGraphTxEvent(new UpdateTaskExecStatesInExecContextTxEvent(task.execContextId, List.of(task.id)));
    }

    private void prepareVariables(ExecContextParams execContextParamsYaml, TaskImpl task, List<String> allParentTaskContextIds) {
        TxUtils.checkTxExists();

        TaskParamsYaml taskParams = task.getTaskParamsYaml();

        log.info("179.035 prepareVariables() task #{}, processCode: {}, existing inputs: {}, existing outputs: {}",
                task.id, taskParams.task.processCode,
                taskParams.task.inputs.stream().map(i -> i.name).toList(),
                taskParams.task.outputs.stream().map(o -> o.name).toList());

        final Long execContextId = task.execContextId;
        ExecContextParams.Process p = execContextParamsYaml.findProcess(taskParams.task.processCode);
        if (p==null) {
            log.warn("179.040 can't find process '"+taskParams.task.processCode+"' in execContext with Id #"+ execContextId);
            return;
        }

        log.info("179.045 process inputs from ECPY: {}", p.inputs.stream().map(i -> i.name).toList());

        if (taskParams.task.inputs.isEmpty()) {
            p.inputs.stream()
                    .map(v -> toInputVariable(allParentTaskContextIds, v, taskParams.task.taskContextId, execContextId))
                    .collect(Collectors.toCollection(() -> taskParams.task.inputs));
        }
        else {
            log.warn("179.046 task #{} already has inputs: {}, skipping duplicate init", task.id, taskParams.task.inputs.stream().map(i -> i.name).toList());
        }

        log.info("179.047 after collect, task inputs: {}", taskParams.task.inputs.stream().map(i -> i.name).toList());

        variableTxService.initOutputVariables(execContextId, task, p, taskParams);
    }

    private TaskParamsYaml.InputVariable toInputVariable(List<String> allParentTaskContextIds, ExecContextParams.Variable v, String taskContextId, Long execContextId) {
        TaskParamsYaml.InputVariable iv = new TaskParamsYaml.InputVariable();
        if (v.context==EnumsApi.VariableContext.local || v.context==EnumsApi.VariableContext.array) {
            String contextId = Boolean.TRUE.equals(v.parentContext) ? VariableUtils.getParentContext(taskContextId) : taskContextId;
            if (S.b(contextId)) {
                throw new TaskCreationException(
                        S.f("179.080 (S.b(contextId)), name: %s, variableContext: %s, taskContextId: %s, execContextId: %s",
                                v.name, v.context, taskContextId, execContextId));
            }
            Object[] variable = variableTxService.findVariableInAllInternalContexts(allParentTaskContextIds, v.name, execContextId);
            if (variable==null) {
                throw new TaskCreationException(
                        S.f("179.120 (variable==null), name: %s, variableContext: %s, taskContextId: %s, execContextId: %s",
                                v.name, v.context, taskContextId, execContextId));
            }
            iv.id = (Long)variable[0];
            iv.filename = (String)variable[1];
        }
        else {
            SimpleGlobalVariable variable = globalVariableRepository.findIdByName(v.name);
            if (variable==null) {
                throw new TaskCreationException(
                        S.f("179.160 (variable==null), name: %s, variableContext: %s, taskContextId: %s, execContextId: %s",
                                v.name, v.context, taskContextId, execContextId));
            }
            iv.id = variable.id;
        }
        iv.context = v.context;
        iv.name = v.name;
        iv.sourcing = v.sourcing;
        iv.disk = ExecContextParams.DiskParams.toDiskInfo(v.disk);
        iv.git = ExecContextParams.GitParams.toGitInfo(v.git);
        iv.type = v.type;
        iv.setNullable(v.getNullable());
        return iv;
    }

}
