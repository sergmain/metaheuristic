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

package ai.metaheuristic.commons.spi.license;

import com.nimbusds.jose.JWSAlgorithm;

import java.nio.charset.StandardCharsets;
import java.security.AsymmetricKey;
import java.security.GeneralSecurityException;
import java.security.KeyFactory;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.PrivateKey;
import java.security.PublicKey;
import java.security.Signature;
import java.security.spec.NamedParameterSpec;
import java.security.spec.PKCS8EncodedKeySpec;
import java.security.spec.X509EncodedKeySpec;
import java.util.Base64;

/**
 * Compact JWS with ML-DSA-87 (FIPS 204), the post-quantum license signature.
 *
 * <p>The signature itself is the JDK's (ML-DSA is in the JDK since 24); this class only does the JWS framing:
 * {@code base64url(header) . base64url(payload) . base64url(signature)} over the ASCII signing input, exactly as
 * for any other JWS algorithm. The 'alg' value is {@code ML-DSA-87}, the name the IETF JOSE drafts give it.
 * Nimbus parses such a token as a {@code SignedJWT} with an algorithm it has no verifier for, which is why the
 * verification below works on the parsed signing input and signature bytes rather than through a Nimbus verifier.
 *
 * <p>ES256 licenses keep their own path (Nimbus ECDSA): a license issued before ML-DSA verifies exactly as before.
 *
 * <p>Error code prefix: {@code 01.268.} (unique to this class).
 */
public final class MlDsaJws {

    /** JWS 'alg' of an ML-DSA-87 license. */
    public static final String ALG = "ML-DSA-87";
    public static final JWSAlgorithm JWS_ALGORITHM = new JWSAlgorithm(ALG);

    /** JCA algorithm name; the parameter set comes with the key. */
    private static final String JCA_ALGORITHM = "ML-DSA";
    public static final NamedParameterSpec PARAMETER_SET = NamedParameterSpec.ML_DSA_87;

    private static final Base64.Encoder B64URL = Base64.getUrlEncoder().withoutPadding();

    private MlDsaJws() {
    }

    public static KeyPair generate() throws GeneralSecurityException {
        final KeyPairGenerator g = KeyPairGenerator.getInstance(JCA_ALGORITHM);
        g.initialize(PARAMETER_SET);
        return g.generateKeyPair();
    }

    /** True only for an ML-DSA key of the ML-DSA-87 parameter set - ML-DSA-44/65 keys are not license keys. */
    public static boolean isMlDsa87(java.security.Key key) {
        return JCA_ALGORITHM.equals(key.getAlgorithm())
                && key instanceof AsymmetricKey ak
                && ak.getParams() instanceof NamedParameterSpec nps
                && PARAMETER_SET.getName().equals(nps.getName());
    }

    /**
     * Signs an already-assembled protected header and payload and returns the compact JWS.
     * The header must carry {@code "alg":"ML-DSA-87"}; that is the caller's job, as for every {@link JwsSigner}.
     */
    public static String sign(PrivateKey privateKey, String protectedHeaderJson, String payloadJson) throws GeneralSecurityException {
        if (!isMlDsa87(privateKey)) {
            throw new GeneralSecurityException("01.268.010 not an ML-DSA-87 private key: " + privateKey.getAlgorithm());
        }
        final String signingInput = B64URL.encodeToString(protectedHeaderJson.getBytes(StandardCharsets.UTF_8))
                + "." + B64URL.encodeToString(payloadJson.getBytes(StandardCharsets.UTF_8));
        final Signature s = Signature.getInstance(JCA_ALGORITHM);
        s.initSign(privateKey);
        s.update(signingInput.getBytes(StandardCharsets.US_ASCII));
        return signingInput + "." + B64URL.encodeToString(s.sign());
    }

    /**
     * @param signingInput the ASCII bytes of {@code header.payload} as they were on the wire
     * @param signature    the decoded third part of the compact JWS
     */
    public static boolean verify(PublicKey publicKey, byte[] signingInput, byte[] signature) throws GeneralSecurityException {
        if (!isMlDsa87(publicKey)) {
            throw new GeneralSecurityException("01.268.020 not an ML-DSA-87 public key: " + publicKey.getAlgorithm());
        }
        final Signature v = Signature.getInstance(JCA_ALGORITHM);
        v.initVerify(publicKey);
        v.update(signingInput);
        return v.verify(signature);
    }

    /** Base64 X.509 SPKI of an ML-DSA-87 public key; any other key is refused. */
    public static PublicKey decodePublicKey(String base64X509) {
        try {
            final PublicKey key = KeyFactory.getInstance(JCA_ALGORITHM)
                    .generatePublic(new X509EncodedKeySpec(Base64.getDecoder().decode(base64X509.replaceAll("\\s", ""))));
            if (!isMlDsa87(key)) {
                throw new IllegalStateException("01.268.030 the ML-DSA licence public key is not ML-DSA-87");
            }
            return key;
        }
        catch (IllegalStateException e) {
            throw e;
        }
        catch (Exception e) {
            throw new IllegalStateException("01.268.040 malformed ML-DSA licence public key", e);
        }
    }

    /** Base64 PKCS#8 of an ML-DSA-87 private key; any other key is refused. */
    public static PrivateKey decodePrivateKey(String base64Pkcs8) throws GeneralSecurityException {
        final PrivateKey key = KeyFactory.getInstance(JCA_ALGORITHM)
                .generatePrivate(new PKCS8EncodedKeySpec(Base64.getDecoder().decode(base64Pkcs8.replaceAll("\\s", ""))));
        if (!isMlDsa87(key)) {
            throw new GeneralSecurityException("01.268.050 not an ML-DSA-87 private key");
        }
        return key;
    }
}
