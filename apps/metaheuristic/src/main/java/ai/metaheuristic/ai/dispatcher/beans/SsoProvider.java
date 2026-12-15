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
 * plan 079: one SAML 2.0 identity provider MH trusts for people's sign-in. Global - one set of providers for every
 * company - and managed only by the management company. A provider is disabled, never removed: a disabled one is not
 * offered at sign-in and its assertions are refused.
 *
 * <p>The provider is identified by the entity ID of its metadata, not by its sign-in URL - the URL may change while
 * the provider stays the same.
 */
@Entity
@Table(name = "MH_SSO_PROVIDER")
@Data
@NoArgsConstructor
@ToString(exclude = "metadataXml")
public class SsoProvider implements Serializable {
    @Serial
    private static final long serialVersionUID = 3091728470157264395L;

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    public Long id;

    @Version
    public Integer version;

    /** The identity provider's entity ID, from its metadata. Unique. */
    @Column(name = "ENTITY_ID")
    public String entityId;

    /** What the sign-in page shows on the provider's button. */
    @Column(name = "DISPLAY_NAME")
    public String displayName;

    /** The identity provider's SAML 2.0 metadata, as XML. MH checks every assertion against its certificate. */
    @Column(name = "METADATA_XML")
    public String metadataXml;

    /**
     * Comma-separated e-mail domains whose NameIDs this provider may assert - at least one. Accounts are keyed by the
     * e-mail across providers, so a provider must not sign in a person of a domain it doesn't own.
     */
    @Column(name = "ALLOWED_DOMAINS")
    public String allowedDomains;

    @Column(name = "IS_ENABLED")
    public boolean enabled;

    @Column(name = "CREATED_ON")
    public long createdOn;

    @Column(name = "UPDATED_ON")
    public long updatedOn;
}
