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

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;
import software.amazon.awssdk.auth.credentials.DefaultCredentialsProvider;
import software.amazon.awssdk.http.urlconnection.UrlConnectionHttpClient;
import software.amazon.awssdk.regions.Region;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.S3Configuration;

import java.net.URI;

/**
 * Builds the S3Client bean. Active only under the same profile triplet as the S3 storage service.
 *
 * Same shape as DiskBlobStorageService's profile-gating: a different storage implementation
 * is selected based on which profile combo is active. No connection is opened here -
 * the client is lazy until the first operation.
 *
 * @author Sergio Lissner
 */
@Configuration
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
@Slf4j
public class S3StorageConfig {

    private final S3StorageProperties props;

    @Bean(destroyMethod = "close")
    public S3Client s3Client() {
        log.info("Building S3Client: region={}, bucket={}, endpointOverride='{}', pathStyle={}",
                props.getRegion(), props.getBucket(), props.getEndpointOverride(), props.isPathStyleAccess());

        // plan 079, Phase 17: no key in MH's configuration - the AWS default credentials chain (the ECS task role on AWS;
        // the environment or the AWS profile elsewhere, MinIO / LocalStack included)
        var builder = S3Client.builder()
                .region(Region.of(props.getRegion()))
                .credentialsProvider(DefaultCredentialsProvider.create())
                .httpClient(UrlConnectionHttpClient.builder().build())
                .serviceConfiguration(S3Configuration.builder()
                        .pathStyleAccessEnabled(props.isPathStyleAccess())
                        .build());

        if (props.getEndpointOverride() != null && !props.getEndpointOverride().isBlank()) {
            builder.endpointOverride(URI.create(props.getEndpointOverride()));
        }

        return builder.build();
    }
}
