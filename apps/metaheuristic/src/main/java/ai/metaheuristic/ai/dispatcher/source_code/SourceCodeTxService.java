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

package ai.metaheuristic.ai.dispatcher.source_code;

import ai.metaheuristic.ai.Globals;
import ai.metaheuristic.ai.dispatcher.beans.ExecContextImpl;
import ai.metaheuristic.ai.dispatcher.beans.SourceCodeImpl;
import ai.metaheuristic.ai.dispatcher.data.SourceCodeData;
import ai.metaheuristic.ai.dispatcher.dispatcher_params.DispatcherParamsTopLevelService;
import ai.metaheuristic.ai.dispatcher.repositories.ExecContextRepository;
import ai.metaheuristic.ai.dispatcher.repositories.SourceCodeRepository;
import ai.metaheuristic.api.EnumsApi;
import ai.metaheuristic.api.data.OperationStatusRest;
import ai.metaheuristic.api.data.SourceCodeGraph;
import ai.metaheuristic.api.data.exec_context.ExecContextParams;
import ai.metaheuristic.api.data.source_code.SourceCodeApiData;
import ai.metaheuristic.api.data.source_code.SourceCodeStoredParamsYaml;
import ai.metaheuristic.api.dispatcher.SourceCode;
import ai.metaheuristic.commons.account.UserContext;
import ai.metaheuristic.commons.utils.PageUtils;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.jspecify.annotations.Nullable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Profile;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.yaml.snakeyaml.error.YAMLException;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.Collectors;

/**
 * <p>Error code prefix: {@code 01.565.} (unique to this class).
 */
@Service
@Slf4j
@Profile("dispatcher")
@RequiredArgsConstructor(onConstructor_={@Autowired})
public class SourceCodeTxService {

    private final Globals globals;
    private final SourceCodeCache sourceCodeCache;
    private final DispatcherParamsTopLevelService dispatcherParamsTopLevelService;
    private final SourceCodeRepository sourceCodeRepository;
    private final SourceCodeValidationService sourceCodeValidationService;
    private final ExecContextRepository execContextRepository;

    @Transactional(readOnly = true)
    public SourceCodeApiData.SourceCodesResult getSourceCodes(Pageable pageable, boolean isArchive, UserContext context) {
        return getSourceCodes(pageable, isArchive, List.of(), context);
    }

    /**
     * @param execStates if not empty, only SourceCodes which have at least one ExecContext in one of these states are returned
     */
    @Transactional(readOnly = true)
    public SourceCodeApiData.SourceCodesResult getSourceCodes(Pageable pageable, boolean isArchive, List<EnumsApi.ExecContextState> execStates, UserContext context) {
        pageable = PageUtils.fixPageSize(globals.dispatcher.rowsLimit.sourceCode, pageable);
        List<Long> sourceCodeIds = sourceCodeRepository.findAllIdsByOrderByIdDesc(context.getCompanyId());
        AtomicInteger count = new AtomicInteger();

        // null means 'no filtering by state of ExecContext at all', an empty set means 'nothing matched'
        @Nullable final Set<Long> idsWithRequestedExecStates = execStates.isEmpty()
                ? null
                : Set.copyOf(execContextRepository.findAllSourceCodeIdsByExecStates(
                        execStates.stream().map(o -> o.code).collect(Collectors.toList())));

        List<SourceCode> activeSourceCodes = sourceCodeIds.stream()
                .filter(id -> idsWithRequestedExecStates==null || idsWithRequestedExecStates.contains(id))
                .map(sourceCodeCache::findById)
                .filter(Objects::nonNull)
                .filter(sourceCode-> {
                    try {
                        SourceCodeStoredParamsYaml scspy = sourceCode.getSourceCodeStoredParamsYaml();
                        boolean b = !scspy.internalParams.archived;
                        b = isArchive != b;
                        if (b) {
                            count.incrementAndGet();
                        }
                        return b;
                    } catch (YAMLException e) {
                        log.error("565.020 Can't parse SourceCode params. It's broken or unknown version. SourceCode id: #{}", sourceCode.getId());
                        log.error("565.025 Params:\n{}", sourceCode.getParams());
                        log.error("565.030 Error: {}", e.toString());
                        return false;
                    }
                }).collect(Collectors.toList());

        List<SourceCode> sourceCodes = activeSourceCodes.stream()
                .skip(pageable.getOffset())
                .limit(pageable.getPageSize())
                .collect(Collectors.toList());

        SourceCodeApiData.SourceCodesResult sourceCodesResult = new SourceCodeApiData.SourceCodesResult();
        sourceCodesResult.items = new PageImpl<>(sourceCodes, pageable, count.get());
        sourceCodesResult.assetMode = globals.dispatcher.asset.mode;
        sourceCodesResult.batches = dispatcherParamsTopLevelService.getBatches();
        sourceCodesResult.experiments = dispatcherParamsTopLevelService.getExperiments();

        return sourceCodesResult;
    }

