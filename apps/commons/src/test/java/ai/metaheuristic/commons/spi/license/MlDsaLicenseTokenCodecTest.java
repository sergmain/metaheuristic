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

import com.nimbusds.jose.JOSEObjectType;
import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.JWSHeader;
import com.nimbusds.jose.crypto.ECDSASigner;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.SignedJWT;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.parallel.Execution;
import org.junit.jupiter.api.parallel.ExecutionMode;

import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.PrivateKey;
import java.security.interfaces.ECPrivateKey;
import java.security.spec.ECGenParameterSpec;
import java.security.spec.NamedParameterSpec;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.Date;
import java.util.List;

import static ai.metaheuristic.commons.spi.license.LicenseVerificationKeys.KID_V1;
import static ai.metaheuristic.commons.spi.license.LicenseVerificationKeys.KID_V2;
import static org.junit.jupiter.api.Assertions.*;

/**
 * ML-DSA-87 licences next to ES256 ones: an ML-DSA licence verifies under its own kid, every ES256 licence issued
 * before keeps verifying unchanged, and neither kid's key can be borrowed by naming it with the other algorithm.
 */
@Execution(ExecutionMode.CONCURRENT)
public class MlDsaLicenseTokenCodecTest {

    private static final Instant NOW = Instant.parse("2026-06-01T00:00:00Z");

    private static KeyPair ecKeyPair() throws Exception {
        final KeyPairGenerator g = KeyPairGenerator.getInstance("EC");
        g.initialize(new ECGenParameterSpec("secp256r1"));
        return g.generateKeyPair();
    }

    private static JWTClaimsSet claims() {
        return new JWTClaimsSet.Builder()
                .claim("licensee", "ACME").claim("edition", "ENTERPRISE")
                .claim("capabilities", List.of("Cat.FEATURE_A", "Cat.FEATURE_B"))
                .claim("databases", List.of("H2"))
                .claim("storages", List.of("S3"))
                .claim("version", 1)
                .issueTime(Date.from(NOW))
                .expirationTime(Date.from(NOW.plus(Duration.ofDays(365))))
                .build();
    }

    private static String headerJson(JWSAlgorithm alg, String kid) {
        return new JWSHeader.Builder(alg).keyID(kid).type(new JOSEObjectType("license+jws")).build().toString();
    }

    /** As the license-signer does it for ML-DSA-87. */
    private static String signMlDsa(PrivateKey priv, String kid) throws Exception {
        return MlDsaJws.sign(priv, headerJson(MlDsaJws.JWS_ALGORITHM, kid), claims().toString());
    }

    /** As every licence issued so far was signed. */
    private static String signEs256(ECPrivateKey priv, String kid) throws Exception {
        final SignedJWT jwt = new SignedJWT(JWSHeader.parse(headerJson(JWSAlgorithm.ES256, kid)), claims());
        jwt.sign(new ECDSASigner(priv));
        return jwt.serialize();
    }

    private static String b64(java.security.Key key) {
        return Base64.getEncoder().encodeToString(key.getEncoded());
    }

    private static String tamperSignature(String token) {
        final int lastDot = token.lastIndexOf('.');
        final char first = token.charAt(lastDot + 1);
        return token.substring(0, lastDot + 1) + (first == 'C' ? 'D' : 'C') + token.substring(lastDot + 2);
    }

    @Test
    public void test_mlDsa_validRoundTrip() throws Exception {
        final KeyPair ml = MlDsaJws.generate();
        final String tok = signMlDsa(ml.getPrivate(), KID_V2);

        final LicenseVerificationResult r = LicenseTokenCodec.verify(tok, LicenseVerificationKeys.resolver(null, b64(ml.getPublic())), NOW, null);

        assertEquals(LicenseState.VALID, r.state());
        assertTrue(r.entitlements().has(new Feature("Cat.FEATURE_B")));
        assertFalse(r.entitlements().has(new Feature("Cat.NOT_GRANTED")));
    }

    @Test
    public void test_es256Licence_unchanged_whetherOrNotMlDsaKeyIsConfigured() throws Exception {
        final KeyPair ec = ecKeyPair();
        final KeyPair ml = MlDsaJws.generate();
        final String oldLicence = signEs256((ECPrivateKey) ec.getPrivate(), KID_V1);

        // an installation configured as before - only the EC key
        assertEquals(LicenseState.VALID,
                LicenseTokenCodec.verify(oldLicence, LicenseVerificationKeys.resolver(b64(ec.getPublic())), NOW, null).state());
        // the same installation after the ML-DSA key was added next to it
        assertEquals(LicenseState.VALID,
                LicenseTokenCodec.verify(oldLicence, LicenseVerificationKeys.resolver(b64(ec.getPublic()), b64(ml.getPublic())), NOW, null).state());
    }

    @Test
    public void test_bothKids_sideBySide() throws Exception {
        final KeyPair ec = ecKeyPair();
        final KeyPair ml = MlDsaJws.generate();
        final LicenseKeyResolver keys = LicenseVerificationKeys.resolver(b64(ec.getPublic()), b64(ml.getPublic()));

        assertEquals(LicenseState.VALID, LicenseTokenCodec.verify(signEs256((ECPrivateKey) ec.getPrivate(), KID_V1), keys, NOW, null).state());
        assertEquals(LicenseState.VALID, LicenseTokenCodec.verify(signMlDsa(ml.getPrivate(), KID_V2), keys, NOW, null).state());
    }

    @Test
    public void test_mlDsa_tamperedSignature() throws Exception {
        final KeyPair ml = MlDsaJws.generate();
        final String tok = tamperSignature(signMlDsa(ml.getPrivate(), KID_V2));

        final LicenseVerificationResult r = LicenseTokenCodec.verify(tok, LicenseVerificationKeys.resolver(null, b64(ml.getPublic())), NOW, null);

        assertEquals(LicenseState.SIGNATURE_INVALID, r.state());
    }

