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

package ai.metaheuristic.ai.dispatcher.account;

import ai.metaheuristic.ai.MhComplexTestConfig;
import ai.metaheuristic.ai.MhSharedItTest;
import ai.metaheuristic.ai.dispatcher.beans.Account;
import ai.metaheuristic.ai.dispatcher.repositories.AccountRepository;
import ai.metaheuristic.ai.sec.CustomUserDetails;
import ai.metaheuristic.ai.sec.LogAuditSink;
import ai.metaheuristic.ai.sec.ThreeAAuditService;
import ai.metaheuristic.api.EnumsApi;
import ai.metaheuristic.threea.spi.MhMechanismAuthentication;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.parallel.Execution;
import org.junit.jupiter.api.parallel.ExecutionMode;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.cache.test.autoconfigure.AutoConfigureCache;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.authentication.AbstractAuthenticationToken;
import org.springframework.security.core.userdetails.UsernameNotFoundException;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.ActiveProfiles;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Plan 079, Phase 10 - {@link ExternalAccountService}: one external account per (subject, company), created at the
 * first sign-in with no password, {@code MANAGED_BY} = its mechanism and {@code ACCOUNT_PROVISIONED}; later sign-ins
 * find it and record their provider and roles; its username fits MH_ACCOUNT.USERNAME; it never signs in with a
 * password; an Authentication that names its mechanism is audited with it.
 *
 * <p>Real Spring context, real H2 (UT harness V3), no doubles. Every test uses its own subjects and companies (the
 * 79_1NN_xxx range, which no seed uses) and removes its rows.
 *
 * @author Sergio Lissner
 * Date: 12/15/2026
 */
@SpringBootTest(classes = MhComplexTestConfig.class)
@ActiveProfiles({"dispatcher", "h2", "test", "mh-test-lm"})
@Execution(ExecutionMode.SAME_THREAD)
@AutoConfigureCache
public class ExternalAccountServiceTest extends MhSharedItTest {

    @Autowired private ExternalAccountService externalAccountService;
    @Autowired private AccountRepository accountRepository;
    @Autowired private AccountRevisionWriter accountRevisionWriter;
    @Autowired private CustomUserDetails customUserDetails;
    @Autowired private PasswordEncoder passwordEncoder;
    @Autowired private JdbcTemplate jdbcTemplate;

    private Logger auditLogger;
    private ListAppender<ILoggingEvent> audit;
    private final List<Long> created = new ArrayList<>();

    @BeforeEach
    public void attachAudit() {
        auditLogger = (Logger) LoggerFactory.getLogger(LogAuditSink.AUDIT_LOGGER);
        audit = new ListAppender<>();
        audit.start();
        auditLogger.addAppender(audit);
    }

    @AfterEach
    public void cleanUp() {
        auditLogger.detachAppender(audit);
        audit.stop();
        created.forEach(id -> {
            jdbcTemplate.update("delete from MH_ACCOUNT_REVISION where ACCOUNT_ID=?", id);
            accountRepository.deleteById(id);
        });
        created.clear();
    }

