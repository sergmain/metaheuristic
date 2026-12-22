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

package ai.metaheuristic.aws.threea.rest;

import ai.metaheuristic.ai.Consts;
import ai.metaheuristic.ai.dispatcher.beans.Account;
import ai.metaheuristic.aws.threea.IamAdminService;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.Map;

/**
 * plan 079, item 20 - the management REST API of the IAM role mapping, under {@value #BASE}: the management company
 * only - reading for {@code MAIN_ADMIN}, {@code MAIN_OPERATOR}, {@code MAIN_SUPPORT}, writing for {@code MAIN_ADMIN},
 * as SSO's ({@code SsoAdminRestController}) - and its principal must be an account of company 1.
 */
@RestController
public class IamAdminRestController {

    public static final String BASE = "/rest/v1/dispatcher/iam";

    private static final String READ = "hasAnyRole('MAIN_ADMIN', 'MAIN_OPERATOR', 'MAIN_SUPPORT')";
    private static final String WRITE = "hasAnyRole('MAIN_ADMIN')";

    private final IamAdminService service;

    public IamAdminRestController(IamAdminService service) {
        this.service = service;
    }

    @GetMapping(BASE + "/mappings")
    @PreAuthorize(READ)
    public List<IamAdminService.MappingView> mappings(Authentication authentication) {
        managementCompany(authentication);
        return service.mappings();
    }

    @PostMapping(BASE + "/mappings")
    @PreAuthorize(WRITE)
    public IamAdminService.MappingView addMapping(Authentication authentication, @RequestBody IamAdminService.NewMapping mapping) {
        managementCompany(authentication);
        return service.addMapping(mapping);
    }

    @DeleteMapping(BASE + "/mappings/{mappingId}")
    @PreAuthorize(WRITE)
    public Map<String, String> deleteMapping(Authentication authentication, @PathVariable long mappingId) {
        managementCompany(authentication);
        service.deleteMapping(mappingId);
        return Map.of("status", "deleted");
    }

    @ExceptionHandler(IamAdminService.IamAdminException.class)
    public ResponseEntity<Map<String, String>> refused(IamAdminService.IamAdminException e) {
        return ResponseEntity.status(e.status).body(Map.of("error", e.error, "message", String.valueOf(e.getMessage())));
    }

    /** The roles are the management company's; so must be the account - a role and a company come in pairs. */
    private static void managementCompany(Authentication authentication) {
        if (!(authentication.getPrincipal() instanceof Account account) || !Consts.MANAGEMENT_COMPANY_ID.equals(account.companyId)) {
            throw new IamAdminService.IamAdminException(403, "not-management-company", "the IAM role mapping is managed by the management company only");
        }
    }
}
