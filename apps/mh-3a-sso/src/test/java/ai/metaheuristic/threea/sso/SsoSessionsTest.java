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

package ai.metaheuristic.threea.sso;

import ai.metaheuristic.ai.dispatcher.beans.Account;
import ai.metaheuristic.ai.dispatcher.beans.SsoGroupMapping;
import ai.metaheuristic.threea.spi.MhAuditEvent;
import ai.metaheuristic.threea.spi.MhAuditEventType;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.parallel.Execution;
import org.junit.jupiter.api.parallel.ExecutionMode;

import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Plan 079, Phase 10 - {@link SsoSessions}: one mapped group gives a session token naming its company and mapping;
 * several give a choice, each choice its own account in its own company; none is refused and audited with the
 * unmapped values; a disabled account, a foreign choice, a gone mapping and a bad selection token are refused.
 *
 * <p>The rows are in-memory ({@link TestDispatcherData}), the tokens real.
 *
 * @author Sergio Lissner
 * Date: 12/15/2026
 */
@Execution(ExecutionMode.CONCURRENT)
public class SsoSessionsTest {

    private static final TestIdp IDP = new TestIdp("https://idp-sessions.079.test");

    private static final class Fixture {
        final TestDispatcherData data = new TestDispatcherData();
        final BearerTokenService tokens = new BearerTokenService(new TestDispatcherData.MovableClock());
        final SsoSessions sessions = data.sessions(tokens);

        Fixture() {
            data.provider(1, IDP, "079.test");
            data.provider(2, new TestIdp("https://idp-other.079.test"), "079.test");
        }

        BearerTokenService.Session session(SsoSessions.Outcome outcome) {
            final SsoSessions.Token token = assertInstanceOf(SsoSessions.Token.class, outcome);
            final BearerTokenService.Session s = tokens.readSession(token.token());
            assertNotNull(s);
            return s;
        }
    }

    @Test
    public void test_oneMappedGroupGivesASessionOfItsCompany() {
        final Fixture f = new Fixture();
        final SsoGroupMapping data = f.data.mapping(1, "mh-data", 2, "ROLE_DATA");
        f.data.mapping(1, "mh-admins", 1, "ROLE_MAIN_OPERATOR");

        final BearerTokenService.Session s = f.session(f.sessions.signedIn("ann@079.test", 1, Set.of("mh-data", "unrelated")));

        final Account account = f.data.accounts.get(s.accountId());
        assertEquals(2L, s.companyUniqueId());
        assertEquals(data.id, s.mappingId());
        assertEquals("ann@079.test", account.extSubject);
        assertEquals(2L, account.companyId, "PHASE #10: the account is in the group's company");
        assertEquals(1L, account.extProviderId);
        assertTrue(f.data.audit.isEmpty(), () -> "nothing refused: " + f.data.audit);
    }

    @Test
    public void test_severalMappedGroupsGiveAChoiceAndEachChoiceItsOwnAccount() {
        final Fixture f = new Fixture();
        final SsoGroupMapping inOne = f.data.mapping(1, "mh-operators", 1, "ROLE_MAIN_OPERATOR");
        final SsoGroupMapping inTwo = f.data.mapping(1, "mh-admins-2", 2, "ROLE_ADMIN");

        final SsoSessions.Choose choose = assertInstanceOf(SsoSessions.Choose.class,
                f.sessions.signedIn("bob@079.test", 1, Set.of("mh-operators", "mh-admins-2")));

        final BearerTokenService.Selection selection = f.tokens.readSelection(choose.selectionToken());
        assertNotNull(selection);
        assertEquals(List.of(inOne.id, inTwo.id), selection.mappingIds());
        assertTrue(f.data.accounts.isEmpty(), "PHASE #10: no account before the choice");

        final BearerTokenService.Session first = f.session(f.sessions.select(choose.selectionToken(), inOne.id));
        final BearerTokenService.Session second = f.session(f.sessions.select(choose.selectionToken(), inTwo.id));

        assertEquals(1L, first.companyUniqueId());
        assertEquals(2L, second.companyUniqueId());
        assertNotEquals(first.accountId(), second.accountId(), "PHASE #10: one account per (person, company)");
        assertEquals(inTwo.id, second.mappingId(), "PHASE #10: signed in AS the chosen group, not a union");
    }