    /**
     * The 'Started ECs' page: the same SourceCodes as getSourceCodes(pageable, false, execStates, context) lists, not paged,
     * each one together with its ExecContexts which are in one of execStates, and the parent of each listed ExecContext
     * which has one.
     *
     * @param execStates if empty, nothing is listed
     */
    @Transactional(readOnly = true)
    public SourceCodeData.SourceCodesWithExecContextsResult getSourceCodesWithExecContexts(List<EnumsApi.ExecContextState> execStates, UserContext context) {
        SourceCodeData.SourceCodesWithExecContextsResult result = new SourceCodeData.SourceCodesWithExecContextsResult();
        result.assetMode = globals.dispatcher.asset.mode;
        result.batches = dispatcherParamsTopLevelService.getBatches();
        result.experiments = dispatcherParamsTopLevelService.getExperiments();
        if (execStates.isEmpty()) {
            return result;
        }
        List<Object[]> rows = execContextRepository.findAllListItemsWithSourceCodeIdByExecStates(
                execStates.stream().map(o -> o.code).collect(Collectors.toList()));
        Map<Long, List<ai.metaheuristic.api.data.exec_context.ExecContextsListItem>> execContextsBySourceCodeId =
                SourceCodeUtils.groupListItemsBySourceCodeId(rows);

        result.items = SourceCodeUtils.<SourceCodeImpl>pairSourceCodesWithExecContexts(
                sourceCodeRepository.findAllIdsByOrderByIdDesc(context.getCompanyId()),
                execContextsBySourceCodeId,
                sourceCodeCache::findById,
                SourceCodeTxService::isNotArchived);
        result.parents = SourceCodeUtils.<ExecContextImpl, SourceCodeImpl>parentsOf(
                SourceCodeUtils.rootIdsOf(rows, result.items),
                this::graphParentOf,
                execContextRepository::findByIdNullable,
                sourceCodeCache::findById);
        return result;
    }

    /**
     * The parent which the params of an ExecContext name, null when they name none or can't be read - the root is
     * taken as the parent then
     */
    private @Nullable Long graphParentOf(Long execContextId) {
        ExecContextImpl ec = execContextRepository.findByIdNullable(execContextId);
        if (ec==null) {
            return null;
        }
        try {
            ExecContextParams.ExecContextGraph graph = ec.getExecContextParamsYaml().execContextGraph;
            return graph==null ? null : graph.parentExecContextId;
        } catch (YAMLException e) {
            log.warn("01.565.070 Can't parse the params of ExecContext #{}, its root is shown as its parent. Error: {}", execContextId, e.toString());
            return null;
        }
    }

    private static boolean isNotArchived(SourceCodeImpl sourceCode) {
        try {
            return !sourceCode.getSourceCodeStoredParamsYaml().internalParams.archived;
        } catch (YAMLException e) {
            log.error("01.565.060 Can't parse SourceCode params. It's broken or unknown version. SourceCode id: #{}", sourceCode.getId());
            log.error("01.565.065 Error: {}", e.toString());
            return false;
        }
    }

