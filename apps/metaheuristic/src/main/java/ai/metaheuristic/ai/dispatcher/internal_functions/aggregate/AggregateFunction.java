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

package ai.metaheuristic.ai.dispatcher.internal_functions.aggregate;

import ai.metaheuristic.ai.Consts;
import ai.metaheuristic.ai.dispatcher.beans.Variable;
import ai.metaheuristic.ai.dispatcher.commons.ArtifactCleanerAtDispatcher;
import ai.metaheuristic.ai.dispatcher.exec_context.ExecContextUtilsService;
import ai.metaheuristic.api.dispatcher.InternalFunction;
import ai.metaheuristic.ai.dispatcher.repositories.VariableRepository;
import ai.metaheuristic.ai.dispatcher.variable.VariableSyncService;
import ai.metaheuristic.ai.dispatcher.variable.VariableTxService;
import ai.metaheuristic.ai.exceptions.InternalFunctionException;
import ai.metaheuristic.ai.exceptions.VariableDataNotFoundException;
import ai.metaheuristic.ai.mhbp.scenario.ScenarioUtils;
import ai.metaheuristic.commons.utils.*;
import ai.metaheuristic.ai.utils.TxUtils;
import ai.metaheuristic.ai.yaml.metadata_aggregate_function.MetadataAggregateFunctionParamsYaml;
import ai.metaheuristic.ai.yaml.metadata_aggregate_function.MetadataAggregateFunctionParamsYamlUtils;
import ai.metaheuristic.api.EnumsApi;
import ai.metaheuristic.api.data.exec_context.ExecContextApiData;
import ai.metaheuristic.api.data.exec_context.ExecContextParams;
import ai.metaheuristic.commons.yaml.task.TaskParamsYaml;
import ai.metaheuristic.commons.S;
import lombok.RequiredArgsConstructor;
import lombok.SneakyThrows;
import lombok.extern.slf4j.Slf4j;
import org.apache.commons.io.file.PathUtils;
import org.apache.commons.lang3.StringUtils;
import org.apache.commons.lang3.SystemUtils;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Profile;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

import static ai.metaheuristic.ai.Enums.InternalFunctionProcessing.*;

/**
 * @author Serge
 * Date: 3/13/2020
 * Time: 11:19 PM
 */
@Service
@Slf4j
@Profile("dispatcher")
@RequiredArgsConstructor(onConstructor_={@Autowired})
public class AggregateFunction implements InternalFunction {

    // this type only for aggregating result.
    // if internal function doesn't support or won't support such aggregation, don't create a new type
    public enum AggregateType {
        zip(true, EnumsApi.VariableType.zip), text(true, EnumsApi.VariableType.text),
        ww2003(true, EnumsApi.VariableType.xml), html(false, EnumsApi.VariableType.html),
        pdf(false, EnumsApi.VariableType.pdf);

        public final boolean supported;
        public final EnumsApi.VariableType type;

        AggregateType(boolean supported, EnumsApi.VariableType type) {
            this.supported = supported;
            this.type = type;
        }
    }

    public static final String VARIABLES = "variables";
    // comma-separated types: every process output of the ExecContext declaring one of them is collected,
    // as if its name were listed in meta 'variables'; together with 'variables' the union is collected
    public static final String VARIABLE_TYPES = "variable-types";
    public static final String TYPE = "type";
    public static final String PRODUCE_METADATA = "produce-metadata";
    public static final String TEXT_SEPARATOR = "text-separator";
    public static final String DEFAULT_TEXT_SEPARATOR = "\n";

    private final VariableRepository variableRepository;
    private final VariableTxService variableTxService;
    private final ExecContextUtilsService execContextUtilsService;
    private final AggregateToWW2003Service aggregateToWW2003Service;

    private static final String META_ERROR_CONTROL = "error-control-policy";
    public enum ErrorControlPolicy { fail, ignore }

    @Override
    public String getCode() {
        return Consts.MH_AGGREGATE_FUNCTION;
    }

    @Override
    public String getName() {
        return Consts.MH_AGGREGATE_FUNCTION;
    }

    public boolean isScenarioCompatible() {
        return true;
    }

    @Override
    public void process(
            ExecContextApiData.SimpleExecContext simpleExecContext, Long taskId, String taskContextId,
            TaskParamsYaml taskParamsYaml) {
        TxUtils.checkTxNotExists();
        ArtifactCleanerAtDispatcher.setBusy();
        try {
            processInternal(simpleExecContext, taskId, taskParamsYaml);
        }
        finally {
            ArtifactCleanerAtDispatcher.notBusy();
        }
    }

