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

package ai.metaheuristic.ai.processor.comm.jvm;

import ai.metaheuristic.ai.dispatcher.commons.ArtifactCleanerAtDispatcher;
import ai.metaheuristic.ai.dispatcher.exec_context.ExecContextVariableTopLevelService;
import ai.metaheuristic.ai.dispatcher.southbridge.SouthbridgeService;
import ai.metaheuristic.ai.dispatcher.southbridge.UploadResult;
import ai.metaheuristic.ai.exceptions.CommonErrorWithDataException;
import ai.metaheuristic.ai.utils.cleaner.CleanerInfo;
import ai.metaheuristic.api.EnumsApi;
import ai.metaheuristic.commons.comm.CommResult;
import ai.metaheuristic.commons.comm.CommStatus;
import ai.metaheuristic.commons.comm.UploadOutcome;
import ai.metaheuristic.commons.comm.VariableTransfer;
import ai.metaheuristic.commons.utils.DirUtils;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.jspecify.annotations.Nullable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Profile;
import org.springframework.core.io.AbstractResource;
import org.springframework.http.ResponseEntity;
import org.springframework.stereotype.Service;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.function.Supplier;

/**
 * plan 081: comm-jvm - Variable data as direct calls of the Dispatcher's services in the same JVM, with what
 * SouthbridgeController does around them. Data travels only as a stream copied to a file, or as a path.
 *
 * <p>Error code prefix: {@code 01.866.} (unique to this class).
 */
@Service
@Slf4j
@Profile("processor & dispatcher & comm-jvm")
@RequiredArgsConstructor(onConstructor_={@Autowired})
public class JvmVariableTransfer implements VariableTransfer {

    private final SouthbridgeService southbridgeService;
    private final ExecContextVariableTopLevelService execContextVariableTopLevelService;

    @Override
    public CommResult<Void> download(String dispatcherUrl, String dataType, @Nullable Long taskId, String dataId, Path target) {
        // chunkSize null - the whole data in one stream
        return copyDelivered(() -> southbridgeService.deliverData(taskId, EnumsApi.DataType.valueOf(dataType), dataId, null, 0), target);
    }

    /**
     * Copies what SouthbridgeService.deliverData() returned to target, then closes its streams and deletes its
     * toClean paths - what the HTTP path leaves to the response and to CleanerInterceptor.
     */
    public static CommResult<Void> copyDelivered(Supplier<CleanerInfo> delivery, Path target) {
        final CleanerInfo resource;
        try {
            resource = delivery.get();
        }
        catch (CommonErrorWithDataException e) {
            // as SouthbridgeController and AssetController answer 410
            return CommResult.of(CommStatus.GONE);
        }
        try {
            final ResponseEntity<AbstractResource> entity = resource.entity;
            if (entity==null) {
                return new CommResult<>(CommStatus.SERVER_ERROR, null, "no entity was delivered");
            }
            final int code = entity.getStatusCode().value();
            if (code==204) {
                // the Variable is null
                return CommResult.of(CommStatus.NO_CONTENT);
            }
            if (code!=200) {
                return new CommResult<>(CommStatus.OTHER, null, Integer.toString(code));
            }
            final AbstractResource body = entity.getBody();
            if (body==null) {
                return new CommResult<>(CommStatus.SERVER_ERROR, null, "no body was delivered");
            }
            try (InputStream is = body.getInputStream()) {
                Files.copy(is, target, StandardCopyOption.REPLACE_EXISTING);
            }
            return CommResult.ok(null);
        }
        catch (IOException e) {
            log.error("01.866.010 Error while copying the delivered data to " + target, e);
            return new CommResult<>(CommStatus.SERVER_ERROR, null, e.getClass().getName());
        }
        finally {
            // !!! the order of SouthbridgeService's cleaning: InputStream - FIRST, files - SECOND
            for (InputStream inputStream : resource.inputStreams) {
                try {
                    inputStream.close();
                }
                catch (IOException e) {
                    log.warn("01.866.020 Error while closing a delivered stream: {}", e.getMessage());
                }
            }
            DirUtils.deletePaths(resource.toClean);
        }
    }

    @Override
    public CommResult<UploadOutcome> upload(String dispatcherUrl, long taskId, long variableId, Path file) {
        // as SouthbridgeController.uploadVariable does
        ArtifactCleanerAtDispatcher.setBusy();
        try {
            return outcome(execContextVariableTopLevelService.uploadVariable(file, taskId, variableId));
        }
        finally {
            ArtifactCleanerAtDispatcher.notBusy();
        }
    }

    @Override
    public CommResult<UploadOutcome> uploadNull(String dispatcherUrl, long taskId, long variableId) {
        // as SouthbridgeController.uploadVariable does with nullified==true
        ArtifactCleanerAtDispatcher.setBusy();
        try {
            return outcome(execContextVariableTopLevelService.setVariableAsNull(taskId, variableId));
        }
        finally {
            ArtifactCleanerAtDispatcher.notBusy();
        }
    }

    private static CommResult<UploadOutcome> outcome(UploadResult result) {
        return CommResult.ok(new UploadOutcome(result.status.name(), result.error));
    }

    @Override
    public CommResult<String> variableStatus(String dispatcherUrl, long variableId) {
        return CommResult.ok(execContextVariableTopLevelService.getVariableStatus(variableId));
    }
}
