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

package ai.metaheuristic.aws.threea;

import ai.metaheuristic.ai.dispatcher.beans.IamRoleMapping;
import ai.metaheuristic.ai.sec.SecConsts;
import ai.metaheuristic.threea.spi.MhAuditEvent;
import ai.metaheuristic.threea.spi.MhAuditEventType;
import lombok.extern.slf4j.Slf4j;
import org.jspecify.annotations.Nullable;

import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.TreeMap;
import java.util.function.Consumer;
import java.util.function.LongPredicate;
import java.util.function.Supplier;
import java.util.stream.Collectors;

/**
 * plan 079, item 20 - the first IAM role mapping. At the Dispatcher's start, every role of the bootstrap values
 * ({@link IamBootstrapProperties}) whose (role ARN, company) MH_IAM_ROLE_MAPPING doesn't have is inserted and recorded
 * as {@link MhAuditEventType#SSO_BOOTSTRAPPED} with the mechanism {@code iam}. A mapping already in the database is
 * never changed from the environment - the database is authoritative. A mapping deleted through the management API
 * comes back at the next start while the bootstrap values still name it: remove it from the values too. An invalid
 * role - no role ARN, a company MH doesn't have, a role the company can't be given - is an error line; nothing is
 * stored for it, the others are, and the Dispatcher starts.
 *
 * <p>Error code prefix: {@code 05.103.} (unique to this class).
 */
@Slf4j
public class IamBootstrap {

    public enum Outcome { CREATED, EXISTS, INVALID, FAILED }

    /** MH_IAM_ROLE_MAPPING as the bootstrap needs it. */
    public interface Store {
        List<IamRoleMapping> findByRoleArn(String roleArn);

        IamRoleMapping create(IamRoleMapping mapping);
    }

    // the column sizes of MH_IAM_ROLE_MAPPING
    static final int ROLE_ARN_LENGTH = 512;
    static final int ROLES_LENGTH = 250;

    private final Supplier<IamBootstrapProperties> properties;
    private final Store store;
    private final LongPredicate companyExists;
    private final Consumer<MhAuditEvent> audit;
    private final Clock clock;

    public IamBootstrap(Supplier<IamBootstrapProperties> properties, Store store, LongPredicate companyExists,
                        Consumer<MhAuditEvent> audit, Clock clock) {
        this.properties = properties;
        this.store = store;
        this.companyExists = companyExists;
        this.audit = audit;
        this.clock = clock;
    }

    /** The bean's initialization - once, at the Dispatcher's start. */
    public void run() {
        runWith(properties.get());
    }

    /** Every role of the bootstrap values, in the order of their names - 2026-12-17: named entries, see {@link IamBootstrapProperties}. */
    public Map<String, Outcome> runWith(IamBootstrapProperties values) {
        final Map<String, Outcome> outcomes = new LinkedHashMap<>();
        new TreeMap<>(values.roles() == null ? Map.<String, IamBootstrapProperties.Role>of() : values.roles())
                .forEach((name, role) -> outcomes.put(name, bootstrap(name, role)));
        return outcomes;
    }