    @Test
    public void test_noMappedGroupIsRefusedAndAuditedWithTheUnmappedValues() {
        final Fixture f = new Fixture();
        f.data.mapping(1, "mh-data", 2, "ROLE_DATA");
        f.data.mapping(2, "grp-b", 2, "ROLE_DATA");

        final SsoSessions.Outcome outcome = f.sessions.signedIn("cid@079.test", 1, Set.of("grp-b", "grp-a"));

        assertEquals(new SsoSessions.Refused(SsoSessions.NO_MAPPED_GROUP), outcome, "PHASE #10: a mapping of another provider doesn't count");
        final List<MhAuditEvent> denied = f.data.audit(MhAuditEventType.ACCESS_DENIED);
        assertEquals(1, denied.size());
        assertEquals("cid@079.test", denied.getFirst().subject());
        assertEquals("sso", denied.getFirst().mechanism());
        assertEquals("grp-a,grp-b", denied.getFirst().details().get("groups"), "PHASE #10: the values the admin can map");
        assertEquals("1", denied.getFirst().details().get("provider"));
        assertTrue(f.data.accounts.isEmpty());
    }

    @Test
    public void test_noGroupAtAllIsRefused() {
        final Fixture f = new Fixture();
        f.data.mapping(1, "mh-data", 2, "ROLE_DATA");

        assertEquals(new SsoSessions.Refused(SsoSessions.NO_MAPPED_GROUP), f.sessions.signedIn("dee@079.test", 1, Set.of()));
        assertEquals("", f.data.audit(MhAuditEventType.ACCESS_DENIED).getFirst().details().get("groups"));
    }

    @Test
    public void test_disabledAccountIsRefused() {
        final Fixture f = new Fixture();
        f.data.mapping(1, "mh-data", 2, "ROLE_DATA");
        final BearerTokenService.Session s = f.session(f.sessions.signedIn("eve@079.test", 1, Set.of("mh-data")));
        f.data.accounts.get(s.accountId()).enabled = false;

        assertEquals(new SsoSessions.Refused(SsoSessions.ACCOUNT_DISABLED), f.sessions.signedIn("eve@079.test", 1, Set.of("mh-data")),
                "PHASE #10: disabling the account stays the revocation lever");
        assertEquals(s.accountId(), f.data.audit(MhAuditEventType.ACCESS_DENIED).getFirst().accountId());
    }

    @Test
    public void test_selectionRefusals() {
        final Fixture f = new Fixture();
        final SsoGroupMapping a = f.data.mapping(1, "g-a", 1, "ROLE_MAIN_OPERATOR");
        final SsoGroupMapping b = f.data.mapping(1, "g-b", 2, "ROLE_ADMIN");
        final SsoGroupMapping notOffered = f.data.mapping(1, "g-c", 2, "ROLE_DATA");
        final String token = ((SsoSessions.Choose) f.sessions.signedIn("fay@079.test", 1, Set.of("g-a", "g-b"))).selectionToken();

        assertEquals(new SsoSessions.Refused(SsoSessions.INVALID_SELECTION_TOKEN), f.sessions.select("garbage", a.id));
        assertEquals(new SsoSessions.Refused(SsoSessions.INVALID_SELECTION_TOKEN), f.sessions.select(null, a.id));
        assertEquals(new SsoSessions.Refused(SsoSessions.NOT_A_CHOICE), f.sessions.select(token, notOffered.id),
                "PHASE #10: only the offered groups");

        f.data.mappings.remove(b.id);
        assertEquals(new SsoSessions.Refused(SsoSessions.MAPPING_GONE), f.sessions.select(token, b.id), "PHASE #10: a mapping deleted meanwhile");

        f.data.providers.get(1L).enabled = false;
        assertEquals(new SsoSessions.Refused(SsoSessions.MAPPING_GONE), f.sessions.select(token, a.id), "PHASE #10: a provider disabled meanwhile");

        assertEquals(2, f.data.audit(MhAuditEventType.AUTH_FAILURE).size());
        assertEquals(3, f.data.audit(MhAuditEventType.ACCESS_DENIED).size());
        assertTrue(f.data.accounts.isEmpty());
    }

    @Test
    public void test_cappedDetail() {
        assertEquals("x".repeat(1000) + "...", SsoSessions.capped("x".repeat(1500)));
        assertEquals("short", SsoSessions.capped("short"));
    }
}