    @SneakyThrows
    private void processInternal(ExecContextApiData.SimpleExecContext simpleExecContext, Long taskId, TaskParamsYaml taskParamsYaml) {

        if (taskParamsYaml.task.outputs.size()!=1) {
            throw new InternalFunctionException(
                    number_of_outputs_is_incorrect, "979.020 There must be only one output variable, current: "+ taskParamsYaml.task.outputs);
        }

        final boolean produceMetadata = MetaUtils.isTrue(taskParamsYaml.task.metas, true, PRODUCE_METADATA);
        String resultTypeStr = MetaUtils.getValue(taskParamsYaml.task.metas, TYPE);
        AggregateType resultType = S.b(resultTypeStr) ? AggregateType.zip : AggregateType.valueOf(resultTypeStr);

        List<String> namesByMeta = getNamesOfVariables(taskParamsYaml.task.metas);
        List<String> types = getTypesOfVariables(taskParamsYaml.task.metas);
        if (CollectionUtils.isEmpty(namesByMeta) && CollectionUtils.isEmpty(types)) {
            throw new InternalFunctionException(
                    meta_not_found, "979.080 Meta 'variables' wasn't found or empty, process: " + taskParamsYaml.task.processCode);
        }
        List<String> names = unionOfNames(namesByMeta,
                types==null ? null : getNamesOfVariablesByTypes(simpleExecContext.paramsYaml, types));

        // a type nothing declares contributes no name - then there is nothing to read
        List<Variable> list = names.isEmpty()
                ? List.of()
                : variableRepository.getIdAndStorageUrlInVarsForExecContext(simpleExecContext.execContextId, names.toArray(String[]::new));

        String policyMeta = MetaUtils.getValue(taskParamsYaml.task.metas, META_ERROR_CONTROL);
        ErrorControlPolicy policy = S.b(policyMeta) ? ErrorControlPolicy.ignore : ErrorControlPolicy.valueOf(policyMeta);

        Path tempDir = null;
        try {
            tempDir = DirUtils.createMhTempPath("mh-aggregate-internal-context-");
            if (tempDir==null) {
                throw new InternalFunctionException(
                        system_error, "979.100 Can't create temporary directory in dir "+ SystemUtils.JAVA_IO_TMPDIR);
            }

            TaskParamsYaml.OutputVariable outputVariable = taskParamsYaml.task.outputs.get(0);
            Path outputDir = tempDir.resolve(outputVariable.name);
            Files.createDirectory(outputDir);

            List<Variable> variables = new ArrayList<>();
            LinkedHashSet<String> taskContextIds = new LinkedHashSet<>();

            // TODO p3 2023-06-06 replace with sorting which is being used for 'State of Tasks'
            list.stream().map(o->o.taskContextId).collect(Collectors.toCollection(()->taskContextIds));

            for (String contextId : taskContextIds) {
                String normalizedContextId = ContextUtils.normalize(contextId);
                Path taskContextDir = outputDir.resolve(normalizedContextId);
                MetadataAggregateFunctionParamsYaml mafpy = new MetadataAggregateFunctionParamsYaml();
                try {
                    Files.createDirectory(taskContextDir);
                }
                catch (IOException e) {
                    throw new RuntimeException(e);
                }
                list.stream().filter(t-> contextId.equals(t.taskContextId))
                        .forEach( v->{
                            if (v.nullified) {
                                return;
                            }
                            try {
                                switch(resultType) {
                                    case zip -> {
                                        String ext = execContextUtilsService.getExtensionForVariable(simpleExecContext.execContextId, v.id, "");
                                        Path varFile = taskContextDir.resolve(v.name + ext);
                                        if (produceMetadata) {
                                            mafpy.mapping.add(Map.of(varFile.getFileName().toString(), v.name));
                                        }
                                        variableTxService.storeToFileWithTx(v.id, varFile);
                                    }
                                    case text, ww2003 -> {
                                        variables.add(v);
                                    }
                                    default -> throw new InternalFunctionException(
                                            system_error, "979.100 Can't create temporary directory in dir "+ SystemUtils.JAVA_IO_TMPDIR);
                                }
                            } catch (VariableDataNotFoundException e) {
                                log.error("979.140 Variable #{}, name {},  wasn't found", v.id, v.name);
                                if (policy==ErrorControlPolicy.fail) {
                                    throw e;
                                }
                            }
                        });
                if (produceMetadata) {
                    Path metadataFile = taskContextDir.resolve(Consts.MH_METADATA_YAML_FILE_NAME);
                    try {
                        Files.writeString(metadataFile, MetadataAggregateFunctionParamsYamlUtils.BASE_YAML_UTILS.toString(mafpy));
                    } catch (IOException e) {
                        final String es = "979.200 error";
                        log.error(es, e);
                        if (policy==ErrorControlPolicy.fail) {
                            throw new RuntimeException(es, e);
                        }
                    }
                }
            };

            switch(resultType) {
                case zip -> {
                    Path zipFile = tempDir.resolve("result-for-"+outputVariable.id+'-'+outputVariable.name+".zip");
                    ZipUtils.createZip(outputDir, zipFile);

                    VariableSyncService.getWithSyncVoidForCreation(outputVariable.id,
                            ()-> variableTxService.storeDataInVariable(outputVariable, zipFile));
                }
                case text -> {
                    if (variables.isEmpty()) {
                        // nothing contributed - every collected Variable is nullified, or none exists:
                        // the result is null (null in, null out), never a zero-length value (171.120)
                        VariableSyncService.getWithSyncVoidForCreation(outputVariable.id,
                                ()-> variableTxService.setVariableAsNull(taskId, outputVariable.id));
                    }
                    else {
                        String text = variables.stream().map(v-> variableTxService.getVariableDataAsString(v.id)).collect(Collectors.joining(getTextSeparator(taskParamsYaml.task.metas)));
                        VariableSyncService.getWithSyncVoidForCreation(outputVariable.id,
                                ()-> variableTxService.storeStringInVariable(simpleExecContext.execContextId, taskId, outputVariable, text));
                    }
                }
                case ww2003 -> {
                    Path ww2003File = tempDir.resolve("result-for-"+outputVariable.id+'-'+outputVariable.name+".xml");
                    aggregateToWW2003Service.aggregate(ww2003File, variables);

                    VariableSyncService.getWithSyncVoidForCreation(outputVariable.id,
                            ()-> variableTxService.storeDataInVariable(outputVariable, ww2003File));
                }
            }
        }
        finally {
            if (tempDir!=null) {
                try {
                    PathUtils.deleteDirectory(tempDir);
                } catch (Throwable th) {
                    log.error("Error", th);
                }
            }
        }
    }