    Outcome bootstrap(String name, IamBootstrapProperties.@Nullable Role spec) {
        try {
            if (spec == null) {
                throw new IllegalArgumentException("no values");
            }
            final IamRoleMapping mapping = mappingOf(spec.arn(), companyOf(spec.company()), spec.roles(), companyExists);
            final List<String> refused = SecConsts.refusedMappableRoles(mapping.companyId, mapping.roles);
            check(refused.isEmpty(), "roles: " + refusedRolesMessage(mapping.companyId, refused));

            final IamRoleMapping existing = store.findByRoleArn(mapping.roleArn).stream()
                    .filter(m -> Objects.equals(m.companyId, mapping.companyId)).findFirst().orElse(null);
            if (existing != null) {
                if (!Objects.equals(existing.roles, mapping.roles)) {
                    log.warn("05.103.030 IAM role mapping #{} ({} -> company {}) in the database has the roles '{}', the bootstrap's roles.{} '{}' - the database is kept",
                            existing.id, existing.roleArn, existing.companyId, existing.roles, name, mapping.roles);
                }
                log.info("05.103.040 IAM role {} -> company {} is in the database as #{} - left as it is", mapping.roleArn, mapping.companyId, existing.id);
                return Outcome.EXISTS;
            }
            mapping.createdOn = clock.millis();
            final IamRoleMapping created = store.create(mapping);
            audit.accept(new MhAuditEvent(MhAuditEventType.SSO_BOOTSTRAPPED, Instant.now(clock), IamAuthenticationMechanism.CODE, created.roleArn,
                    created.companyId, null, Map.of("key", name, "mapping", String.valueOf(created.id), "roles", created.roles)));
            log.info("05.103.050 IAM role {} bootstrapped as #{}: company {}, roles {}", created.roleArn, created.id, created.companyId, created.roles);
            return Outcome.CREATED;
        }
        catch (IllegalArgumentException e) {
            log.error("05.103.010 the bootstrap's IAM role roles.{} isn't valid, nothing is stored for it: {}", name, e.getMessage());
            return Outcome.INVALID;
        }
        catch (RuntimeException e) {
            log.error("05.103.020 the bootstrap's IAM role roles.{} couldn't be stored: {}", name, e.toString());
            return Outcome.FAILED;
        }
    }

    /**
     * A mapping from given values - the role ARN in MH's form, a company MH has, the roles normalized - the checks the
     * bootstrap and the management API share; whether the company may be given the roles is checked by the caller.
     */
    static IamRoleMapping mappingOf(@Nullable String roleArn, @Nullable Long companyUniqueId, @Nullable String roles, LongPredicate companyExists) {
        final String given = required(roleArn, "arn", ROLE_ARN_LENGTH);
        final String normalized = IamArns.normalizedRole(given);
        check(normalized != null, "'" + given + "' isn't an IAM role ARN (arn:aws:iam::<account>:role/<name>)");
        check(companyUniqueId != null && companyUniqueId > 0 && companyExists.test(companyUniqueId),
                "company " + companyUniqueId + " isn't a company of MH - companies are created in MH only");
        final IamRoleMapping mapping = new IamRoleMapping();
        mapping.roleArn = Objects.requireNonNull(normalized);
        mapping.companyId = Objects.requireNonNull(companyUniqueId);
        mapping.roles = rolesOf(roles);
        return mapping;
    }

    private static Long companyOf(@Nullable String company) {
        try {
            return Long.parseLong(required(company, "company", 19));
        }
        catch (NumberFormatException e) {
            throw new IllegalArgumentException("company '" + company + "' isn't a company's UNIQUE_ID");
        }
    }

    static String rolesOf(@Nullable String roles) {
        final String normalized = Arrays.stream(required(roles, "roles", ROLES_LENGTH).split(","))
                .map(String::strip)
                .filter(r -> !r.isEmpty())
                .collect(Collectors.joining(", "));
        check(!normalized.isEmpty(), "roles names no role");
        return normalized;
    }

    static String refusedRolesMessage(long companyUniqueId, List<String> refused) {
        return "not a role of company " + companyUniqueId + ": " + String.join(", ", refused)
               + "; allowed: " + String.join(", ", SecConsts.mappableRoles(companyUniqueId));
    }

    static String required(@Nullable String value, String name, int maxLength) {
        check(value != null && !value.isBlank(), "no " + name);
        final String stripped = Objects.requireNonNull(value).strip();
        check(stripped.length() <= maxLength, name + " is longer than " + maxLength);
        return stripped;
    }

    static void check(boolean condition, String message) {
        if (!condition) {
            throw new IllegalArgumentException(message);
        }
    }
}
