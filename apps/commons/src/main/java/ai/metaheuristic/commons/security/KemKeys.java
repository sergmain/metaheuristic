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

package ai.metaheuristic.commons.security;

import java.security.GeneralSecurityException;
import java.security.KeyFactory;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.PublicKey;
import java.security.spec.NamedParameterSpec;
import java.security.spec.X509EncodedKeySpec;

/**
 * ML-KEM keys for the hybrid {@link SealedSecret#VERSION_2}. JDK-native (ML-KEM is in the JDK since 24),
 * no extra provider.
 *
 * <p>ML-KEM-1024 is the parameter set: it is the one CNSA 2.0 names, and the size cost (1568-byte public key
 * and encapsulation) is irrelevant for one secret per task.
 */
public final class KemKeys {

    public static final NamedParameterSpec PARAMETER_SET = NamedParameterSpec.ML_KEM_1024;

    private KemKeys() {
        // static-only
    }

    public static KeyPair generate() throws GeneralSecurityException {
        KeyPairGenerator g = KeyPairGenerator.getInstance(AsymmetricEncryptor.KEM_ALGORITHM);
        g.initialize(PARAMETER_SET);
        return g.generateKeyPair();
    }

    /**
     * Decodes X.509 SPKI DER bytes of an ML-KEM public key. A key of any other algorithm is refused with
     * {@link java.security.spec.InvalidKeySpecException}.
     */
    public static PublicKey decodePublicKey(byte[] spki) throws GeneralSecurityException {
        return KeyFactory.getInstance(AsymmetricEncryptor.KEM_ALGORITHM).generatePublic(new X509EncodedKeySpec(spki));
    }
}
