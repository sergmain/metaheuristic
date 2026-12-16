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

import lombok.Getter;
import lombok.Setter;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Binding for properties in application-s3-storage.properties.
 *
 * MVP - fake values are fine, no real S3 connection happens in this iteration.
 *
 * @author Sergio Lissner
 */
@Getter
@Setter
@ConfigurationProperties(prefix = "mh.aws.s3")
public class S3StorageProperties {

    /**
     * Single bucket holds all blobs. Per-kind separation is via the top-level prefix
     * (variables/, global-variables/, functions/, cache-variables/).
     */
    private String bucket = "mh-fake-bucket";

    /** AWS region, e.g. "us-east-1". */
    private String region = "us-east-1";

    /** Static creds for MVP. In real deployment switch to DefaultCredentialsProvider chain. */
    // plan 079, Phase 17: switched - the credentials come from the AWS default credentials chain, never from here

    /**
     * Optional endpoint override - lets the same code talk to MinIO/LocalStack in dev
     * without changing the client. Empty means "use real AWS endpoint for the region".
     */
    private String endpointOverride = "";

    /**
     * Path-style addressing (bucket in URL path) vs virtual-hosted (bucket in subdomain).
     * Path-style works with MinIO/LocalStack out of the box; AWS S3 supports both.
     */
    private boolean pathStyleAccess = true;
}
