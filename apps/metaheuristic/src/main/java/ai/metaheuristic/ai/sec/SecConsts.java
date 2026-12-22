/*
 * Metaheuristic, Copyright (C) 2017-2025, Innovation platforms, LLC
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

package ai.metaheuristic.ai.sec;

import ai.metaheuristic.ai.Consts;

import java.util.Arrays;
import java.util.List;
import java.util.stream.Stream;

/**
 * @author Serge
 * Date: 10/30/2019
 * Time: 5:18 PM
 */
public class SecConsts {
    public static final String ROLE_SERVER_REST_ACCESS = "ROLE_SERVER_REST_ACCESS";
    public static final String ROLE_ASSET_REST_ACCESS = "ROLE_ASSET_REST_ACCESS";
    public static final String ROLE_BILLING = "ROLE_BILLING";

    public static final String ROLE_MAIN_ADMIN = "ROLE_MAIN_ADMIN";
    public static final String ROLE_MAIN_OPERATOR = "ROLE_MAIN_OPERATOR";
    public static final String ROLE_MAIN_SUPPORT = "ROLE_MAIN_SUPPORT";
    public static final String ROLE_ADMIN = "ROLE_ADMIN";

    public static final List<String> POSSIBLE_ROLES = List.of(ROLE_ADMIN,"ROLE_MANAGER","ROLE_OPERATOR", "ROLE_DATA");
    public static final List<String> MANAGEMENT_COMPANY_POSSIBLE_ROLES =
            List.of(ROLE_SERVER_REST_ACCESS, ROLE_ASSET_REST_ACCESS, ROLE_MAIN_OPERATOR,
                    ROLE_MAIN_SUPPORT, ROLE_BILLING, "ROLE_MAIN_ASSET_MANAGER");

    /**
     * plan 079: the roles an external mapping - an SSO group's, an IAM role's - may give in a company: company 1 (the
     * management company) {@link #MANAGEMENT_COMPANY_POSSIBLE_ROLES} and {@link #ROLE_MAIN_ADMIN}, any other company
     * {@link #POSSIBLE_ROLES}. {@code ROLE_MAIN_ADMIN} is the one addition to the lists of the accounts made by hand:
     * without passwords (the AWS assembly) the people and the break-glass role managing MH come through a mapping.
     */
    public static List<String> mappableRoles(long companyUniqueId) {
        return Consts.MANAGEMENT_COMPANY_ID.equals(companyUniqueId)
                ? Stream.concat(Stream.of(ROLE_MAIN_ADMIN), MANAGEMENT_COMPANY_POSSIBLE_ROLES.stream()).toList()
                : POSSIBLE_ROLES;
    }

    /** The roles of a comma-separated list a mapping may not give in the company - empty when all are allowed. */
    public static List<String> refusedMappableRoles(long companyUniqueId, String roles) {
        final List<String> allowed = mappableRoles(companyUniqueId);
        return Arrays.stream(roles.split(","))
                .map(String::strip)
                .filter(r -> !r.isEmpty() && !allowed.contains(r))
                .toList();
    }
}
