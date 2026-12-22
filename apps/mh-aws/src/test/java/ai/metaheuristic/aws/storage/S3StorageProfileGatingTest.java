/*
 * Metaheuristic, Copyright (C) 2017-2026, Innovation platforms, LLC
 */
package ai.metaheuristic.aws.storage;

import ai.metaheuristic.aws.license.AwsLicenseConfiguration;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.parallel.Execution;
import org.junit.jupiter.api.parallel.ExecutionMode;
import org.springframework.context.annotation.Profile;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Pins which profiles select the S3 blob storage backend.
 *
 * <p>Why an annotation is worth a test. The expression on these two classes is not a detail of
 * wiring - it decides whether a deployment can use S3 at all, and it decided for a while that S3
 * required the AWS licence backend. That coupling was invisible: nothing failed to compile, no test
 * went red, and the symptom was a bean that silently did not exist, which surfaces as a missing
 * DispatcherBlobStorage far from its cause. A term added to either expression by accident would
 * behave the same way, so the expression is asserted rather than trusted.
 *
 * <p>The two classes are asserted together on purpose. They are a pair - the client and the service
 * that uses it - and an expression changed on one but not the other produces a context that starts
 * and then fails on first use.
 *
 * <p>Error code prefix: {@code 02.} - none emitted here; this class throws nothing of its own.
 *
 * @author Sergio Lissner
 */
@Execution(ExecutionMode.CONCURRENT)
public class S3StorageProfileGatingTest {

    private static String profileExpression(Class<?> clazz) {
        final Profile profile = clazz.getAnnotation(Profile.class);
        assertNotNull(profile, clazz.getSimpleName() + " must carry @Profile");
        assertEquals(1, profile.value().length, clazz.getSimpleName() + " should declare one expression");
        return profile.value()[0];
    }

    @Test
    public void test_s3StorageConfig_isSelectedByStorageProfilesOnly() {
        assertEquals("dispatcher & external-storage & s3-storage", profileExpression(S3StorageConfig.class));
    }

    @Test
    public void test_s3BlobStorageService_isSelectedByStorageProfilesOnly() {
        assertEquals("dispatcher & external-storage & s3-storage", profileExpression(S3BlobStorageService.class));
    }

    /**
     * The regression this exists to prevent, stated as its own assertion so a failure names the
     * cause rather than a diff of two long strings.
     */
    @Test
    public void test_storageBackendDoesNotDependOnALicenceBackend() {
        for (Class<?> clazz : new Class<?>[]{S3StorageConfig.class, S3BlobStorageService.class}) {
            final String expression = profileExpression(clazz);
            for (String licenceBackend : new String[]{"aws-lm", "internal-lm", "mh-test-lm"}) {
                assertFalse(expression.contains(licenceBackend),
                        clazz.getSimpleName() + " must not name the licence backend '" + licenceBackend
                        + "': storage backend and licence authority are independent choices, and a customer "
                        + "with an offline signed licence may legitimately use S3-compatible storage. Actual: "
                        + expression);
            }
        }
    }

    /**
     * The other half of the same idea: the licence backend must not start depending on a storage
     * profile either. Nothing has ever tried to, which is why it is cheap to keep true.
     */
    @Test
    public void test_licenceBackendDoesNotDependOnAStorageBackend() {
        final String expression = profileExpression(AwsLicenseConfiguration.class);
        assertEquals("dispatcher & aws-lm", expression);
        assertFalse(expression.contains("storage"),
                "AwsLicenseConfiguration must not name a storage profile. Actual: " + expression);
    }
}
