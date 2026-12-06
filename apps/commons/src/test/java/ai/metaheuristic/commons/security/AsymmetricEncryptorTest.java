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

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.parallel.Execution;

import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.KeyPair;
import java.security.SecureRandom;
import java.security.spec.InvalidKeySpecException;

import static org.junit.jupiter.api.Assertions.*;
import static org.junit.jupiter.api.parallel.ExecutionMode.CONCURRENT;

/**
 * Round-trip, tamper, and wrong-key tests for {@link AsymmetricEncryptor}.
 *
 * @author Sergio Lissner
 */
@Execution(CONCURRENT)
class AsymmetricEncryptorTest {

    @Test
    void test_encryptDecrypt_roundTrip() throws Exception {
        CreateKeys ck = new CreateKeys(2048);
        byte[] plaintext = "sk-test-secret-12345".getBytes(StandardCharsets.UTF_8);

        SealedSecret sealed = AsymmetricEncryptor.encrypt(plaintext, ck.getPublicKey());
        byte[] recovered = AsymmetricEncryptor.decrypt(sealed, ck.getPrivateKey());

        assertArrayEquals(plaintext, recovered);
    }

    @Test
    void test_encryptDecrypt_longPayload() throws Exception {
        CreateKeys ck = new CreateKeys(2048);
        byte[] plaintext = new byte[4096];
        new SecureRandom().nextBytes(plaintext);

        SealedSecret sealed = AsymmetricEncryptor.encrypt(plaintext, ck.getPublicKey());
        byte[] recovered = AsymmetricEncryptor.decrypt(sealed, ck.getPrivateKey());

        assertArrayEquals(plaintext, recovered);
    }

    @Test
    void test_decrypt_tamperedCiphertext_throws() throws Exception {
        CreateKeys ck = new CreateKeys(2048);
        byte[] plaintext = "abc".getBytes(StandardCharsets.UTF_8);

        SealedSecret sealed = AsymmetricEncryptor.encrypt(plaintext, ck.getPublicKey());
        sealed.ciphertextWithTag()[0] ^= 0x01;

        assertThrows(GeneralSecurityException.class,
            () -> AsymmetricEncryptor.decrypt(sealed, ck.getPrivateKey()));
    }

    @Test
    void test_decrypt_wrongKey_throws() throws Exception {
        CreateKeys alice = new CreateKeys(2048);
        CreateKeys bob = new CreateKeys(2048);

        byte[] plaintext = "abc".getBytes(StandardCharsets.UTF_8);
        SealedSecret sealed = AsymmetricEncryptor.encrypt(plaintext, alice.getPublicKey());

        assertThrows(GeneralSecurityException.class,
            () -> AsymmetricEncryptor.decrypt(sealed, bob.getPrivateKey()));
    }

    // ---- version 2: hybrid RSA-OAEP + ML-KEM ----

    @Test
    void test_hybrid_roundTrip() throws Exception {
        CreateKeys rsa = new CreateKeys(3072);
        KeyPair kem = KemKeys.generate();
        byte[] plaintext = "sk-test-secret-12345".getBytes(StandardCharsets.UTF_8);

        SealedSecret sealed = AsymmetricEncryptor.encryptHybrid(plaintext, rsa.getPublicKey(), kem.getPublic());

        assertEquals(SealedSecret.VERSION_2, sealed.version());
        assertEquals(384, sealed.wrappedAesKey().length, "RSA-3072 wraps into a 384-byte block");
        assertEquals(1568, sealed.kemCiphertext().length, "ML-KEM-1024 encapsulation is 1568 bytes");
        assertArrayEquals(plaintext, AsymmetricEncryptor.decrypt(sealed, rsa.getPrivateKey(), kem.getPrivate()));
    }

    @Test
    void test_hybrid_longPayload() throws Exception {
        CreateKeys rsa = new CreateKeys(3072);
        KeyPair kem = KemKeys.generate();
        byte[] plaintext = new byte[4096];
        new SecureRandom().nextBytes(plaintext);

        SealedSecret sealed = AsymmetricEncryptor.encryptHybrid(plaintext, rsa.getPublicKey(), kem.getPublic());

        assertArrayEquals(plaintext, AsymmetricEncryptor.decrypt(sealed, rsa.getPrivateKey(), kem.getPrivate()));
    }

