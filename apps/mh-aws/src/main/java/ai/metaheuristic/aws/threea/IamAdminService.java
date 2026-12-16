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
import lombok.extern.slf4j.Slf4j;
import org.jspecify.annotations.Nullable;
import org.springframework.dao.DataIntegrityViolationException;

import java.io.Serial;
import java.time.Clock;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;
import java.util.function.LongPredicate;

/**
 * plan 079, item 20: the management of the IAM role mapping - global, managed only by the management company, as SSO's
 * ({@code SsoAdminService}). Mappings are listed, added and deleted; a change applies to the role's next request, without
 * a restart. Roles are validated per company with the rule SSO's group mapping follows
 * ({@code SecConsts.mappableRoles}).
 *
 * <p>Error code prefix: {@code 05.104.} (unique to this class).
 */
@Slf4j
public class IamAdminService {

    /** MH_IAM_ROLE_MAPPING as the management needs it. */
    public interface Store {
        List<IamRoleMapping> all();
        List<IamRoleMapping> byRoleArn(String roleArn);
        @Nullable IamRoleMapping byId(long id);
        IamRoleMapping create(IamRoleMapping mapping);
        void delete(long id);
    }

    /** A refusal: the HTTP status and a reason the UI can show. */
    public static final class IamAdminException extends RuntimeException {
        @Serial
        private static final long serialVersionUID = 3917046154920334825L;

        public final int status;
        public final String error;

        public IamAdminException(int status, String error, String message) {
            super(message);
            this.status = status;
            this.error = error;
        }
    }

    public record MappingView(long id, String roleArn, long companyUniqueId, String roles, long createdOn) {
        static MappingView of(IamRoleMapping m) {
            return new MappingView(m.id, m.roleArn, m.companyId, m.roles, m.createdOn);
        }
    }

    public record NewMapping(@Nullable String roleArn, @Nullable Long companyUniqueId, @Nullable String roles) {}

    private final Store store;
    private final LongPredicate companyExists;
    private final Clock clock;

    public IamAdminService(Store store, LongPredicate companyExists, Clock clock) {
        this.store = store;
        this.companyExists = companyExists;
        this.clock = clock;
    }

    public List<MappingView> mappings() {
        return store.all().stream().sorted(Comparator.comparing(m -> m.id)).map(MappingView::of).toList();
    }

    public MappingView addMapping(NewMapping values) {
        final IamRoleMapping mapping;
        try {
            mapping = IamBootstrap.mappingOf(values.roleArn(), values.companyUniqueId(), values.roles(), companyExists);
        }
        catch (IllegalArgumentException e) {
            throw new IamAdminException(400, "invalid-mapping", e.getMessage());
        }
        final List<String> refused = SecConsts.refusedMappableRoles(mapping.companyId, mapping.roles);
        if (!refused.isEmpty()) {
            throw new IamAdminException(400, "role-not-allowed", IamBootstrap.refusedRolesMessage(mapping.companyId, refused));
        }
        if (store.byRoleArn(mapping.roleArn).stream().anyMatch(m -> Objects.equals(m.companyId, mapping.companyId))) {
            throw new IamAdminException(409, "mapping-exists", "the role " + mapping.roleArn + " is already mapped to company " + mapping.companyId);
        }
        mapping.createdOn = clock.millis();
        final IamRoleMapping created;
        try {
            created = store.create(mapping);
        }
        catch (DataIntegrityViolationException e) {
            throw new IamAdminException(409, "mapping-exists", "the role " + mapping.roleArn + " is already mapped to company " + mapping.companyId);
        }
        log.info("05.104.010 IAM role {} mapped to company {} as {} (#{})", created.roleArn, created.companyId, created.roles, created.id);
        return MappingView.of(created);
    }

    /** Deletes a mapping - the role's next request in that company is refused. */
    public void deleteMapping(long mappingId) {
        final IamRoleMapping mapping = store.byId(mappingId);
        if (mapping == null) {
            throw new IamAdminException(404, "no-mapping", "no IAM role mapping #" + mappingId);
        }
        store.delete(mappingId);
        log.info("05.104.020 IAM role mapping #{} ({} -> company {}) deleted", mappingId, mapping.roleArn, mapping.companyId);
    }
}
