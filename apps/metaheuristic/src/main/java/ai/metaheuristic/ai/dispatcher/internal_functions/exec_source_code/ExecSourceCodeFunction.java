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

package ai.metaheuristic.ai.dispatcher.internal_functions.exec_source_code;

import ai.metaheuristic.ai.Consts;
import ai.metaheuristic.ai.dispatcher.beans.SourceCodeImpl;
import ai.metaheuristic.ai.dispatcher.beans.Variable;
import ai.metaheuristic.ai.dispatcher.commons.ArtifactCleanerAtDispatcher;
import ai.metaheuristic.ai.dispatcher.data.ExecContextData;
import ai.metaheuristic.ai.dispatcher.dispatcher_params.DispatcherParamsTopLevelService;
import ai.metaheuristic.ai.dispatcher.exec_context.ExecContextCreatorService;
import ai.metaheuristic.ai.dispatcher.exec_context.ExecContextCreatorTopLevelService;
import ai.metaheuristic.ai.dispatcher.exec_context.ExecContextFSM;
import ai.metaheuristic.ai.dispatcher.exec_context.ExecContextSyncService;
import ai.metaheuristic.ai.dispatcher.exec_context.ExecContextTopLevelService;
import ai.metaheuristic.ai.dispatcher.source_code.SourceCodeCache;
import ai.metaheuristic.api.dispatcher.InternalFunction;
import ai.metaheuristic.ai.dispatcher.repositories.SourceCodeRepository;
import ai.metaheuristic.ai.dispatcher.repositories.VariableRepository;
import ai.metaheuristic.ai.dispatcher.variable.VariableTxService;
import ai.metaheuristic.ai.dispatcher.variable_global.GlobalVariableTxService;
import ai.metaheuristic.ai.exceptions.ExecContextCommonException;
import ai.metaheuristic.ai.exceptions.InternalFunctionException;
import ai.metaheuristic.ai.utils.TxUtils;
import ai.metaheuristic.api.EnumsApi;
import ai.metaheuristic.api.data.OperationStatusRest;
import ai.metaheuristic.api.data.exec_context.ExecContextApiData;
import ai.metaheuristic.api.data.exec_context.ExecContextParams;
import ai.metaheuristic.commons.CommonConsts;
import ai.metaheuristic.commons.yaml.task.TaskParamsYaml;
import ai.metaheuristic.commons.S;
import ai.metaheuristic.commons.utils.DirUtils;
import ai.metaheuristic.commons.utils.MetaUtils;
import lombok.RequiredArgsConstructor;
import lombok.SneakyThrows;
import lombok.extern.slf4j.Slf4j;
import org.apache.commons.lang3.NotImplementedException;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Service;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;

import static ai.metaheuristic.ai.Enums.InternalFunctionProcessing.*;

/**
 * @author Serge
 * Date: 6/10/2021
 * Time: 3:26 PM
 */
@Service
@Slf4j
@Profile("dispatcher")
@RequiredArgsConstructor(onConstructor_={@Autowired})
public class ExecSourceCodeFunction implements InternalFunction {

    private final SourceCodeCache sourceCodeCache;
    private final SourceCodeRepository sourceCodeRepository;
    private final VariableTxService variableTxService;
    private final GlobalVariableTxService globalVariableService;
    private final ExecContextTopLevelService execContextTopLevelService;
    private final ExecContextCreatorTopLevelService execContextCreatorTopLevelService;
    private final ExecContextCreatorService execContextCreatorService;
    private final DispatcherParamsTopLevelService dispatcherParamsTopLevelService;
    private final VariableRepository variableRepository;
    private final ExecContextFSM execContextFSM;

    @Override
    public String getCode() {
        return Consts.MH_EXEC_SOURCE_CODE_FUNCTION;
    }

    @Override
    public String getName() {
        return Consts.MH_EXEC_SOURCE_CODE_FUNCTION;
    }

    public boolean isLongRunning() {
        return true;
    }

    @Override
    @SneakyThrows
    public void process(ExecContextApiData.SimpleExecContext simpleExecContext, Long taskId, String taskContextId, TaskParamsYaml taskParamsYaml) {
        TxUtils.checkTxNotExists();
        ArtifactCleanerAtDispatcher.setBusy();
        try {
            processInternal(simpleExecContext, taskId, taskContextId, taskParamsYaml);
        }
        finally {
            ArtifactCleanerAtDispatcher.notBusy();
        }
    }