    @Test
    void test_hybrid_wrongKemKey_throws() throws Exception {
        CreateKeys rsa = new CreateKeys(3072);
        KeyPair kem = KemKeys.generate();
        KeyPair otherKem = KemKeys.generate();
        SealedSecret sealed = AsymmetricEncryptor.encryptHybrid("abc".getBytes(StandardCharsets.UTF_8), rsa.getPublicKey(), kem.getPublic());

        // the RSA share alone must not open it: the ML-KEM share is half of the key
        assertThrows(GeneralSecurityException.class,
            () -> AsymmetricEncryptor.decrypt(sealed, rsa.getPrivateKey(), otherKem.getPrivate()));
    }

    @Test
    void test_hybrid_wrongRsaKey_throws() throws Exception {
        CreateKeys rsa = new CreateKeys(3072);
        CreateKeys otherRsa = new CreateKeys(3072);
        KeyPair kem = KemKeys.generate();
        SealedSecret sealed = AsymmetricEncryptor.encryptHybrid("abc".getBytes(StandardCharsets.UTF_8), rsa.getPublicKey(), kem.getPublic());

        // the ML-KEM share alone must not open it either
        assertThrows(GeneralSecurityException.class,
            () -> AsymmetricEncryptor.decrypt(sealed, otherRsa.getPrivateKey(), kem.getPrivate()));
    }

    @Test
    void test_hybrid_tamperedKemCiphertext_throws() throws Exception {
        CreateKeys rsa = new CreateKeys(3072);
        KeyPair kem = KemKeys.generate();
        SealedSecret sealed = AsymmetricEncryptor.encryptHybrid("abc".getBytes(StandardCharsets.UTF_8), rsa.getPublicKey(), kem.getPublic());
        sealed.kemCiphertext()[0] ^= 0x01;

        assertThrows(GeneralSecurityException.class,
            () -> AsymmetricEncryptor.decrypt(sealed, rsa.getPrivateKey(), kem.getPrivate()));
    }

    @Test
    void test_hybrid_tamperedCiphertext_throws() throws Exception {
        CreateKeys rsa = new CreateKeys(3072);
        KeyPair kem = KemKeys.generate();
        SealedSecret sealed = AsymmetricEncryptor.encryptHybrid("abc".getBytes(StandardCharsets.UTF_8), rsa.getPublicKey(), kem.getPublic());
        sealed.ciphertextWithTag()[0] ^= 0x01;

        assertThrows(GeneralSecurityException.class,
            () -> AsymmetricEncryptor.decrypt(sealed, rsa.getPrivateKey(), kem.getPrivate()));
    }

    @Test
    void test_hybrid_withoutKemPrivateKey_throws() throws Exception {
        CreateKeys rsa = new CreateKeys(3072);
        KeyPair kem = KemKeys.generate();
        SealedSecret sealed = AsymmetricEncryptor.encryptHybrid("abc".getBytes(StandardCharsets.UTF_8), rsa.getPublicKey(), kem.getPublic());

        assertThrows(GeneralSecurityException.class,
            () -> AsymmetricEncryptor.decrypt(sealed, rsa.getPrivateKey(), null));
        assertThrows(GeneralSecurityException.class,
            () -> AsymmetricEncryptor.decrypt(sealed, rsa.getPrivateKey()));
    }

    @Test
    void test_v1_stillDecryptsThroughHybridEntryPoint() throws Exception {
        // a v1 payload from a Dispatcher that predates v2 opens with the RSA key alone
        CreateKeys rsa = new CreateKeys(3072);
        KeyPair kem = KemKeys.generate();
        byte[] plaintext = "abc".getBytes(StandardCharsets.UTF_8);
        SealedSecret sealed = AsymmetricEncryptor.encrypt(plaintext, rsa.getPublicKey());

        assertEquals(SealedSecret.VERSION_1, sealed.version());
        assertArrayEquals(plaintext, AsymmetricEncryptor.decrypt(sealed, rsa.getPrivateKey(), kem.getPrivate()));
        assertArrayEquals(plaintext, AsymmetricEncryptor.decrypt(sealed, rsa.getPrivateKey(), null));
    }

    @Test
    void test_kemKeys_decodePublicKey_roundTrip_andRefusesRsa() throws Exception {
        KeyPair kem = KemKeys.generate();
        assertArrayEquals(kem.getPublic().getEncoded(), KemKeys.decodePublicKey(kem.getPublic().getEncoded()).getEncoded());

        CreateKeys rsa = new CreateKeys(3072);
        assertThrows(InvalidKeySpecException.class, () -> KemKeys.decodePublicKey(rsa.getPublicKey().getEncoded()));
    }
}
