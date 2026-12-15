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

package ai.metaheuristic.threea.spi;

import org.jspecify.annotations.Nullable;

import java.time.Instant;
import java.util.Map;

/**
 * One 3A event.
 *
 * @param type            what happened
 * @param at              when
 * @param mechanism       the code of the mechanism that produced it ({@code local}, {@code sso}, {@code iam}), when one did
 * @param subject         who: a username, an SSO NameID, an IAM role ARN
 * @param companyUniqueId the company the subject acted in, when known
 * @param accountId       the account, when one exists
 * @param details         anything else worth recording - never a credential
 *
 * @author Sergio Lissner
 * Date: 12/15/2026
 */
public record MhAuditEvent(MhAuditEventType type, Instant at, @Nullable String mechanism, @Nullable String subject,
                           @Nullable Long companyUniqueId, @Nullable Long accountId, Map<String, String> details) {

    public MhAuditEvent {
        details = Map.copyOf(details);
    }
}
