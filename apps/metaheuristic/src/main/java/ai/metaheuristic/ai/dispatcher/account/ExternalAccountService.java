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

import ai.metaheuristic.ai.Consts;
import ai.metaheuristic.ai.dispatcher.beans.Account;
import ai.metaheuristic.ai.dispatcher.repositories.AccountRepository;
import ai.metaheuristic.ai.sec.SecConsts;
import ai.metaheuristic.ai.sec.ThreeAAuditService;
import ai.metaheuristic.api.EnumsApi;
import ai.metaheuristic.threea.spi.MhAuditEvent;
import ai.metaheuristic.threea.spi.MhAuditEventType;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Instant;
import java.util.HexFormat;
import java.util.Map;
import java.util.Objects;

/**
 * plan 079, item 16: external accounts - ordinary MH_ACCOUNT rows whose authentication and authorization are external
 * (SSO, IAM). One per (subject, company): the subject is the NameID of an SSO sign-in or the role ARN of an IAM one;
 * the account is created at the subject's first sign-in into that company. It has no password, {@code MANAGED_BY} names
 * its mechanism, and disabling it stays the revocation lever. Its roles in the security context come from the
 * mechanism (the SSO group's mapping, the IAM role's); the row's ROLES only records the last sign-in's.
 *
 * <p>Lives in {@code srv} with the Account tables it writes - the {@code sso} module and, in Stage D, the {@code iam}
 * one both use it.
 *
 * <p>Error code prefix: {@code 01.795.} (unique to this class).
 */
@Service
@Profile("dispatcher")
@RequiredArgsConstructor(onConstructor_={@Autowired})
public class ExternalAccountService {

    /** The hex digits of the subject's SHA-256 in a generated username - 128 bits. */
    static final int SUBJECT_HASH_HEX_LENGTH = 32;

    /** MH_ACCOUNT_REVISION.PUBLIC_NAME and MAIL_ADDRESS are varchar(100); the full subject is EXT_SUBJECT's (512). */
    static final int REVISION_TEXT_LENGTH = 100;

    private final AccountRepository accountRepository;
    private final AccountRevisionWriter accountRevisionWriter;
    private final ThreeAAuditService threeAAuditService;

    @Transactional(readOnly = true)
    public @Nullable Account find(String subject, Long companyUniqueId) {
        return accountRepository.findByExtSubjectAndCompanyId(subject, companyUniqueId);
    }

    /**
     * The external account of the subject in the company, created when it doesn't exist yet
     * ({@link MhAuditEventType#ACCOUNT_PROVISIONED}). An existing account records the provider and the roles of this
     * sign-in. A disabled or deleted account is returned as it is - refusing it is the caller's.
     *
     * <p>Two first sign-ins of one subject into one company at the same moment: the second insert breaks the unique
     * key (EXT_SUBJECT, COMPANY_ID) and its transaction rolls back with a {@code DataIntegrityViolationException};
     * the caller then {@link #find}s the account the first one created.
     *
     * @param mechanism {@code sso} or {@code iam}
     * @param providerId MH_SSO_PROVIDER.ID of an SSO sign-in, {@code null} for IAM
     * @param roles the roles this sign-in carries, as MH_ACCOUNT.ROLES holds them
     */
    @Transactional
    public Account findOrCreate(String subject, Long companyUniqueId, EnumsApi.RoleManager mechanism, @Nullable Long providerId, String roles) {
        if (mechanism != EnumsApi.RoleManager.sso && mechanism != EnumsApi.RoleManager.iam) {
            throw new IllegalArgumentException("01.795.010 an external account is minted by sso or iam, not by '" + mechanism + "'");
        }
        if (subject.isBlank()) {
            throw new IllegalArgumentException("01.795.020 the subject of an external account can't be blank");
        }
        final Account existing = accountRepository.findByExtSubjectAndCompanyId(subject, companyUniqueId);
        if (existing != null) {
            if (!mechanism.name().equals(existing.managedBy)) {
                throw new IllegalStateException("01.795.030 the external account #" + existing.id + " of company " + companyUniqueId
                        + " is managed by '" + existing.managedBy + "', not by '" + mechanism + "'");
            }
            if (existing.deleted || (Objects.equals(existing.extProviderId, providerId) && Objects.equals(existing.roles, roles))) {
                return existing;
            }
            existing.extProviderId = providerId;
            existing.roles = roles;
            return accountRepository.save(existing);
        }

        final Account draft = new Account();
        draft.username = externalUsername(mechanism, companyUniqueId, subject);
        draft.password = null;
        draft.companyId = companyUniqueId;
        draft.roles = roles;
        draft.managedBy = mechanism.name();
        draft.extSubject = subject;
        draft.extProviderId = providerId;
        draft.accountNonExpired = true;
        draft.accountNonLocked = true;
        draft.credentialsNonExpired = true;
        draft.enabled = true;
        draft.createdOn = System.currentTimeMillis();
        final Account created = accountRevisionWriter.create(draft, new AccountRevisionWriter.ProfilePayload(
                publicNameOf(subject),
                mechanism == EnumsApi.RoleManager.sso && subject.length() <= REVISION_TEXT_LENGTH ? subject : null,
                null, null, null, false, null));
        threeAAuditService.record(new MhAuditEvent(MhAuditEventType.ACCOUNT_PROVISIONED, Instant.now(), mechanism.name(), subject,
                companyUniqueId, created.id, Map.of("username", created.username, "roles", roles)));
        return created;
    }

