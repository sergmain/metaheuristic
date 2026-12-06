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

package ai.metaheuristic.commons.spi.license;

import org.jspecify.annotations.Nullable;

import java.security.KeyFactory;
import java.security.PublicKey;
import java.security.interfaces.ECPublicKey;
import java.security.spec.X509EncodedKeySpec;
import java.util.Base64;
import java.util.function.Function;

/**
 * Builds a kid -> public-key resolver from CONFIGURED key material.
 *
 * <p>❗ The key used to be a compiled-in constant so a customer could not swap it. That was dropped
 * deliberately: this product's value is S3 compliance mode, which cannot be forged at all — it needs
 * a real Object Lock bucket in a real AWS account, and access to it is structural (the S3 beans
 * require the {@code aws-lm} profile, so there is no check to delete). Desktop piracy is therefore
 * not the risk being defended against, and a configurable key costs little while buying rotation
 * without a binary release.
 *
 * <p>What it does NOT buy: a customer who supplies their own public key can sign themselves a
 * desktop licence. That is accepted, and it is why nothing valuable rides on the desktop licence.
 *
 * <p>Two kids, two keys, both optional and independent: {@link #KID_V1} is the EC P-256 key every ES256 licence
 * issued so far is signed under - it keeps working unchanged, nothing is re-issued - and {@link #KID_V2} is the
 * ML-DSA-87 key of post-quantum licences ({@link MlDsaJws}). Each kid answers only with its own key, so a token
 * cannot pick another kid's key by naming it.
 *
 * <p>Error code prefix: {@code 01.253.} (unique to this class).
 *
 * @author Serge
 */
public final class LicenseVerificationKeys {

    /** The kid a production desktop licence is signed under. */
    public static final String KID_V1 = "mh-lm-1";

    /** The kid of an ML-DSA-87 (post-quantum) production licence. */
    public static final String KID_V2 = "mh-lm-2";

    private LicenseVerificationKeys() {
    }

    /**
     * A resolver that accepts exactly one kid. Returns null for anything else, which the codec
     * reports as UNKNOWN_KID — the signature is never examined, because the fault is in the header
     * or in which key was deployed, not in the signature bytes.
     *
     * <p>❗ With NOTHING configured the answer is a different state, not the same one: the returned
     * resolver reports itself as unconfigured and the codec refuses every licence with
     * NO_VERIFICATION_KEY. Both used to be UNKNOWN_KID, which named the token's kid for a fault
     * that was entirely on this side of the wire.
     *
     * @param base64X509 the configured public half, or null/blank when none is configured — in
     *                   which case nothing verifies and every licence is refused, which is the
     *                   correct answer for a dispatcher that was never given a key
     */
    public static LicenseKeyResolver resolver(@Nullable String base64X509) {
        return resolver(base64X509, null);
    }

    /**
     * @param es256Base64X509   the EC P-256 public half for {@link #KID_V1}, or null/blank
     * @param mlDsaBase64X509   the ML-DSA-87 public half for {@link #KID_V2}, or null/blank
     * @return a resolver over whatever is configured; with neither, the unconfigured resolver -
     *         every licence is refused NO_VERIFICATION_KEY, as before
     */
    public static LicenseKeyResolver resolver(@Nullable String es256Base64X509, @Nullable String mlDsaBase64X509) {
        final boolean hasEs256 = es256Base64X509 != null && !es256Base64X509.isBlank();
        final boolean hasMlDsa = mlDsaBase64X509 != null && !mlDsaBase64X509.isBlank();
        if (!hasEs256 && !hasMlDsa) {
            return LicenseKeyResolver.none();
        }
        final ECPublicKey es256Key = hasEs256 ? parse(es256Base64X509) : null;
        final PublicKey mlDsaKey = hasMlDsa ? MlDsaJws.decodePublicKey(mlDsaBase64X509) : null;
        return LicenseKeyResolver.of(kid -> KID_V1.equals(kid) ? es256Key : KID_V2.equals(kid) ? mlDsaKey : null);
    }

    public static ECPublicKey parse(String base64X509) {
        try {
            final byte[] der = Base64.getDecoder().decode(base64X509);
            return (ECPublicKey) KeyFactory.getInstance("EC").generatePublic(new X509EncodedKeySpec(der));
        }
        catch (Exception e) {
            throw new IllegalStateException("01.253.010 malformed licence public key", e);
        }
    }
}
