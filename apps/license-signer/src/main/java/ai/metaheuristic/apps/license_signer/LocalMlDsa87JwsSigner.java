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

package ai.metaheuristic.apps.license_signer;

import ai.metaheuristic.commons.spi.license.JwsSigner;
import ai.metaheuristic.commons.spi.license.MlDsaJws;

import java.security.PrivateKey;

/**
 * Local-key {@link JwsSigner} backend for post-quantum licences: ML-DSA-87 over an in-process key.
 * The JWS framing lives in {@link MlDsaJws}, next to the verify side, so both read the same bytes.
 */
public class LocalMlDsa87JwsSigner implements JwsSigner {

    private final PrivateKey privateKey;

    public LocalMlDsa87JwsSigner(PrivateKey privateKey) {
        this.privateKey = privateKey;
    }

    @Override
    public String sign(String protectedHeaderJson, String payloadJson) {
        try {
            return MlDsaJws.sign(privateKey, protectedHeaderJson, payloadJson);
        }
        catch (Exception e) {
            throw new RuntimeException("Failed to sign license token: " + e.getMessage(), e);
        }
    }
}