    private void processInternal(ExecContextApiData.SimpleExecContext simpleExecContext, Long taskId, String taskContextId, TaskParamsYaml taskParamsYaml) {
        TxUtils.checkTxNotExists();

        String scUid = MetaUtils.getValue(taskParamsYaml.task.metas, Consts.SOURCE_CODE_UID);
        if (S.b(scUid)) {
            throw new InternalFunctionException(meta_not_found, "508.020 meta '"+ Consts.SOURCE_CODE_UID+"' wasn't found");
        }
        SourceCodeImpl sourceCode = sourceCodeCache.findById(simpleExecContext.sourceCodeId);
        if (sourceCode==null) {
            throw new InternalFunctionException(source_code_not_found, "508.030 sourceCode #"+simpleExecContext.sourceCodeId+" wasn't found");
        }
        boolean isArray = MetaUtils.isTrue(taskParamsYaml.task.metas, false, "is-array");

        Long subScId = sourceCodeRepository.findIdByUid(scUid);
        if (subScId==null) {
            throw new InternalFunctionException(source_code_not_found, "508.040 sourceCode '"+scUid+"' wasn't found");
        }
        SourceCodeImpl subSc = sourceCodeCache.findById(subScId);
        if (subSc==null) {
            throw new InternalFunctionException(source_code_not_found, "508.050 sourceCode #"+subScId+" wasn't found");
        }

        Long rootExecContextId = simpleExecContext.getParamsYaml().execContextGraph!=null
                ? simpleExecContext.getParamsYaml().execContextGraph.rootExecContextId
                : simpleExecContext.execContextId;

        ExecContextData.RootAndParent rootAndParent = new ExecContextData.RootAndParent(rootExecContextId, simpleExecContext.execContextId);

        ExecContextApiData.UserExecContext context = new ExecContextApiData.UserExecContext(simpleExecContext.accountId, simpleExecContext.companyId);
        ExecContextCreatorService.ExecContextCreationResult execContextResultRest =
                execContextCreatorTopLevelService.createExecContextAndStart(subSc.id, context, false, rootAndParent, new ExecContextData.ExecContextCreationInfo("by mh.exec-source-code"));

        if (execContextResultRest.isErrorMessages()) {
            throw new InternalFunctionException(exec_context_creation_error,
                            "508.060 execContext for sourceCode '"+scUid+"' wasn't created, error: " + execContextResultRest.getErrorMessagesAsStr());
        }

        final Long childId = execContextResultRest.execContext.id;
        try {
            initAndStartChild(simpleExecContext, taskId, taskParamsYaml, scUid, subSc, execContextResultRest);
        }
        catch (Throwable th) {
            // plan 078 Phase 0, defect 4: the child exists already - it ends ERROR instead of staying behind
            endChildWithError(taskId, childId, simpleExecContext.companyId);
            throw th;
        }
    }

    private void endChildWithError(Long taskId, Long childId, Long companyId) {
        try {
            if (dispatcherParamsTopLevelService.isLongRunning(taskId)) {
                dispatcherParamsTopLevelService.deRegisterLongRunningExecContext(taskId);
            }
            ExecContextSyncService.getWithSync(childId,
                    () -> execContextFSM.changeExecContextStateWithTx(EnumsApi.ExecContextState.ERROR, childId, companyId));
        }
        catch (Throwable e) {
            log.error("508.090 execContext #" + childId + " of Task #" + taskId + " can't be ended with ERROR", e);
        }
    }

