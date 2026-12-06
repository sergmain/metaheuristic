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

import org.jspecify.annotations.Nullable;

import javax.crypto.Cipher;
import javax.crypto.KEM;
import javax.crypto.KeyGenerator;
import javax.crypto.SecretKey;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.OAEPParameterSpec;
import javax.crypto.spec.PSource;
import javax.crypto.spec.SecretKeySpec;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.PrivateKey;
import java.security.PublicKey;
import java.security.SecureRandom;
import java.security.spec.MGF1ParameterSpec;
import java.util.Arrays;

/**
 * Hybrid asymmetric encryption: RSA-OAEP-SHA-256 + AES-256-GCM.
 *
 * <p>Used by Dispatcher to encrypt a per-tenant API key under a Processor's
 * RSA public key. Used by Processor to decrypt with its private key just before
 * launching a Function.
 *
 * <p>OAEP parameters are pinned explicitly: digest = SHA-256, MGF1 = SHA-256.
 * The JCA default for {@code RSA/ECB/OAEPWithSHA-256AndMGF1Padding} historically
 * uses MGF1-SHA-1 on some JDKs even when the outer hash is SHA-256, which leads
 * to silent interop failures. We never rely on the default.
 *
 * <p>Version 2 ({@link #encryptHybrid}) is the post-quantum hybrid: the AES-256 key is derived from two
 * independent 32-byte shares - one RSA-OAEP-wrapped, one ML-KEM-encapsulated - so a recorded payload stays
 * secret unless BOTH RSA and ML-KEM are broken. Version 1 stays readable for Processors that predate it.
 *
 * @author Sergio Lissner
 */
public final class AsymmetricEncryptor {

    private static final String RSA_TRANSFORM = "RSA/ECB/OAEPWithSHA-256AndMGF1Padding";
    private static final String AES_TRANSFORM = "AES/GCM/NoPadding";
    private static final int AES_KEY_BITS = 256;
    private static final int GCM_IV_LEN = 12;
    private static final int GCM_TAG_BITS = 128;

    private static final SecureRandom RNG = newRng();

    private static final OAEPParameterSpec OAEP_PARAMS = new OAEPParameterSpec(
            "SHA-256", "MGF1", MGF1ParameterSpec.SHA256, PSource.PSpecified.DEFAULT);

    /** JCA name of the KEM; the parameter set (ML-KEM-1024 for Processors) comes with the key. */
    public static final String KEM_ALGORITHM = "ML-KEM";
    private static final String KDF_DIGEST = "SHA3-256";
    private static final int RSA_SHARE_LEN = 32;
    /** Domain label of the version 2 key derivation - binds the derived key to this one use. */
    private static final byte[] V2_LABEL = "MH-SealedSecret-v2 RSA-OAEP+ML-KEM".getBytes(StandardCharsets.US_ASCII);

    private AsymmetricEncryptor() {
        // static-only
    }

    private static SecureRandom newRng() {
        try {
            return SecureRandom.getInstanceStrong();
        } catch (NoSuchAlgorithmException e) {
            // Fall back to default — never silent on prod hosts; documented so reviewers can audit.
            return new SecureRandom();
        }
    }

    /**
     * Encrypts the given plaintext under the recipient's RSA public key.
     *
     * <p>The plaintext buffer is NOT zeroed by this method; the caller owns it.
     */
    public static SealedSecret encrypt(byte[] plaintext, PublicKey recipientPublicKey)
            throws GeneralSecurityException {

        // 1. Generate a fresh 256-bit AES key.
        KeyGenerator kg = KeyGenerator.getInstance("AES");
        kg.init(AES_KEY_BITS, RNG);
        SecretKey aesKey = kg.generateKey();
        byte[] aesKeyBytes = aesKey.getEncoded();
        try {
            // 2. Wrap the AES key under the recipient's RSA public key.
            Cipher rsa = Cipher.getInstance(RSA_TRANSFORM);
            rsa.init(Cipher.ENCRYPT_MODE, recipientPublicKey, OAEP_PARAMS, RNG);
            byte[] wrappedAesKey = rsa.doFinal(aesKeyBytes);

            // 3. AES-GCM-encrypt the plaintext with a random 96-bit IV.
            byte[] iv = new byte[GCM_IV_LEN];
            RNG.nextBytes(iv);
            Cipher aes = Cipher.getInstance(AES_TRANSFORM);
            aes.init(Cipher.ENCRYPT_MODE, aesKey, new GCMParameterSpec(GCM_TAG_BITS, iv));
            byte[] ciphertextWithTag = aes.doFinal(plaintext);

            return new SealedSecret(SealedSecret.VERSION_1, wrappedAesKey, iv, ciphertextWithTag);
        } finally {
            // Best-effort: zero the raw AES key bytes. The SecretKey object itself
            // may still retain a copy inside the JCE provider; that's outside our
            // control and not load-bearing per the threat model.
            Arrays.fill(aesKeyBytes, (byte) 0);
        }
    }