    @Test
    public void test_mlDsa_wrongKey() throws Exception {
        final KeyPair signer = MlDsaJws.generate();
        final KeyPair other = MlDsaJws.generate();
        final String tok = signMlDsa(signer.getPrivate(), KID_V2);

        final LicenseVerificationResult r = LicenseTokenCodec.verify(tok, LicenseVerificationKeys.resolver(null, b64(other.getPublic())), NOW, null);

        assertEquals(LicenseState.SIGNATURE_INVALID, r.state());
    }

    @Test
    public void test_mlDsa_tamperedPayload() throws Exception {
        final KeyPair ml = MlDsaJws.generate();
        final String tok = signMlDsa(ml.getPrivate(), KID_V2);
        final String[] parts = tok.split("\\.");
        final String forged = parts[0] + "." + Base64.getUrlEncoder().withoutPadding().encodeToString(
                claims().toString().replace("ENTERPRISE", "UNLIMITED").getBytes()) + "." + parts[2];

        final LicenseVerificationResult r = LicenseTokenCodec.verify(forged, LicenseVerificationKeys.resolver(null, b64(ml.getPublic())), NOW, null);

        assertEquals(LicenseState.SIGNATURE_INVALID, r.state());
    }

    @Test
    public void test_es256Header_cannotBorrowTheMlDsaKid() throws Exception {
        final KeyPair ec = ecKeyPair();
        final KeyPair ml = MlDsaJws.generate();
        final String tok = signEs256((ECPrivateKey) ec.getPrivate(), KID_V2);

        final LicenseVerificationResult r = LicenseTokenCodec.verify(tok, LicenseVerificationKeys.resolver(b64(ec.getPublic()), b64(ml.getPublic())), NOW, null);

        assertEquals(LicenseState.UNSUPPORTED_ALGORITHM, r.state());
    }

    @Test
    public void test_mlDsaHeader_cannotBorrowTheEs256Kid() throws Exception {
        final KeyPair ec = ecKeyPair();
        final KeyPair ml = MlDsaJws.generate();
        final String tok = signMlDsa(ml.getPrivate(), KID_V1);

        final LicenseVerificationResult r = LicenseTokenCodec.verify(tok, LicenseVerificationKeys.resolver(b64(ec.getPublic()), b64(ml.getPublic())), NOW, null);

        assertEquals(LicenseState.UNSUPPORTED_ALGORITHM, r.state());
    }

    @Test
    public void test_otherAlgorithm_stillUnsupported() throws Exception {
        final KeyPairGenerator g = KeyPairGenerator.getInstance("EC");
        g.initialize(new ECGenParameterSpec("secp384r1"));
        final KeyPair p384 = g.generateKeyPair();
        final SignedJWT jwt = new SignedJWT(JWSHeader.parse(headerJson(JWSAlgorithm.ES384, KID_V1)), claims());
        jwt.sign(new ECDSASigner((ECPrivateKey) p384.getPrivate()));

        final LicenseVerificationResult r = LicenseTokenCodec.verify(jwt.serialize(), LicenseVerificationKeys.resolver(b64(p384.getPublic())), NOW, null);

        assertEquals(LicenseState.UNSUPPORTED_ALGORITHM, r.state());
    }

    @Test
    public void test_onlyMlDsaConfigured_es256LicenceIsUnknownKid() throws Exception {
        final KeyPair ec = ecKeyPair();
        final KeyPair ml = MlDsaJws.generate();

        final LicenseVerificationResult r = LicenseTokenCodec.verify(
                signEs256((ECPrivateKey) ec.getPrivate(), KID_V1), LicenseVerificationKeys.resolver(null, b64(ml.getPublic())), NOW, null);

        assertEquals(LicenseState.UNKNOWN_KID, r.state());
    }

    @Test
    public void test_noKeyAtAll_isNoVerificationKey() throws Exception {
        final KeyPair ml = MlDsaJws.generate();

        final LicenseVerificationResult r = LicenseTokenCodec.verify(
                signMlDsa(ml.getPrivate(), KID_V2), LicenseVerificationKeys.resolver(null, " "), NOW, null);

        assertEquals(LicenseState.NO_VERIFICATION_KEY, r.state());
    }

    @Test
    public void test_mlDsa65Key_isNotALicenceKey() throws Exception {
        final KeyPairGenerator g = KeyPairGenerator.getInstance("ML-DSA");
        g.initialize(NamedParameterSpec.ML_DSA_65);
        final KeyPair ml65 = g.generateKeyPair();

        assertFalse(MlDsaJws.isMlDsa87(ml65.getPublic()));
        assertThrows(IllegalStateException.class, () -> LicenseVerificationKeys.resolver(null, b64(ml65.getPublic())));
        assertThrows(java.security.GeneralSecurityException.class, () -> MlDsaJws.sign(ml65.getPrivate(), "{}", "{}"));
    }

    @Test
    public void test_mlDsaKeys_base64RoundTrip() throws Exception {
        final KeyPair ml = MlDsaJws.generate();

        assertTrue(MlDsaJws.isMlDsa87(ml.getPrivate()));
        assertArrayEquals(ml.getPublic().getEncoded(), MlDsaJws.decodePublicKey(b64(ml.getPublic())).getEncoded());
        final PrivateKey priv = MlDsaJws.decodePrivateKey(b64(ml.getPrivate()));
        assertEquals(LicenseState.VALID, LicenseTokenCodec.verify(signMlDsa(priv, KID_V2),
                LicenseVerificationKeys.resolver(null, b64(ml.getPublic())), NOW, null).state());
    }
}
