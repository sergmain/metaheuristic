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

import ai.metaheuristic.ai.dispatcher.repositories.GlobalVariableRepository;
import ai.metaheuristic.ai.dispatcher.repositories.VariableRepository;
import ai.metaheuristic.ai.exceptions.FunctionDataErrorException;
import ai.metaheuristic.ai.exceptions.VariableCommonException;
import ai.metaheuristic.commons.spi.DispatcherBlobStorage;
import ai.metaheuristic.commons.yaml.task.TaskParamsYaml;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.parallel.Execution;
import org.junit.jupiter.api.parallel.ExecutionMode;

import java.lang.reflect.Proxy;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Pure-JUnit tests for the parts of S3BlobStorageService that need no S3 client and no Spring context.
 *
 * Every collaborator is passed as null on purpose. That is the whole mechanism these tests rely on: a
 * method under test that reaches for the S3 client, a repository or GeneralBlobService will throw an NPE,
 * so "did not throw" is a real assertion about which collaborators the method touched, not a vacuous one.
 *
 * @author Sergio Lissner
 */
@Execution(ExecutionMode.CONCURRENT)
class S3BlobStorageServiceTest {

    private static S3BlobStorageService storageWithNoCollaborators() {
        return new S3BlobStorageService(null, null, null, null);
    }

    @Test
    void test_deleteVariableData_touchesNothing() {
        // Immutability (WORM): under S3 Object Lock a blob is undeletable, so deleteVariableData is specified
        // as a no-op. If it ever grows a real body - an S3 DeleteObject, a variableBlobRepository.deleteById,
        // a props.getBucket() - one of the nulls above turns this into an NPE and the test goes red. That is
        // the point: the contract "storage releases nothing" is enforced rather than merely commented.
        storageWithNoCollaborators().deleteVariableData(42L);
    }

    @Test
    void test_deleteVariableData_acceptsAnyIdIncludingNull() {
        // A no-op has nothing to validate, so it must not develop opinions about its argument either. Pinning
        // this stops a later "defensive" Objects.requireNonNull from turning a harmless cleanup sweep into a
        // failure - the caller loops over a batch and one bad id would abort the rest of it.
        final S3BlobStorageService storage = storageWithNoCollaborators();
        storage.deleteVariableData(null);
        storage.deleteVariableData(0L);
        storage.deleteVariableData(Long.MAX_VALUE);
    }

    @Test
    void test_init_capturesReferencesWithoutTouchingThem() {
        // @PostConstruct must stay inert - it wires four DataStorage instances and does nothing else. s3Client
        // and props are null here, so any preflight added to init() (a bucket existence check, a
        // props.getBucket() read, an S3 headBucket) turns this into an NPE. That inertness is not a detail:
        // it is what lets every other test in this class construct the service out of nulls at all.
        storageWithNoCollaborators().init();
    }

    @Test
    void test_storeVariableData_rejectsNonPositiveSizeBeforeReachingStorage() {
        // Ordering is what is under test, not the message. init() was never called, so dataStorageVariable is
        // still null - a guard moved even one line below it produces an NPE and assertThrows goes red.
        final S3BlobStorageService storage = storageWithNoCollaborators();
        for (long size : new long[]{0L, -1L, Long.MIN_VALUE}) {
            final IllegalStateException e = assertThrows(IllegalStateException.class,
                    () -> storage.storeVariableData(42L, null, size, DispatcherBlobStorage.KIND_MH), "size=" + size);
            assertTrue(e.getMessage().startsWith("174.245"), "size=" + size + ", message: " + e.getMessage());
            assertTrue(e.getMessage().contains("42"), "size=" + size + ", id missing from: " + e.getMessage());
        }
    }

    @Test
    void test_storeVariableData_positiveSizeIsNotRejected() {
        // Negative control for the test above. Without it a guard rewritten to throw unconditionally would
        // still satisfy the zero-length case; here a positive size must get past the guard and die on the
        // null collaborator instead, so the two tests together pin the guard as size-conditional.
        final S3BlobStorageService storage = storageWithNoCollaborators();
        assertThrows(NullPointerException.class, () -> storage.storeVariableData(42L, null, 1L, DispatcherBlobStorage.KIND_MH));
    }

    @Test
    void test_createAndStoreVariableData_rejectsNonPositiveSizeBeforeMintingABlobId() {
        // Stronger than the message check makes it look: generalBlobService is null, so this pins that NO blob
        // id is minted for a zero-length variable. Were the guard to move below createVariableIfNotExist, an
        // id would be allocated - and under WORM never reclaimed - before anyone noticed the payload was empty.
        final S3BlobStorageService storage = storageWithNoCollaborators();
        for (long size : new long[]{0L, -1L, Long.MIN_VALUE}) {
            final IllegalStateException e = assertThrows(IllegalStateException.class,
                    () -> storage.createAndStoreVariableData(null, size, DispatcherBlobStorage.KIND_MH), "size=" + size);
            assertTrue(e.getMessage().startsWith("174.176"), "size=" + size + ", message: " + e.getMessage());
        }
    }

    @Test
    void test_createAndStoreVariableData_positiveSizeIsNotRejected() {
        // Negative control, same reasoning as for storeVariableData.
        final S3BlobStorageService storage = storageWithNoCollaborators();
        assertThrows(NullPointerException.class, () -> storage.createAndStoreVariableData(null, 1L, DispatcherBlobStorage.KIND_MH));
    }
}