    /**
     * Decrypts a SealedSecret. Returns a fresh byte[] owned by the caller,
     * who must {@code Arrays.fill} it after use.
     *
     * <p>Throws if the version is unknown, the AES key cannot be unwrapped (wrong
     * recipient or corruption), or the GCM tag does not verify (tamper detection).
     */
    public static byte[] decrypt(SealedSecret sealed, PrivateKey recipientPrivateKey)
            throws GeneralSecurityException {

        if (sealed.version() == SealedSecret.VERSION_2) {
            throw new GeneralSecurityException("SealedSecret version 2 needs the recipient's ML-KEM private key as well, "
                    + "use decrypt(sealed, rsaPrivateKey, kemPrivateKey)");
        }
        if (sealed.version() != SealedSecret.VERSION_1) {
            throw new GeneralSecurityException("Unsupported SealedSecret version: " + sealed.version());
        }

        // 1. Unwrap the AES key with the recipient's RSA private key.
        Cipher rsa = Cipher.getInstance(RSA_TRANSFORM);
        rsa.init(Cipher.DECRYPT_MODE, recipientPrivateKey, OAEP_PARAMS);
        byte[] aesKeyBytes = rsa.doFinal(sealed.wrappedAesKey());
        try {
            SecretKey aesKey = new SecretKeySpec(aesKeyBytes, "AES");

            // 2. AES-GCM-decrypt the ciphertext; the tag is appended at the end (JCE convention).
            Cipher aes = Cipher.getInstance(AES_TRANSFORM);
            aes.init(Cipher.DECRYPT_MODE, aesKey, new GCMParameterSpec(GCM_TAG_BITS, sealed.gcmIv()));
            return aes.doFinal(sealed.ciphertextWithTag());
        } finally {
            Arrays.fill(aesKeyBytes, (byte) 0);
        }
    }

    /**
     * Hybrid post-quantum encryption, {@link SealedSecret#VERSION_2}.
     *
     * <ol>
     *   <li>a fresh 32-byte RSA share, wrapped under {@code rsaPublicKey} with RSA-OAEP-SHA-256;</li>
     *   <li>a 32-byte ML-KEM share, encapsulated under {@code kemPublicKey};</li>
     *   <li>AES-256 key = SHA3-256(label, ML-KEM share, RSA share, ML-KEM ciphertext, wrapped RSA share), each part
     *       length-prefixed - both shares and both ciphertexts are bound into the key;</li>
     *   <li>AES-256-GCM over the plaintext with a random 96-bit IV.</li>
     * </ol>
     *
     * <p>The plaintext buffer is NOT zeroed by this method; the caller owns it.
     */
    public static SealedSecret encryptHybrid(byte[] plaintext, PublicKey rsaPublicKey, PublicKey kemPublicKey)
            throws GeneralSecurityException {

        byte[] rsaShare = new byte[RSA_SHARE_LEN];
        RNG.nextBytes(rsaShare);
        byte[] kemShare = null;
        byte[] aesKeyBytes = null;
        try {
            Cipher rsa = Cipher.getInstance(RSA_TRANSFORM);
            rsa.init(Cipher.ENCRYPT_MODE, rsaPublicKey, OAEP_PARAMS, RNG);
            byte[] wrappedRsaShare = rsa.doFinal(rsaShare);

            KEM.Encapsulated encapsulated = KEM.getInstance(KEM_ALGORITHM).newEncapsulator(kemPublicKey, RNG).encapsulate();
            kemShare = extractable(encapsulated.key().getEncoded());
            byte[] kemCiphertext = encapsulated.encapsulation();

            aesKeyBytes = deriveV2Key(kemShare, rsaShare, kemCiphertext, wrappedRsaShare);

            byte[] iv = new byte[GCM_IV_LEN];
            RNG.nextBytes(iv);
            Cipher aes = Cipher.getInstance(AES_TRANSFORM);
            aes.init(Cipher.ENCRYPT_MODE, new SecretKeySpec(aesKeyBytes, "AES"), new GCMParameterSpec(GCM_TAG_BITS, iv));
            byte[] ciphertextWithTag = aes.doFinal(plaintext);

            return new SealedSecret(SealedSecret.VERSION_2, wrappedRsaShare, iv, ciphertextWithTag, kemCiphertext);
        } finally {
            wipe(rsaShare, kemShare, aesKeyBytes);
        }
    }