    @Transactional(readOnly = true)
    public SourceCodeApiData.SimpleSourceCodesResult getSimpleSourceCodes(boolean isArchive, UserContext context) {
        List<Long> sourceCodeIds = sourceCodeRepository.findAllIdsByOrderByIdDesc(context.getCompanyId());
        AtomicInteger count = new AtomicInteger();

        List<SourceCodeApiData.SimpleSourceCode> list = sourceCodeIds.stream()
                .map(sourceCodeCache::findById)
                .filter(Objects::nonNull)
                .filter(sourceCode-> {
                    try {
                        SourceCodeStoredParamsYaml scspy = sourceCode.getSourceCodeStoredParamsYaml();
                        boolean b = !scspy.internalParams.archived;
                        b = isArchive != b;
                        if (b) {
                            count.incrementAndGet();
                        }
                        return b;
                    } catch (YAMLException e) {
                        log.error("565.040 Can't parse SourceCode params. It's broken or unknown version. SourceCode id: #{}", sourceCode.getId());
                        log.error("565.045 Params:\n{}", sourceCode.getParams());
                        log.error("565.050 Error: {}", e.toString());
                        return false;
                    }
                })
            .map(o->new SourceCodeApiData.SimpleSourceCode(o.id, o.uid, o.valid))
            .collect(Collectors.toList());

        return new SourceCodeApiData.SimpleSourceCodesResult(list);
    }

    @Transactional
    public OperationStatusRest deleteSourceCodeById(Long sourceCodeId, UserContext context) {
        return deleteSourceCodeById(sourceCodeId);
    }

    @Transactional
    public OperationStatusRest deleteSourceCodeById(@Nullable Long sourceCodeId) {
        return deleteSourceCodeById(sourceCodeId, true);
    }

    @Transactional
    public OperationStatusRest deleteSourceCodeById(@Nullable Long sourceCodeId, boolean checkReplicationMode) {
        if (sourceCodeId==null) {
            return OperationStatusRest.OPERATION_STATUS_OK;
        }
        if (checkReplicationMode && globals.dispatcher.asset.mode== EnumsApi.DispatcherAssetMode.replicated) {
            return new OperationStatusRest(EnumsApi.OperationStatus.ERROR,
                    "565.240 Can't delete a sourceCode while 'replicated' mode of asset is active");
        }
        SourceCodeImpl sourceCode = sourceCodeCache.findById(sourceCodeId);
        if (sourceCode == null) {
            return new OperationStatusRest(EnumsApi.OperationStatus.OK,
                    "565.250 sourceCode wasn't found, sourceCodeId: " + sourceCodeId, null);
        }
        if (!SourceCodeUtils.isDeleteAllowed(sourceCode.latch)) {
            return new OperationStatusRest(EnumsApi.OperationStatus.ERROR,
                    "565.255 Can't delete sourceCode #" + sourceCodeId + ", active latches exist: " + sourceCode.latch);
        }
        sourceCodeCache.deleteById(sourceCodeId);
        return OperationStatusRest.OPERATION_STATUS_OK;
    }

    public static List<ExecContextParams.Variable> findVariableByType(SourceCodeGraph scg, String type) {
        List<ExecContextParams.Variable> list = new ArrayList<>();
        for (ExecContextParams.Process process : scg.processes) {
            findVariableByType(process, type, list);
        }
        return list;
    }

    private static void findVariableByType(ExecContextParams.Process process, String type, List<ExecContextParams.Variable> list) {
        for (ExecContextParams.Variable output : process.outputs) {
            if (type.equals(output.type)) {
                list.add(output);
            }
        }
/*
        if (process.subProcesses!=null) {
            for (SourceCodeParamsYaml.Process p : process.subProcesses.processes) {
                findVariableByType(p, type, list);
            }
        }
*/
    }

