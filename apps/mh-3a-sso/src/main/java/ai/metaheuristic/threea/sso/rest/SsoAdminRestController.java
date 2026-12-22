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

package ai.metaheuristic.threea.sso.rest;

import ai.metaheuristic.ai.Consts;
import ai.metaheuristic.ai.dispatcher.beans.Account;
import ai.metaheuristic.threea.sso.SsoAdminService;
import ai.metaheuristic.threea.sso.UnmappedGroups;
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
 * plan 079, Phase 12 - the management REST API of SSO, under {@value #BASE}: the management company only (item 11) -
 * reading for {@code MAIN_ADMIN}, {@code MAIN_OPERATOR}, {@code MAIN_SUPPORT}, writing for {@code MAIN_ADMIN}, as MH's
 * company management ({@code CompanyRestController}) - and its principal must be an account of company 1. The anonymous
 * {@value #ANON_PROVIDERS} lists the enabled providers for the sign-in page.
 */
@RestController
public class SsoAdminRestController {

    public static final String BASE = "/rest/v1/dispatcher/sso";
    public static final String ANON_PROVIDERS = "/rest/v1/dispatcher/anon/sso/providers";

    private static final String READ = "hasAnyRole('MAIN_ADMIN', 'MAIN_OPERATOR', 'MAIN_SUPPORT')";
    private static final String WRITE = "hasAnyRole('MAIN_ADMIN')";

    private final SsoAdminService service;

    public SsoAdminRestController(SsoAdminService service) {
        this.service = service;
    }

    @GetMapping(BASE + "/providers")
    @PreAuthorize(READ)
    public List<SsoAdminService.ProviderView> providers(Authentication authentication) {
        managementCompany(authentication);
        return service.providers();
    }

    @PostMapping(BASE + "/providers")
    @PreAuthorize(WRITE)
    public SsoAdminService.ProviderView addProvider(Authentication authentication, @RequestBody SsoAdminService.NewProvider provider) {
        managementCompany(authentication);
        return service.addProvider(provider);
    }

    @PostMapping(BASE + "/providers/{providerId}/enable")
    @PreAuthorize(WRITE)
    public SsoAdminService.ProviderView enable(Authentication authentication, @PathVariable long providerId) {
        managementCompany(authentication);
        return service.setEnabled(providerId, true);
    }

    @PostMapping(BASE + "/providers/{providerId}/disable")
    @PreAuthorize(WRITE)
    public SsoAdminService.ProviderView disable(Authentication authentication, @PathVariable long providerId) {
        managementCompany(authentication);
        return service.setEnabled(providerId, false);
    }

    @GetMapping(BASE + "/providers/{providerId}/mappings")
    @PreAuthorize(READ)
    public List<SsoAdminService.MappingView> mappings(Authentication authentication, @PathVariable long providerId) {
        managementCompany(authentication);
        return service.mappings(providerId);
    }

    @PostMapping(BASE + "/providers/{providerId}/mappings")
    @PreAuthorize(WRITE)
    public SsoAdminService.MappingView addMapping(Authentication authentication, @PathVariable long providerId,
                                                  @RequestBody SsoAdminService.NewMapping mapping) {
        managementCompany(authentication);
        return service.addMapping(providerId, mapping);
    }

    @DeleteMapping(BASE + "/mappings/{mappingId}")
    @PreAuthorize(WRITE)
    public Map<String, String> deleteMapping(Authentication authentication, @PathVariable long mappingId) {
        managementCompany(authentication);
        service.deleteMapping(mappingId);
        return Map.of("status", "deleted");
    }

    @GetMapping(BASE + "/unmapped-groups")
    @PreAuthorize(READ)
    public List<UnmappedGroups.Seen> unmappedGroups(Authentication authentication) {
        managementCompany(authentication);
        return service.unmappedGroups();
    }

    @GetMapping(ANON_PROVIDERS)
    public SsoAdminService.AnonProviders anonProviders() {
        return service.anonProviders();
    }

    @ExceptionHandler(SsoAdminService.SsoAdminException.class)
    public ResponseEntity<Map<String, String>> refused(SsoAdminService.SsoAdminException e) {
        return ResponseEntity.status(e.status).body(Map.of("error", e.error, "message", String.valueOf(e.getMessage())));
    }

    /** The roles are the management company's; so must be the account - a role and a company come in pairs. */
    private static void managementCompany(Authentication authentication) {
        if (!(authentication.getPrincipal() instanceof Account account) || !Consts.MANAGEMENT_COMPANY_ID.equals(account.companyId)) {
            throw new SsoAdminService.SsoAdminException(403, "not-management-company", "SSO is managed by the management company only");
        }
    }
}