    /**
     * Decrypts either version: version 1 needs only {@code rsaPrivateKey}, version 2 needs both keys.
     * Returns a fresh byte[] owned by the caller, who must {@code Arrays.fill} it after use.
     *
     * <p>A version 2 payload under another recipient's keys fails on the RSA unwrap or on the GCM tag -
     * ML-KEM decapsulation of a foreign ciphertext does not throw, it yields a different share.
     */
    public static byte[] decrypt(SealedSecret sealed, PrivateKey rsaPrivateKey, @Nullable PrivateKey kemPrivateKey)
            throws GeneralSecurityException {

        if (sealed.version() == SealedSecret.VERSION_1) {
            return decrypt(sealed, rsaPrivateKey);
        }
        if (sealed.version() != SealedSecret.VERSION_2) {
            throw new GeneralSecurityException("Unsupported SealedSecret version: " + sealed.version());
        }
        if (kemPrivateKey == null) {
            throw new GeneralSecurityException("SealedSecret version 2 needs the recipient's ML-KEM private key");
        }

        byte[] rsaShare = null;
        byte[] kemShare = null;
        byte[] aesKeyBytes = null;
        try {
            Cipher rsa = Cipher.getInstance(RSA_TRANSFORM);
            rsa.init(Cipher.DECRYPT_MODE, rsaPrivateKey, OAEP_PARAMS);
            rsaShare = rsa.doFinal(sealed.wrappedAesKey());
            if (rsaShare.length != RSA_SHARE_LEN) {
                throw new GeneralSecurityException("Bad RSA share length: " + rsaShare.length);
            }

            kemShare = extractable(KEM.getInstance(KEM_ALGORITHM).newDecapsulator(kemPrivateKey)
                    .decapsulate(sealed.kemCiphertext()).getEncoded());

            aesKeyBytes = deriveV2Key(kemShare, rsaShare, sealed.kemCiphertext(), sealed.wrappedAesKey());

            Cipher aes = Cipher.getInstance(AES_TRANSFORM);
            aes.init(Cipher.DECRYPT_MODE, new SecretKeySpec(aesKeyBytes, "AES"), new GCMParameterSpec(GCM_TAG_BITS, sealed.gcmIv()));
            return aes.doFinal(sealed.ciphertextWithTag());
        } finally {
            wipe(rsaShare, kemShare, aesKeyBytes);
        }
    }

    private static byte[] deriveV2Key(byte[] kemShare, byte[] rsaShare, byte[] kemCiphertext, byte[] wrappedRsaShare)
            throws GeneralSecurityException {
        MessageDigest md = MessageDigest.getInstance(KDF_DIGEST);
        md.update(V2_LABEL);
        updateWithLength(md, kemShare);
        updateWithLength(md, rsaShare);
        updateWithLength(md, kemCiphertext);
        updateWithLength(md, wrappedRsaShare);
        return md.digest();
    }

    private static void updateWithLength(MessageDigest md, byte[] part) {
        md.update(ByteBuffer.allocate(4).putInt(part.length).array());
        md.update(part);
    }

    private static byte[] extractable(@Nullable byte[] sharedSecret) throws GeneralSecurityException {
        if (sharedSecret == null) {
            throw new GeneralSecurityException("The ML-KEM provider returned a non-extractable shared secret");
        }
        return sharedSecret;
    }

    private static void wipe(@Nullable byte[]... buffers) {
        for (byte[] b : buffers) {
            if (b != null) {
                Arrays.fill(b, (byte) 0);
            }
        }
    }
}