    private void initAndStartChild(
            ExecContextApiData.SimpleExecContext simpleExecContext, Long taskId, TaskParamsYaml taskParamsYaml, String scUid,
            SourceCodeImpl subSc, ExecContextCreatorService.ExecContextCreationResult execContextResultRest) {

        final ExecContextParams execContextParamsYaml = execContextResultRest.execContext.getExecContextParamsYaml();

        Path tempDir=null;
        try {
            tempDir = DirUtils.createMhTempPath("mh-exec-source-code-");
            if (tempDir == null) {
                throw new InternalFunctionException(system_error, "508.070 can't create a temporary file");
            }
            for (int i = 0; i < taskParamsYaml.task.inputs.size(); i++) {
                if (execContextParamsYaml.variables.inputs.size()<i+1) {
                    throw new ExecContextCommonException(
                        S.f("508.075 i is bigger than number of input variables. varIndex: %s, number: %s",
                            i, execContextParamsYaml.variables.inputs.size()));
                }

                TaskParamsYaml.InputVariable input = taskParamsYaml.task.inputs.get(i);
                ExecContextParams.Variable inputVariable = execContextParamsYaml.variables.inputs.get(i);

                initInputVariable(tempDir, input, execContextResultRest, execContextParamsYaml, inputVariable);
            }
            for (ExecContextParams.Variable output : execContextParamsYaml.variables.outputs) {
                variableTxService.initOutputVariable(execContextResultRest.execContext.id, output);
            }
        }
        catch (InternalFunctionException e) {
            throw e;
        }
        catch (Throwable th) {
            final String es = "508.075 error " + th.getMessage();
            log.error(es, th);
            throw new InternalFunctionException(system_error, es);
        }
        finally {
            DirUtils.deletePathAsync(tempDir);
        }

        // plan 078 Phase 0, defect 3: the child's Tasks come from the child's own SourceCode, and the errors of that
        // production stop the start - the parent's SourceCode was validated here, and its result was dropped
        final ExecContextCreatorService.ExecContextCreationResult producing =
                execContextCreatorService.produceTasksForExecContext(subSc, execContextResultRest.execContext.id);
        if (producing.isErrorMessages()) {
            throw new InternalFunctionException(exec_context_starting_error,
                            S.f("508.077 tasks for execContext #%d, sourceCode '%s' can't be produced, error: %s",
                                    execContextResultRest.execContext.id, scUid, producing.getErrorMessagesAsStr()));
        }

        dispatcherParamsTopLevelService.registerLongRunningExecContext(taskId, execContextResultRest.execContext.id);

        OperationStatusRest operationStatusRest = execContextTopLevelService.execContextTargetState(
                execContextResultRest.execContext.id, EnumsApi.ExecContextState.STARTED, simpleExecContext.companyId);

        if (operationStatusRest.isErrorMessages()) {
            throw new InternalFunctionException(exec_context_starting_error,
                            "508.080 execContext #"+execContextResultRest.execContext.id+" for sourceCode '"+scUid+"' can't be started, error: " + operationStatusRest.getErrorMessagesAsStr());
        }

    }

    private void initInputVariable(
            Path tempDir, TaskParamsYaml.InputVariable input, ExecContextCreatorService.ExecContextCreationResult execContextResultRest,
            ExecContextParams execContextParamsYaml, ExecContextParams.Variable inputVariable) throws IOException {
        Path tempFile = null;
        switch (input.context) {
            case global:
                tempFile = Files.createTempFile(tempDir, "input-", CommonConsts.BIN_EXT);
                globalVariableService.storeToFileWithTx(input.id, tempFile);
                break;
            case local:
                Variable v = variableRepository.findByIdAsSimple(input.id);
                if (v==null) {
                    throw new InternalFunctionException(variable_not_found, "508.073 can't find a variable #"+ input.id);
                }
                if (v.nullified) {
                    variableTxService.initInputVariableWithNull(execContextParamsYaml.sourceCodeUid, execContextResultRest.execContext.id, inputVariable);
                }
                else {
                    tempFile = Files.createTempFile(tempDir, "input-", CommonConsts.BIN_EXT);
                    variableTxService.storeToFileWithTx(input.id, tempFile);
                }
                break;
            case array:
                throw new NotImplementedException("Not yet");
        }
        if (tempFile!=null) {
            try (InputStream is = Files.newInputStream(tempFile)) {
                variableTxService.createInitializedTx(
                    is, Files.size(tempFile), inputVariable.name, "variable-" + input.name, execContextResultRest.execContext.id, CommonConsts.TOP_LEVEL_CONTEXT_ID, EnumsApi.VariableType.unknown);
            }
        }
    }
}
