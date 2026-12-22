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
package ai.metaheuristic.aws.storage;

import ai.metaheuristic.ai.dispatcher.beans.CacheVariable;
import ai.metaheuristic.ai.dispatcher.beans.GlobalVariable;
import ai.metaheuristic.ai.dispatcher.beans.Variable;
import ai.metaheuristic.ai.dispatcher.repositories.CacheVariableRepository;
import ai.metaheuristic.ai.dispatcher.repositories.FunctionRepository;
import ai.metaheuristic.ai.dispatcher.repositories.GlobalVariableRepository;
import ai.metaheuristic.ai.dispatcher.repositories.VariableRepository;
import ai.metaheuristic.ai.dispatcher.storage.GeneralBlobService;
import ai.metaheuristic.ai.exceptions.FunctionDataErrorException;
import ai.metaheuristic.ai.exceptions.FunctionDataNotFoundException;
import ai.metaheuristic.ai.exceptions.VariableCommonException;
import ai.metaheuristic.ai.exceptions.VariableDataNotFoundException;
import ai.metaheuristic.api.EnumsApi;
import ai.metaheuristic.commons.spi.DispatcherBlobStorage;
import ai.metaheuristic.commons.spi.StoredVariable;
import ai.metaheuristic.commons.yaml.task.TaskParamsYaml;
import jakarta.annotation.PostConstruct;
import lombok.RequiredArgsConstructor;
import lombok.SneakyThrows;
import lombok.extern.slf4j.Slf4j;
import org.apache.commons.io.IOUtils;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import software.amazon.awssdk.core.ResponseInputStream;
import software.amazon.awssdk.core.sync.RequestBody;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.model.GetObjectRequest;
import software.amazon.awssdk.services.s3.model.GetObjectResponse;
import software.amazon.awssdk.services.s3.model.NoSuchKeyException;
import software.amazon.awssdk.services.s3.model.PutObjectRequest;

import java.io.BufferedInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Timestamp;
import java.util.function.Consumer;

/**
 * S3-backed implementation of DispatcherBlobStorage. Drop-in swap for DiskBlobStorageService:
 * same SPI, same transactional surface, same error semantics - only the storage primitive
 * differs (S3 object vs file on disk).
 *
 * Key layout uses S3KeyUtils to spread blobs across many S3 prefix partitions, which matters
 * once a project carries hundreds of thousands of RG variables.
 *
 * @author Sergio Lissner
 */
@Slf4j
@Service
// ! The storage backend does NOT depend on a licence backend. "aws-lm" is deliberately absent:
// which object store the bytes go to and who vouches for the licence are independent choices, and
// an installation running the offline signed backend may legitimately use S3-compatible storage -
// MinIO or an on-prem gateway via mh.aws.s3.endpoint-override and path-style-access.
//
// What protects compliance mode is unchanged and was never this expression: reaching it needs a
// real Object Lock bucket in a real AWS account, and that cannot be forged. An earlier revision
// also required "aws-lm" here on the reasoning that a bean which does not exist has no check to
// delete; the term was removed because it never added to that protection and did block the
// combination above. S3StorageProfileGatingTest pins both expressions and asserts that neither
// names any licence backend.
@Profile({"dispatcher & external-storage & s3-storage"})
@RequiredArgsConstructor(onConstructor_={@Autowired})
public class S3BlobStorageService implements DispatcherBlobStorage {

    /**
     * Holds per-kind context (which top-level prefix to use) and offers the same trio of
     * operations DiskBlobStorageService.DataStorage exposes: accessData / getStreamById / storeData.
     */
    private static final class DataStorage {

        private final String kind;
        private final S3Client s3Client;
        private final S3StorageProperties props;

        DataStorage(String kind, S3Client s3Client, S3StorageProperties props) {
            this.kind = kind;
            this.s3Client = s3Client;
            this.props = props;
        }

        void accessData(Long id, Consumer<InputStream> processBlobDataFunc) throws IOException {
            final String key = S3KeyUtils.key(kind, id);
            try (ResponseInputStream<GetObjectResponse> ris = getObject(key);
                 BufferedInputStream bis = new BufferedInputStream(ris, 0x1000)) {
                processBlobDataFunc.accept(bis);
            }
            catch (NoSuchKeyException e) {
                String es = "176.040 Variable #" + id + " wasn't found (s3 key: " + key + ")";
                log.warn(es);
                throw new VariableDataNotFoundException(id, EnumsApi.VariableContext.local, es);
            }
        }

        InputStream getStreamById(Long id) throws IOException {
            final String key = S3KeyUtils.key(kind, id);
            try {
                return getObject(key);
            }
            catch (NoSuchKeyException e) {
                String es = "176.080 Variable #" + id + " wasn't found (s3 key: " + key + ")";
                log.warn(es);
                throw new VariableDataNotFoundException(id, EnumsApi.VariableContext.local, es);
            }
        }