    // TODO p3 2023-10-17 do we need Transaction for validating?
    //  Transaction is needed because of dispatcherParamsTopLevelService.registerSourceCode(sourceCode);
    @Transactional
    public SourceCodeApiData.SourceCodeResult validateSourceCode(Long sourceCodeId, UserContext context) {
        final SourceCodeImpl sourceCode = sourceCodeCache.findById(sourceCodeId);
        if (sourceCode == null) {
            String es = "565.280 SourceCode wasn't found, sourceCodeId: " + sourceCodeId;
            return new SourceCodeApiData.SourceCodeResult(es,
                    new SourceCodeApiData.SourceCodeValidationResult(EnumsApi.SourceCodeValidateStatus.SOURCE_CODE_NOT_FOUND_ERROR, es)
            );
        }

        SourceCodeStoredParamsYaml storedParams = sourceCode.getSourceCodeStoredParamsYaml();
        SourceCodeApiData.SourceCodeResult result = new SourceCodeApiData.SourceCodeResult(sourceCode, storedParams.lang, storedParams.source, globals.dispatcher.asset.mode);
        SourceCodeApiData.SourceCodeValidation sourceCodeValidation = sourceCodeValidationService.validate(sourceCode);
        result.errorMessages = sourceCodeValidation.errorMessages;
        result.infoMessages = sourceCodeValidation.infoMessages;
        result.validationResult = sourceCodeValidation.status;
        return result;
    }

    @Transactional
    public SourceCodeApiData.SourceCodeResult createSourceCode(String sourceCodeYamlAsStr, String uid, EnumsApi.SourceCodeLang lang, Long companyUniqueId, @Nullable String type) {

        SourceCodeImpl sourceCode = new SourceCodeImpl();
        SourceCodeStoredParamsYaml scspy = new SourceCodeStoredParamsYaml();
        scspy.source = sourceCodeYamlAsStr;
        scspy.lang = lang;
        scspy.type = type;
        scspy.internalParams.updatedOn = System.currentTimeMillis();
        sourceCode.updateParams(scspy);

        sourceCode.companyId = companyUniqueId;
        sourceCode.createdOn = System.currentTimeMillis();
        sourceCode.uid = uid;
        // denormalized copy of scspy.type, so that listing pages read a column instead of parsing PARAMS per row
        sourceCode.scType = type;
        sourceCode = sourceCodeCache.save(sourceCode);

        SourceCodeApiData.SourceCodeValidation sourceCodeValidation = sourceCodeValidationService.validate(sourceCode);

        SourceCodeApiData.SourceCodeResult result = new SourceCodeApiData.SourceCodeResult(sourceCode, sourceCode.getSourceCodeStoredParamsYaml(), globals.dispatcher.asset.mode);
        result.validationResult = sourceCodeValidation.status;
        if (sourceCodeValidation.infoMessages!=null) {
            result.addInfoMessages(sourceCodeValidation.infoMessages);
        }
        if (sourceCodeValidation.errorMessages!=null) {
            result.addErrorMessages(sourceCodeValidation.errorMessages);
        }
        return result;
    }


    @Transactional
    public OperationStatusRest archiveSourceCodeById(Long sourceCodeId, UserContext context) {
        if (globals.dispatcher.asset.mode== EnumsApi.DispatcherAssetMode.replicated) {
            return new OperationStatusRest(EnumsApi.OperationStatus.ERROR,
                    "565.400 Can't archive a sourceCode while 'replicated' mode of asset is active");
        }
        SourceCodeImpl sourceCode = sourceCodeCache.findById(sourceCodeId);
        if (sourceCode==null) {
            return new OperationStatusRest(EnumsApi.OperationStatus.OK,"565.420 sourceCode wasn't found, sourceCodeId: " + sourceCodeId, null);
        }
        SourceCodeStoredParamsYaml scspy = sourceCode.getSourceCodeStoredParamsYaml();
        scspy.internalParams.archived = true;
        scspy.internalParams.updatedOn = System.currentTimeMillis();
        sourceCode.updateParams(scspy);

        sourceCodeCache.save(sourceCode);
        return OperationStatusRest.OPERATION_STATUS_OK;
    }
}