    /**
     * The principal of a request an external mechanism authenticated: a copy of the account row - never the cached
     * entity - holding the roles of the mapping the subject signed in through (an SSO group's, an IAM role's), under the
     * rule a password account follows too: {@code ROLE_SERVER_REST_ACCESS} only in the management company.
     */
    public static Account principalOf(Account row, String roles) {
        final Account p = new Account();
        p.id = row.id;
        p.version = row.version;
        p.companyId = row.companyId;
        p.username = row.username;
        p.password = null;
        p.accountNonExpired = row.accountNonExpired;
        p.accountNonLocked = row.accountNonLocked;
        p.credentialsNonExpired = row.credentialsNonExpired;
        p.enabled = row.enabled;
        p.createdOn = row.createdOn;
        p.roles = roles;
        p.managedBy = row.managedBy;
        p.extSubject = row.extSubject;
        p.extProviderId = row.extProviderId;
        p.deleted = row.deleted;
        p.headRevisionId = row.headRevisionId;
        if (!Consts.MANAGEMENT_COMPANY_ID.equals(p.companyId) && p.accountRoles.hasRole(SecConsts.ROLE_SERVER_REST_ACCESS)) {
            p.accountRoles.removeRole(SecConsts.ROLE_SERVER_REST_ACCESS);
        }
        return p;
    }

    /** The subject as the account's public name - shortened to fit PUBLIC_NAME, the full subject being EXT_SUBJECT's. */
    static String publicNameOf(String subject) {
        return subject.length() <= REVISION_TEXT_LENGTH ? subject : subject.substring(0, REVISION_TEXT_LENGTH - 3) + "...";
    }

    /**
     * The USERNAME of an external account: {@code <mechanism>-<company>-<32 hex of SHA-256(subject)>} - at most 47
     * characters for a company UNIQUE_ID of 10 digits, so it fits MH_ACCOUNT.USERNAME (50) whatever the subject's length,
     * and has no '=' (the separator of a complex username). The subject itself is the account's public name.
     */
    public static String externalUsername(EnumsApi.RoleManager mechanism, long companyUniqueId, String subject) {
        try {
            final byte[] hash = MessageDigest.getInstance("SHA-256").digest(subject.getBytes(StandardCharsets.UTF_8));
            return mechanism.name() + "-" + companyUniqueId + "-" + HexFormat.of().formatHex(hash).substring(0, SUBJECT_HASH_HEX_LENGTH);
        }
        catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("01.795.040 SHA-256 isn't available", e);
        }
    }
}