    /**
     * The separator placed between the values joined when type = "text": meta "text-separator", or a single
     * newline when the meta is absent. The meta is defined as an escaped string - "\n", "\n\n", "\t" - never as
     * a literal line break; its Java escape sequences are translated here.
     */
    public static String getTextSeparator(List<Map<String, String>> metas) {
        final String value = MetaUtils.getValue(metas, TEXT_SEPARATOR);
        return value==null ? DEFAULT_TEXT_SEPARATOR : value.translateEscapes();
    }

    /**
     * The types listed in meta "variable-types", comma-separated, each stripped; null when the meta is absent or lists
     * nothing.
     */
    @Nullable
    public static List<String> getTypesOfVariables(List<Map<String, String>> metas) {
        String[] typesBefore = StringUtils.split(MetaUtils.getValue(metas, VARIABLE_TYPES), ",");
        if (typesBefore==null || typesBefore.length==0) {
            return null;
        }
        List<String> types = new ArrayList<>();
        for (String s : typesBefore) {
            final String type = s.strip();
            if (!S.b(type) && !types.contains(type)) {
                types.add(type);
            }
        }
        return types.isEmpty() ? null : types;
    }

    /**
     * The names of every process output of the ExecContext that declares one of the types, in the order the processes
     * are declared, each name once. A Variable's type is not stored with the Variable - it is declared on the outputs of
     * the ExecContext's processes, so it is read from there: the processes (nested ones included - the graph keeps them
     * in one list) and the bodies of the groups.
     */
    public static List<String> getNamesOfVariablesByTypes(ExecContextParams params, List<String> types) {
        LinkedHashSet<String> names = new LinkedHashSet<>();
        params.processes.forEach(p -> collectOutputsOfTypes(p, types, names));
        params.groups.forEach(g -> g.body.forEach(p -> collectOutputsOfTypes(p, types, names)));
        return new ArrayList<>(names);
    }

    private static void collectOutputsOfTypes(ExecContextParams.Process process, List<String> types, LinkedHashSet<String> names) {
        for (ExecContextParams.Variable output : process.outputs) {
            if (output.type!=null && types.contains(output.type)) {
                names.add(output.name);
            }
        }
    }

    /**
     * Meta 'variables' first, then the names found by type, each name once.
     */
    public static List<String> unionOfNames(@Nullable List<String> namesByMeta, @Nullable List<String> namesByTypes) {
        LinkedHashSet<String> names = new LinkedHashSet<>();
        if (namesByMeta!=null) {
            names.addAll(namesByMeta);
        }
        if (namesByTypes!=null) {
            names.addAll(namesByTypes);
        }
        return new ArrayList<>(names);
    }

    @Nullable
    public static List<String> getNamesOfVariables(List<Map<String, String>> metas) {
        String[] namesBefore = StringUtils.split(MetaUtils.getValue(metas, VARIABLES), ",");
        if (namesBefore==null || namesBefore.length==0) {
            return null;
        }
        List<String> names = new ArrayList<>();
        for (String s : namesBefore) {
            List<String> vars = ScenarioUtils.getVariables(s.strip(), true);
            if (vars.isEmpty()) {
                continue;
            }
            final String str = vars.get(0);
            if (!S.b(str)) {
                names.add(StrUtils.getVariableName(str, ()-> {
                    throw new InternalFunctionException(
                            name_of_variable_in_meta_is_broken, "979.480 Meta 'variables' wasn't found or empty, s: " + s);
                }));
            }
        }
        return names.isEmpty() ? null : names;
    }
}
