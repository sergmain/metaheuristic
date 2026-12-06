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
import java.security.KeyPair;
import java.util.Arrays;

import static org.junit.jupiter.api.Assertions.*;
import static org.junit.jupiter.api.parallel.ExecutionMode.CONCURRENT;

/**
 * Round-trip and rejection tests for {@link SealedSecretCodec}.
 *
 * @author Sergio Lissner
 */
@Execution(CONCURRENT)
class SealedSecretCodecTest {

    @Test
    void test_codec_roundTrip() throws Exception {
        CreateKeys ck = new CreateKeys(2048);
        SealedSecret a = AsymmetricEncryptor.encrypt("xyz".getBytes(StandardCharsets.UTF_8), ck.getPublicKey());
        byte[] wire = SealedSecretCodec.toBytes(a);
        SealedSecret b = SealedSecretCodec.fromBytes(wire);

        assertEquals(a.version(), b.version());
        assertArrayEquals(a.wrappedAesKey(), b.wrappedAesKey());
        assertArrayEquals(a.gcmIv(), b.gcmIv());
        assertArrayEquals(a.ciphertextWithTag(), b.ciphertextWithTag());
    }

    @Test
    void test_codec_unknownVersion_throws() {
        byte[] wire = new byte[]{(byte) 0xFF, 0, 0};
        assertThrows(IllegalArgumentException.class, () -> SealedSecretCodec.fromBytes(wire));
    }

    @Test
    void test_codec_v1_keepsItsExactLayout() throws Exception {
        // v1 bytes must stay what a Processor that predates v2 can read: no kemCiphertext section
        CreateKeys ck = new CreateKeys(3072);
        SealedSecret a = AsymmetricEncryptor.encrypt("xyz".getBytes(StandardCharsets.UTF_8), ck.getPublicKey());
        byte[] wire = SealedSecretCodec.toBytes(a);

        assertEquals(1 + 2 + a.wrappedAesKey().length + 12 + 4 + a.ciphertextWithTag().length, wire.length);
        assertEquals(0, SealedSecretCodec.fromBytes(wire).kemCiphertext().length);
    }

    @Test
    void test_codec_v2_roundTrip() throws Exception {
        CreateKeys rsa = new CreateKeys(3072);
        KeyPair kem = KemKeys.generate();
        byte[] plaintext = "xyz".getBytes(StandardCharsets.UTF_8);
        SealedSecret a = AsymmetricEncryptor.encryptHybrid(plaintext, rsa.getPublicKey(), kem.getPublic());
        byte[] wire = SealedSecretCodec.toBytes(a);
        SealedSecret b = SealedSecretCodec.fromBytes(wire);

        assertEquals(SealedSecret.VERSION_2, b.version());
        assertArrayEquals(a.wrappedAesKey(), b.wrappedAesKey());
        assertArrayEquals(a.kemCiphertext(), b.kemCiphertext());
        assertArrayEquals(a.gcmIv(), b.gcmIv());
        assertArrayEquals(a.ciphertextWithTag(), b.ciphertextWithTag());
        assertArrayEquals(plaintext, AsymmetricEncryptor.decrypt(b, rsa.getPrivateKey(), kem.getPrivate()));
    }

    @Test
    void test_codec_v2_truncated_throws() throws Exception {
        CreateKeys rsa = new CreateKeys(3072);
        KeyPair kem = KemKeys.generate();
        byte[] wire = SealedSecretCodec.toBytes(
            AsymmetricEncryptor.encryptHybrid("xyz".getBytes(StandardCharsets.UTF_8), rsa.getPublicKey(), kem.getPublic()));
        byte[] cut = Arrays.copyOf(wire, 1 + 2 + 384 + 2 + 100);

        assertThrows(IllegalArgumentException.class, () -> SealedSecretCodec.fromBytes(cut));
    }

    @Test
    void test_codec_v2_withoutKemCiphertext_refused() {
        SealedSecret noKem = new SealedSecret(SealedSecret.VERSION_2, new byte[]{1}, new byte[12], new byte[]{3});
        assertThrows(IllegalArgumentException.class, () -> SealedSecretCodec.toBytes(noKem));

        byte[] wire = new byte[]{SealedSecret.VERSION_2, 0, 1, 7, 0, 0};
        assertThrows(IllegalArgumentException.class, () -> SealedSecretCodec.fromBytes(wire));
    }
}
