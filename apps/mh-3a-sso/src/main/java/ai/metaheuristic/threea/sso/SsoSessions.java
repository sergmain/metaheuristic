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
import ai.metaheuristic.ai.dispatcher.beans.SsoProvider;
import ai.metaheuristic.threea.spi.MhAuditEvent;
import ai.metaheuristic.threea.spi.MhAuditEventType;
import org.jspecify.annotations.Nullable;

import java.time.Instant;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.BiFunction;
import java.util.function.Consumer;
import java.util.function.LongFunction;

/**
 * plan 079, items 15-17: what follows an accepted SAML sign-in. The person signs in AS one mapped group: the groups the
 * identity provider sent are looked up in MH_SSO_GROUP_MAPPING of that provider -
 * <ul>
 *     <li>none mapped: refused ({@link MhAuditEventType#ACCESS_DENIED}, the unmapped group values recorded, so the
 *     management admin can pick them when mapping);</li>
 *     <li>one: the person's external account in that group's company is found or created, and a session token names
 *     the account, the company and the mapping;</li>
 *     <li>several: a selection token lists them; {@link #select} turns the chosen one into a session token - each choice
 *     its own account in its own company.</li>
 * </ul>
 * No default company and no union of groups: authorization is the identity provider's groups as mapped.
 */
public class SsoSessions {

    public static final String NO_MAPPED_GROUP = "no-mapped-group";
    public static final String ACCOUNT_DISABLED = "account-disabled";
    public static final String INVALID_SELECTION_TOKEN = "invalid-selection-token";
    public static final String NOT_A_CHOICE = "not-a-choice";
    public static final String MAPPING_GONE = "mapping-gone";

    /** Details of a refusal are capped - group values come from the identity provider. */
    static final int MAX_DETAIL_LENGTH = 1000;

    public sealed interface Outcome permits Token, Choose, Refused {}

    /** Signed in: a session token. */
    public record Token(String token) implements Outcome {}

    /** Several mapped groups: a selection token. */
    public record Choose(String selectionToken) implements Outcome {}

    /** Refused, with one of the reasons of this class. */
    public record Refused(String reason) implements Outcome {}

    /** The external account of a subject in a company, found or created - a concurrent creation resolved by the implementation. */
    @FunctionalInterface
    public interface ExternalAccounts {
        Account findOrCreate(String subject, long companyUniqueId, long providerId, String roles);
    }

    private final BiFunction<Long, Collection<String>, List<SsoGroupMapping>> mappingsOfGroups;
    private final LongFunction<@Nullable SsoGroupMapping> mappingById;
    private final LongFunction<@Nullable SsoProvider> enabledProviderById;
    private final ExternalAccounts externalAccounts;
    private final LongFunction<String> companyName;
    private final BearerTokenService tokens;
    private final Consumer<MhAuditEvent> audit;

    /**
     * @param mappingsOfGroups the mappings of a provider for the given group values, in id order
     * @param companyName the name of a company by its UNIQUE_ID, shown with a choice
     */
    public SsoSessions(BiFunction<Long, Collection<String>, List<SsoGroupMapping>> mappingsOfGroups,
                       LongFunction<@Nullable SsoGroupMapping> mappingById,
                       LongFunction<@Nullable SsoProvider> enabledProviderById,
                       ExternalAccounts externalAccounts,
                       LongFunction<String> companyName,
                       BearerTokenService tokens,
                       Consumer<MhAuditEvent> audit) {
        this.mappingsOfGroups = mappingsOfGroups;
        this.mappingById = mappingById;
        this.enabledProviderById = enabledProviderById;
        this.externalAccounts = externalAccounts;
        this.companyName = companyName;
        this.tokens = tokens;
        this.audit = audit;
    }

    /** An accepted SAML sign-in of the subject through the provider, with the group values the provider sent. */
    public Outcome signedIn(String subject, long providerId, Collection<String> groups) {
        final List<SsoGroupMapping> mapped = groups.isEmpty() ? List.of() : mappingsOfGroups.apply(providerId, groups);
        if (mapped.isEmpty()) {
            denied(subject, providerId, null, NO_MAPPED_GROUP, Map.of("groups", capped(String.join(",", groups.stream().sorted().toList()))));
            return new Refused(NO_MAPPED_GROUP);
        }
        if (mapped.size() == 1) {
            return complete(subject, providerId, mapped.getFirst());
        }
        final List<BearerTokenService.Choice> choices = mapped.stream()
                .map(m -> new BearerTokenService.Choice(m.id, m.companyId, companyName.apply(m.companyId), m.roles))
                .toList();
        return new Choose(tokens.issueSelection(subject, providerId, choices));
    }

    /** The choice of a person in several mapped groups. */
    public Outcome select(@Nullable String selectionToken, long mappingId) {
        final BearerTokenService.Selection selection = tokens.readSelection(selectionToken);
        if (selection == null) {
            audit.accept(new MhAuditEvent(MhAuditEventType.AUTH_FAILURE, Instant.now(), SsoAuthenticationMechanism.CODE, null, null, null,
                    Map.of("reason", INVALID_SELECTION_TOKEN)));
            return new Refused(INVALID_SELECTION_TOKEN);
        }
        if (!selection.mappingIds().contains(mappingId)) {
            denied(selection.subject(), selection.providerId(), null, NOT_A_CHOICE, Map.of("mapping", String.valueOf(mappingId)));
            return new Refused(NOT_A_CHOICE);
        }
        final SsoGroupMapping mapping = mappingById.apply(mappingId);
        if (mapping == null || mapping.providerId == null || mapping.providerId != selection.providerId()
                || enabledProviderById.apply(selection.providerId()) == null) {
            denied(selection.subject(), selection.providerId(), null, MAPPING_GONE, Map.of("mapping", String.valueOf(mappingId)));
            return new Refused(MAPPING_GONE);
        }
        return complete(selection.subject(), selection.providerId(), mapping);
    }

    private Outcome complete(String subject, long providerId, SsoGroupMapping mapping) {
        final Account account = externalAccounts.findOrCreate(subject, mapping.companyId, providerId, mapping.roles);
        if (!account.enabled || account.deleted) {
            denied(subject, providerId, account, ACCOUNT_DISABLED, Map.of());
            return new Refused(ACCOUNT_DISABLED);
        }
        return new Token(tokens.issueSession(new BearerTokenService.Session(account.id, mapping.companyId, mapping.id)));
    }

    private void denied(String subject, long providerId, @Nullable Account account, String reason, Map<String, String> more) {
        final Map<String, String> details = new LinkedHashMap<>(more);
        details.put("provider", String.valueOf(providerId));
        details.put("reason", reason);
        audit.accept(new MhAuditEvent(MhAuditEventType.ACCESS_DENIED, Instant.now(), SsoAuthenticationMechanism.CODE, subject,
                account == null ? null : account.companyId, account == null ? null : account.id, details));
    }

    static String capped(String s) {
        return s.length() > MAX_DETAIL_LENGTH ? s.substring(0, MAX_DETAIL_LENGTH) + "..." : s;
    }
}
