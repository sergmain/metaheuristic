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
package ai.metaheuristic.aws.license;

import ai.metaheuristic.commons.spi.license.Entitlements;
import ai.metaheuristic.commons.spi.license.Feature;
import ai.metaheuristic.commons.spi.license.FeatureMatchUtils;
import ai.metaheuristic.commons.spi.license.LicenseState;
import org.jspecify.annotations.Nullable;

import java.time.Instant;
import java.util.Optional;
import java.util.Set;

/**
 * Immutable Entitlements snapshot for the AWS backend. Unlike the file backend's ClaimsEntitlements
 * (whose valid() is state==VALID), the AWS grace state GRACE MUST report valid()==true
 * while still surfacing a distinct state to the admin UI - so validity is carried as an explicit flag.
 *
 * has(f) is always false when valid() is false (Appendix F). Every field is set once at construction.
 *
 * @author Serge
 */
public final class AwsEntitlements implements Entitlements {

    private final LicenseState state;
    private final boolean valid;
    @Nullable private final Instant expiresAt;
    private final Set<String> grantedNames;

    private AwsEntitlements(LicenseState state, boolean valid, @Nullable Instant expiresAt, Set<String> grantedNames) {
        this.state = state;
        this.valid = valid;
        this.expiresAt = expiresAt;
        this.grantedNames = Set.copyOf(grantedNames);
    }

    public static AwsEntitlements valid(Set<String> grantedNames, @Nullable Instant expiresAt) {
        return new AwsEntitlements(LicenseState.VALID, true, expiresAt, grantedNames);
    }

    public static AwsEntitlements grace(Set<String> grantedNames, @Nullable Instant expiresAt) {
        return new AwsEntitlements(LicenseState.GRACE, true, expiresAt, grantedNames);
    }

    public static AwsEntitlements invalid(LicenseState state) {
        return new AwsEntitlements(state, false, null, Set.of());
    }

    @Override
    public boolean valid() {
        return valid;
    }

    @Override
    public boolean has(Feature f) {
        return valid && FeatureMatchUtils.matches(grantedNames, f);
    }

    @Override
    public Optional<Instant> expiresAt() {
        return Optional.ofNullable(expiresAt);
    }

    public LicenseState state() {
        return state;
    }

    public Set<String> grantedNames() {
        return grantedNames;
    }
}
