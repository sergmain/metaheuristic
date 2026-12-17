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
import ai.metaheuristic.threea.spi.MhAuditEvent;
import ai.metaheuristic.threea.spi.MhAuditEventType;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.parallel.Execution;
import org.junit.jupiter.api.parallel.ExecutionMode;
import org.springframework.boot.context.properties.bind.BindException;
import org.springframework.core.env.StandardEnvironment;
import org.springframework.core.env.SystemEnvironmentPropertySource;
import org.springframework.mock.env.MockEnvironment;

import java.time.Clock;
import java.time.ZoneOffset;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicLong;

import static org.junit.jupiter.api.Assertions.*;

/**
 * plan 079, Phase 20 - the bootstrap of {@code mh.3a.bootstrap.iam.roles[i]}: the Processors' role and the break-glass
 * admin role are inserted and audited; a mapping already there is left as it is; an invalid role is refused alone; the
 * values bind from properties as text.
 *
 * @author Sergio Lissner
 * Date: 12/15/2026
 */
@Execution(ExecutionMode.CONCURRENT)
public class IamBootstrapTest {

    static final String ADMIN_ROLE = "arn:aws:iam::079000000020:role/mh-admin";

    /** MH_IAM_ROLE_MAPPING in memory. */
    static final class Rows implements IamBootstrap.Store {
        final List<IamRoleMapping> rows = new CopyOnWriteArrayList<>();
        final AtomicLong ids = new AtomicLong();
        volatile String failFor = "";

        @Override
        public List<IamRoleMapping> findByRoleArn(String roleArn) {
            return rows.stream().filter(m -> m.roleArn.equals(roleArn)).toList();
        }

        @Override
        public IamRoleMapping create(IamRoleMapping mapping) {
            if (mapping.roleArn.equals(failFor)) {
                throw new IllegalStateException("the database is gone");
            }
            mapping.id = ids.incrementAndGet();
            rows.add(mapping);
            return mapping;
        }
    }

    private final Rows rows = new Rows();
    private final List<MhAuditEvent> audit = new CopyOnWriteArrayList<>();
    private final IamBootstrap bootstrap = new IamBootstrap(() -> new IamBootstrapProperties(Map.of()), rows,
            id -> id == 1L || id == 2L, audit::add, Clock.fixed(IamTestSigning.T0, ZoneOffset.UTC));

    @Test
    public void test_theProcessorsAndTheAdminRoleAreBootstrapped() {
        final List<IamBootstrap.Outcome> outcomes = List.copyOf(bootstrap.runWith(values(
                new IamBootstrapProperties.Role(IamTestSigning.PROCESSOR_ROLE, "1", "ROLE_SERVER_REST_ACCESS,ROLE_ASSET_REST_ACCESS"),
                new IamBootstrapProperties.Role(ADMIN_ROLE, "1", " ROLE_MAIN_ADMIN "))).values());

        assertEquals(List.of(IamBootstrap.Outcome.CREATED, IamBootstrap.Outcome.CREATED), outcomes);
        assertEquals(2, rows.rows.size());
        assertEquals("ROLE_SERVER_REST_ACCESS, ROLE_ASSET_REST_ACCESS", rows.rows.getFirst().roles);
        assertEquals(1L, rows.rows.getFirst().companyId);
        assertEquals(IamTestSigning.T0.toEpochMilli(), rows.rows.getFirst().createdOn);
        assertEquals("ROLE_MAIN_ADMIN", rows.rows.getLast().roles, "PHASE #20: the break-glass path with no password");

        assertEquals(2, audit.size());
        final MhAuditEvent first = audit.getFirst();
        assertEquals(MhAuditEventType.SSO_BOOTSTRAPPED, first.type());
        assertEquals("iam", first.mechanism());
        assertEquals(IamTestSigning.PROCESSOR_ROLE, first.subject());
        assertEquals(1L, first.companyUniqueId());
    }

    @Test
    public void test_aMappingAlreadyThereIsLeftAsItIs() {
        final IamBootstrapProperties values = values(
                new IamBootstrapProperties.Role(IamTestSigning.PROCESSOR_ROLE, "1", "ROLE_SERVER_REST_ACCESS"));
        bootstrap.runWith(values);
        rows.rows.getFirst().roles = "ROLE_SERVER_REST_ACCESS, ROLE_ASSET_REST_ACCESS";

        assertEquals(List.of(IamBootstrap.Outcome.EXISTS), List.copyOf(bootstrap.runWith(values).values()));
        assertEquals(1, rows.rows.size());
        assertEquals("ROLE_SERVER_REST_ACCESS, ROLE_ASSET_REST_ACCESS", rows.rows.getFirst().roles, "the database is authoritative");
        assertEquals(1, audit.size());
    }

    @Test
    public void test_aRolePathIsDropped() {
        bootstrap.runWith(values(
                new IamBootstrapProperties.Role("arn:aws:iam::079000000020:role/service/mh-processor", "1", "ROLE_SERVER_REST_ACCESS")));

        assertEquals(IamTestSigning.PROCESSOR_ROLE, rows.rows.getFirst().roleArn, "PHASE #20: STS names a role session without its path");
    }

