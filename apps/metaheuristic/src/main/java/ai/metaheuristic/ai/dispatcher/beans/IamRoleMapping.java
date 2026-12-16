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
 * plan 079, item 20: an IAM role -> (MH company, roles). A machine on AWS (a Processor, an MCP client) signs in with its
 * role - no secret; the role ARN, as STS's GetCallerIdentity names the caller and normalized from an assumed-role ARN,
 * is looked up here. The Processors' role is mapped to company 1 with {@code ROLE_SERVER_REST_ACCESS,
 * ROLE_ASSET_REST_ACCESS}; an admin role to company 1 with {@code ROLE_MAIN_ADMIN} is the break-glass path.
 */
@Entity
@Table(name = "MH_IAM_ROLE_MAPPING")
@Data
@NoArgsConstructor
@ToString
public class IamRoleMapping implements Serializable {
    @Serial
    private static final long serialVersionUID = 4412398735512107935L;

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    public Long id;

    @Version
    public Integer version;

    /** {@code arn:aws:iam::<account>:role/<name>} - without a path, as an assumed-role ARN carries none */
    @Column(name = "ROLE_ARN")
    public String roleArn;

    /** MH_COMPANY.UNIQUE_ID, !NOT! its ID */
    @Column(name = "COMPANY_ID")
    public Long companyId;

    /** Comma-separated; validated with the role list MH uses for that company. */
    @Column(name = "ROLES")
    public String roles;

    @Column(name = "CREATED_ON")
    public long createdOn;
}
