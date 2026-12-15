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

package ai.metaheuristic.ai.dispatcher.beans;

import jakarta.persistence.*;
import lombok.Data;
import lombok.NoArgsConstructor;
import lombok.ToString;

import java.io.Serial;
import java.io.Serializable;

/**
 * plan 079: (SSO provider, group value as the provider sends it) -> (MH company, roles). The identity provider knows
 * nothing about MH companies: its administrator creates groups, the MH management company's admin maps them here,
 * choosing from MH's existing companies. A person signs in AS one mapped group - the session gets that group's company
 * and roles, never a union.
 */
@Entity
@Table(name = "MH_SSO_GROUP_MAPPING")
@Data
@NoArgsConstructor
@ToString
public class SsoGroupMapping implements Serializable {
    @Serial
    private static final long serialVersionUID = -6150328731044617329L;

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    public Long id;

    @Version
    public Integer version;

    /** {@link SsoProvider#id} */
    @Column(name = "PROVIDER_ID")
    public Long providerId;

    /** The group as the provider sends it - an IAM Identity Center group ID, a Keycloak group name. */
    @Column(name = "GROUP_VALUE")
    public String groupValue;

    /** MH_COMPANY.UNIQUE_ID, !NOT! its ID */
    @Column(name = "COMPANY_ID")
    public Long companyId;

    /** Comma-separated; validated with the role list MH uses for that company. */
    @Column(name = "ROLES")
    public String roles;

    @Column(name = "CREATED_ON")
    public long createdOn;
}