    @Test
    public void test_firstSignInCreatesTheExternalAccount() {
        final Account a = track(externalAccountService.findOrCreate("ann@079-ext-1.example", 79_101_001L, EnumsApi.RoleManager.sso, 7L, "ROLE_DATA"));

        assertNotNull(a.id);
        assertEquals(ExternalAccountService.externalUsername(EnumsApi.RoleManager.sso, 79_101_001L, "ann@079-ext-1.example"), a.username);
        assertNull(a.password, "PHASE #10: an external account has no password");
        assertEquals("sso", a.managedBy);
        assertEquals("ann@079-ext-1.example", a.extSubject);
        assertEquals(7L, a.extProviderId);
        assertEquals(79_101_001L, a.companyId);
        assertEquals("ROLE_DATA", a.roles);
        assertTrue(a.enabled && a.accountNonExpired && a.accountNonLocked && a.credentialsNonExpired);
        assertNotNull(a.headRevisionId, "PHASE #10: created with its first revision, as every account");

        final Map<String, Object> revision = jdbcTemplate.queryForMap(
                "select PUBLIC_NAME, MAIL_ADDRESS from MH_ACCOUNT_REVISION where ID=?", a.headRevisionId);
        assertEquals("ann@079-ext-1.example", revision.get("PUBLIC_NAME"), "PHASE #10: the subject is the public name");
        assertEquals("ann@079-ext-1.example", revision.get("MAIL_ADDRESS"), "PHASE #10: an SSO subject is an e-mail");

        final List<String> provisioned = lines("ACCOUNT_PROVISIONED", "ann@079-ext-1.example");
        assertEquals(1, provisioned.size(), () -> "PHASE #10: one ACCOUNT_PROVISIONED, got " + audit.list);
        assertTrue(provisioned.getFirst().contains(" mechanism=sso ") && provisioned.getFirst().contains(" company=79101001 ")
                && provisioned.getFirst().contains(" account=" + a.id + " "), provisioned.getFirst());
    }

    @Test
    public void test_nextSignInFindsTheSameAccountAndRecordsItsProviderAndRoles() {
        final Account first = track(externalAccountService.findOrCreate("ben@079-ext-2.example", 79_102_001L, EnumsApi.RoleManager.sso, 7L, "ROLE_DATA"));

        final Account second = externalAccountService.findOrCreate("ben@079-ext-2.example", 79_102_001L, EnumsApi.RoleManager.sso, 8L, "ROLE_DATA, ROLE_MANAGER");

        assertEquals(first.id, second.id, "PHASE #10: one account per (subject, company)");
        final Map<String, Object> row = jdbcTemplate.queryForMap("select EXT_PROVIDER_ID, ROLES from MH_ACCOUNT where ID=?", first.id);
        assertEquals(8L, ((Number) row.get("EXT_PROVIDER_ID")).longValue(), "PHASE #10: the provider of the last sign-in");
        assertEquals("ROLE_DATA, ROLE_MANAGER", row.get("ROLES"), "PHASE #10: the roles of the last sign-in");
        assertEquals(1, lines("ACCOUNT_PROVISIONED", "ben@079-ext-2.example").size(), "PHASE #10: provisioned once");
        assertEquals(first.id, externalAccountService.find("ben@079-ext-2.example", 79_102_001L).id);
    }

    @Test
    public void test_oneAccountInEachCompany() {
        final Account inOne = track(externalAccountService.findOrCreate("cid@079-ext-3.example", 79_103_001L, EnumsApi.RoleManager.sso, 7L, "ROLE_DATA"));
        final Account inTwo = track(externalAccountService.findOrCreate("cid@079-ext-3.example", 79_103_002L, EnumsApi.RoleManager.sso, 7L, "ROLE_ADMIN"));

        assertNotEquals(inOne.id, inTwo.id);
        assertNotEquals(inOne.username, inTwo.username);
        assertEquals(79_103_002L, inTwo.companyId);
        assertNull(externalAccountService.find("cid@079-ext-3.example", 79_103_003L));
    }

    @Test
    public void test_disabledAccountIsReturnedAsItIs() {
        final Account a = track(externalAccountService.findOrCreate("dee@079-ext-4.example", 79_104_001L, EnumsApi.RoleManager.sso, 7L, "ROLE_DATA"));
        accountRevisionWriter.updateEnabled(a.id, false);

        final Account again = externalAccountService.findOrCreate("dee@079-ext-4.example", 79_104_001L, EnumsApi.RoleManager.sso, 7L, "ROLE_DATA");

        assertEquals(a.id, again.id);
        assertFalse(again.enabled, "PHASE #10: disabling stays the revocation lever - refusing it is the caller's");
    }