    @Test
    public void test_anInvalidRoleIsRefusedAlone() {
        final List<IamBootstrap.Outcome> outcomes = List.copyOf(bootstrap.runWith(values(
                new IamBootstrapProperties.Role(null, "1", "ROLE_SERVER_REST_ACCESS"),
                new IamBootstrapProperties.Role("arn:aws:iam::079000000020:user/bob", "1", "ROLE_SERVER_REST_ACCESS"),
                new IamBootstrapProperties.Role(ADMIN_ROLE, "9", "ROLE_MAIN_ADMIN"),
                new IamBootstrapProperties.Role(ADMIN_ROLE, "one", "ROLE_MAIN_ADMIN"),
                new IamBootstrapProperties.Role(ADMIN_ROLE, "2", "ROLE_MAIN_ADMIN"),
                new IamBootstrapProperties.Role(ADMIN_ROLE, "2", " , "),
                null,
                new IamBootstrapProperties.Role(IamTestSigning.PROCESSOR_ROLE, "1", "ROLE_SERVER_REST_ACCESS"))).values());

        assertEquals(List.of(IamBootstrap.Outcome.INVALID, IamBootstrap.Outcome.INVALID, IamBootstrap.Outcome.INVALID,
                IamBootstrap.Outcome.INVALID, IamBootstrap.Outcome.INVALID, IamBootstrap.Outcome.INVALID, IamBootstrap.Outcome.INVALID,
                IamBootstrap.Outcome.CREATED), outcomes,
                "no ARN, a user, an unknown company, no number, ROLE_MAIN_ADMIN outside company 1, no role, no values - then a valid one");
        assertEquals(List.of(IamTestSigning.PROCESSOR_ROLE), rows.rows.stream().map(m -> m.roleArn).toList());
    }

    @Test
    public void test_aStoreFailureIsOneRoleOnly() {
        rows.failFor = ADMIN_ROLE;

        assertEquals(List.of(IamBootstrap.Outcome.FAILED, IamBootstrap.Outcome.CREATED), List.copyOf(bootstrap.runWith(values(
                new IamBootstrapProperties.Role(ADMIN_ROLE, "1", "ROLE_MAIN_ADMIN"),
                new IamBootstrapProperties.Role(IamTestSigning.PROCESSOR_ROLE, "1", "ROLE_SERVER_REST_ACCESS"))).values()));
    }

    /**
     * plan 079, 2026-12-17 - the roles are named entries: template 13 sets the admin role alone (no Processors' role)
     * as MH_3A_BOOTSTRAP_IAM_ROLES_ADMIN_*. A list with a gap, or an entry under a name, stopped the binding and with it
     * the Dispatcher's start (the template 13 redeploy of 2026-12-17 rolled back on roles[1] without roles[0]).
     */
    @Test
    public void test_theAdminRoleAloneIsANamedEntry() {
        final StandardEnvironment env = new StandardEnvironment();
        env.getPropertySources().addFirst(new SystemEnvironmentPropertySource("test-systemEnvironment", Map.of(
                "MH_3A_BOOTSTRAP_IAM_ROLES_ADMIN_ARN", ADMIN_ROLE,
                "MH_3A_BOOTSTRAP_IAM_ROLES_ADMIN_COMPANY", "1",
                "MH_3A_BOOTSTRAP_IAM_ROLES_ADMIN_ROLES", "ROLE_MAIN_ADMIN")));

        assertEquals(Map.of("admin", IamBootstrap.Outcome.CREATED), bootstrap.runWith(IamBootstrapProperties.bind(env)),
                "a role under a name is bootstrapped (CT Green-1 pinned that it was dropped without a word)");
        assertEquals(List.of(ADMIN_ROLE + "|1|ROLE_MAIN_ADMIN"), rows.rows.stream().map(m -> m.roleArn + "|" + m.companyId + "|" + m.roles).toList());
    }

    /** 2026-12-17: the roles under the names "0", "1", ... - the names the entries of a JSON array of roles bind to. */
    private static IamBootstrapProperties values(IamBootstrapProperties.@Nullable Role... roles) {
        final Map<String, IamBootstrapProperties.Role> named = new LinkedHashMap<>();
        for (int i = 0; i < roles.length; i++) {
            named.put(String.valueOf(i), roles[i]);
        }
        return new IamBootstrapProperties(named);
    }

    @Test
    public void test_noValuesNothingHappens() {
        assertEquals(Map.of(), bootstrap.runWith(new IamBootstrapProperties(null)));
        bootstrap.run();
        assertTrue(rows.rows.isEmpty());
        assertTrue(audit.isEmpty());
    }

    @Test
    public void test_theValuesBindFromProperties() {
        final MockEnvironment environment = new MockEnvironment()
                .withProperty("mh.3a.bootstrap.iam.roles[0].arn", IamTestSigning.PROCESSOR_ROLE)
                .withProperty("mh.3a.bootstrap.iam.roles[0].company", "1")
                .withProperty("mh.3a.bootstrap.iam.roles[0].roles", "ROLE_SERVER_REST_ACCESS, ROLE_ASSET_REST_ACCESS")
                .withProperty("mh.3a.bootstrap.iam.roles[1].arn", ADMIN_ROLE)
                .withProperty("mh.3a.bootstrap.iam.roles[1].company", "x")
                .withProperty("mh.3a.bootstrap.iam.roles[1].roles", "ROLE_MAIN_ADMIN");

        final IamBootstrapProperties values = IamBootstrapProperties.bind(environment);

        assertEquals(Map.of(
                "0", new IamBootstrapProperties.Role(IamTestSigning.PROCESSOR_ROLE, "1", "ROLE_SERVER_REST_ACCESS, ROLE_ASSET_REST_ACCESS"),
                "1", new IamBootstrapProperties.Role(ADMIN_ROLE, "x", "ROLE_MAIN_ADMIN")), values.roles(),
                "a value of the wrong kind never stops the binding; 2026-12-17: an index binds as the entry's name");
        assertEquals(new IamBootstrapProperties(Map.of()), IamBootstrapProperties.bind(new MockEnvironment()));
    }
}