        void storeData(Long id, InputStream is, long size) throws IOException {
            final String key = S3KeyUtils.key(kind, id);
            PutObjectRequest req = PutObjectRequest.builder()
                    .bucket(props.getBucket())
                    .key(key)
                    .build();

            if (size > 0) {
                // known length - stream straight to S3, no intermediate buffering
                s3Client.putObject(req, RequestBody.fromInputStream(is, size));
            }
            else {
                // unknown length (e.g. copyVariableData passes -1). S3 single-PUT requires
                // content-length, so buffer to a temp file first, then upload by path.
                // For multi-GB streams a real deployment should switch to S3TransferManager.
                Path tmp = Files.createTempFile("mh-s3-blob-" + id + "-", ".bin");
                try {
                    try (var os = Files.newOutputStream(tmp)) {
                        IOUtils.copyLarge(is, os);
                    }
                    s3Client.putObject(req, RequestBody.fromFile(tmp));
                }
                finally {
                    try {
                        Files.deleteIfExists(tmp);
                    }
                    catch (IOException e) {
                        log.warn("176.100 failed to delete temp file {}: {}", tmp, e.getMessage());
                    }
                }
            }
        }

        private ResponseInputStream<GetObjectResponse> getObject(String key) {
            GetObjectRequest req = GetObjectRequest.builder()
                    .bucket(props.getBucket())
                    .key(key)
                    .build();
            return s3Client.getObject(req);
        }
    }

    private final VariableRepository variableRepository;
    private final GeneralBlobService generalBlobService;
    private final S3Client s3Client;
    private final S3StorageProperties props;

    private DataStorage dataStorageVariable;

    @PostConstruct
    public void init() {
        dataStorageVariable = new DataStorage(S3KeyUtils.KIND_VARIABLE, s3Client, props);
    }

    @Override
    public void accessVariableData(Long variableBlobId, Consumer<InputStream> processBlobDataFunc) throws IOException {
        dataStorageVariable.accessData(variableBlobId, processBlobDataFunc);
    }

    @SneakyThrows
    @Override
    public InputStream getVariableDataAsStreamById(Long variableBlobId) {
        return dataStorageVariable.getStreamById(variableBlobId);
    }

    @SneakyThrows
    @Override
    public void storeVariableData(Long variableBlobId, InputStream is, long size, String kind) {
        if (size<=0) {
            throw new IllegalStateException("174.245 Variable can't be of zero length, variableBlobId: " + variableBlobId);
        }
        // KIND was recorded on the anchor row when the caller allocated it via createEmptyVariable(kind),
        // so nothing is written to the DB here. The parameter is still validated, because a caller passing
        // a blank or over-long kind is a bug worth failing on at the same place the DB backend fails on it.
        DispatcherBlobStorage.normalizeKind(kind);
        dataStorageVariable.storeData(variableBlobId, is, size);
    }

    @SneakyThrows
    @Override
    public Long createAndStoreVariableData(InputStream is, long size, String kind) {
        if (size<=0) {
            throw new IllegalStateException("174.176 Variable can't be of zero length");
        }
        // Immutability (WORM): S3 mints a fresh anchor id then puts the object. Over-write protection is
        // enforced physically by S3 Object Lock in governance mode, so no explicit existence check here.
        final Long variableBlobId = generalBlobService.createVariableIfNotExist(null, kind);
        dataStorageVariable.storeData(variableBlobId, is, size);
        return variableBlobId;
    }

    @Override
    public void deleteVariableData(Long variableBlobId) {
        // Immutability (WORM): deliberately a no-op, and the only backend for which that is true.
        //
        // S3 Object Lock in governance mode makes the object physically undeletable for the duration of its
        // retention, so there is no delete to perform. Dropping the mh_variable_blob row instead would be
        // strictly worse than doing nothing: the row carries the id the S3 key is derived from, so removing it
        // would strand an object that cannot be removed and can no longer be addressed either.
        //
        // A blob therefore outlives every reference to it in compliance mode. That is the intended behaviour -
        // it is what the mode is bought for - and it is why this method is specified as "caller stops
        // referencing" rather than "storage deletes".
    }

    @SneakyThrows
    @Override
    public void copyVariableData(StoredVariable sourceVariable, TaskParamsYaml.OutputVariable targetVariable) {
        Variable trg = variableRepository.findById(targetVariable.id).orElse(null);
        if (trg==null) {
            log.warn("!!! trying to copy date to non-existed variable");
            return;
        }

        trg.variableBlobId = generalBlobService.createVariableIfNotExist(trg.variableBlobId, DispatcherBlobStorage.KIND_MH);
        if (trg.variableBlobId==null) {
            throw new IllegalStateException("(trg.variableBlobId==null)");
        }

        // that's correct - targetVariable.filename
        trg.filename = targetVariable.filename;
        trg.uploadTs = new Timestamp(System.currentTimeMillis());
        trg.inited = true;
        trg.nullified = false;
        variableRepository.save(trg);

        // the cached payload is an ordinary VariableBlob now, so this reads from the variable store.
        // The anchor is resolved upstream and arrives on StoredVariable.
        if (sourceVariable.variableBlobId==null) {
            throw new IllegalStateException("01.176.125 CacheVariable #" + sourceVariable.id + " has no stored payload");
        }
        dataStorageVariable.accessData(sourceVariable.variableBlobId, (is)-> {
            try {
                dataStorageVariable.storeData(trg.variableBlobId, is, -1);
            } catch (IOException e) {
                throw new RuntimeException("176.120 error", e);
            }
        });
    }


}