    @Test
    public void test_usernameFitsWhateverTheSubject() {
        final String longSubject = "x".repeat(480) + "@079-ext-5.example";

        final String sso = ExternalAccountService.externalUsername(EnumsApi.RoleManager.sso, 9_999_999_999L, longSubject);
        final String iam = ExternalAccountService.externalUsername(EnumsApi.RoleManager.iam, 1L, "arn:aws:iam::123456789012:role/mh-processor");

        assertTrue(sso.length() <= 50, sso);
        assertTrue(sso.startsWith("sso-9999999999-"), sso);
        assertTrue(iam.startsWith("iam-1-"), iam);
        assertEquals(-1, sso.indexOf('='));
        assertEquals(sso, ExternalAccountService.externalUsername(EnumsApi.RoleManager.sso, 9_999_999_999L, longSubject), "stable");

        final Account a = track(externalAccountService.findOrCreate(longSubject, 79_105_001L, EnumsApi.RoleManager.sso, 7L, "ROLE_DATA"));
        assertEquals(longSubject, a.extSubject, "PHASE #10: the full subject is kept, up to 512");
        final Map<String, Object> revision = jdbcTemplate.queryForMap(
                "select PUBLIC_NAME, MAIL_ADDRESS from MH_ACCOUNT_REVISION where ID=?", a.headRevisionId);
        assertEquals("x".repeat(97) + "...", revision.get("PUBLIC_NAME"), "PHASE #10: shortened to PUBLIC_NAME's 100");
        assertNull(revision.get("MAIL_ADDRESS"), "PHASE #10: an address longer than MAIL_ADDRESS's 100 isn't stored there");
    }

    @Test
    public void test_onlySsoOrIamMintsExternalAccounts() {
        for (EnumsApi.RoleManager m : List.of(EnumsApi.RoleManager.admin, EnumsApi.RoleManager.commChannel, EnumsApi.RoleManager.commChannelAndAdmin)) {
            assertThrows(IllegalArgumentException.class,
                    () -> externalAccountService.findOrCreate("eve@079-ext-6.example", 79_106_001L, m, null, "ROLE_DATA"), m::name);
        }
        assertThrows(IllegalArgumentException.class,
                () -> externalAccountService.findOrCreate(" ", 79_106_001L, EnumsApi.RoleManager.sso, 7L, "ROLE_DATA"));
        assertNull(externalAccountService.find("eve@079-ext-6.example", 79_106_001L));
    }

    @Test
    public void test_externalAccountNeverSignsInWithAPassword() {
        final Account a = track(externalAccountService.findOrCreate("fay@079-ext-7.example", 79_107_001L, EnumsApi.RoleManager.sso, 7L, "ROLE_ADMIN"));
        accountRevisionWriter.updatePassword(a.id, passwordEncoder.encode("123"));

        assertThrows(UsernameNotFoundException.class, () -> customUserDetails.loadUserByUsername(a.username),
                "PHASE #10: an external account is no password account, even with a PASSWORD");
    }

    @Test
    public void test_authenticationThatNamesItsMechanismIsAuditedWithIt() {
        final class BearerLike extends AbstractAuthenticationToken implements MhMechanismAuthentication {
            BearerLike() {
                super(List.of());
            }
            @Override public Object getCredentials() { return ""; }
            @Override public Object getPrincipal() { return "gil@079-ext-8.example"; }
            @Override public String mechanism() { return "sso"; }
        }

        assertEquals("sso", ThreeAAuditService.mechanismOf(new BearerLike()));
    }

    private Account track(Account a) {
        created.add(a.id);
        return a;
    }

    private List<String> lines(String type, String subject) {
        final List<ILoggingEvent> events;
        synchronized (audit) {
            events = List.copyOf(audit.list);
        }
        return events.stream().map(ILoggingEvent::getFormattedMessage)
                .filter(m -> m.startsWith("type=" + type + " ") && m.contains(" subject=" + subject + " "))
                .toList();
    }
}
