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

package ai.metaheuristic.ai.dispatcher.processor.security;

import ai.metaheuristic.ai.dispatcher.beans.Processor;
import ai.metaheuristic.ai.dispatcher.processor.ProcessorCache;
import ai.metaheuristic.ai.processor.security.ProcessorKeyPair;
import ai.metaheuristic.ai.yaml.processor_status.ProcessorStatusYaml;
import ai.metaheuristic.commons.security.AsymmetricEncryptor;
import ai.metaheuristic.commons.security.CreateKeys;
import ai.metaheuristic.commons.security.KemKeys;
import ai.metaheuristic.commons.security.SealedSecret;
import ai.metaheuristic.commons.security.SealedSecretCodec;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.parallel.Execution;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.Base64;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;
import static org.junit.jupiter.api.parallel.ExecutionMode.CONCURRENT;

/**
 * {@link ProcessorKeyResolver#keysFor} with the Processor's ML-KEM key next to its RSA key, against an in-memory
 * {@link ProcessorCache} seeded through its own {@code save}. Assertions are on the keys the resolver decoded and on
 * what they open - never on the cache.
 */
@Execution(CONCURRENT)
class ProcessorKeyResolverHybridTest {

    private static final long PROCESSOR_ID = 42L;

    /** A real, if simple, ProcessorCache: what is saved is what is found. */
    static class InMemoryProcessorCache extends ProcessorCache {
        private final Map<Long, Processor> processors = new HashMap<>();

        InMemoryProcessorCache() {
            super(null);
        }

        @Override
        public Processor save(Processor processor) {
            processors.put(processor.id, processor);
            return processor;
        }

        @Override
        public @Nullable Processor findById(Long id) {
            return processors.get(id);
        }
    }

    @Test
    void test_processorWithBothKeys_endToEnd_hybridRoundTrip() throws Exception {
        // Processor side: the keypairs, encoded as ProcessorService puts them on the keep-alive
        ProcessorKeyPair kp = new ProcessorKeyPair();
        kp.init();
        InMemoryProcessorCache cache = new InMemoryProcessorCache();
        cache.save(processor(b64(kp.getPublicKeySpki()), sha256Hex(kp.getPublicKeySpki()), b64(kp.getKemPublicKeySpki())));

        ProcessorKeyResolver.ProcessorPublicKeys keys = new ProcessorKeyResolver(cache).keysFor(PROCESSOR_ID).orElseThrow();
        assertArrayEquals(kp.getPublicKeySpki(), keys.rsa().getEncoded());
        assertNotNull(keys.kem());
        assertArrayEquals(kp.getKemPublicKeySpki(), keys.kem().getEncoded());

        // Dispatcher seals under the resolved keys, the Processor opens with its in-memory private keys
        byte[] plaintext = "hybrid end-to-end secret".getBytes(StandardCharsets.UTF_8);
        byte[] wire = SealedSecretCodec.toBytes(AsymmetricEncryptor.encryptHybrid(plaintext, keys.rsa(), keys.kem()));
        SealedSecret sealed = SealedSecretCodec.fromBytes(wire);
        assertEquals(SealedSecret.VERSION_2, sealed.version());
        assertArrayEquals(plaintext, AsymmetricEncryptor.decrypt(sealed, kp.getPrivateKey(), kp.getKemPrivateKey()));
    }

    @Test
    void test_processorWithRsaOnly_hasNoKemKey() throws Exception {
        // a Processor that predates the ML-KEM key
        CreateKeys rsa = new CreateKeys(2048);
        byte[] spki = rsa.getPublicKey().getEncoded();
        InMemoryProcessorCache cache = new InMemoryProcessorCache();
        cache.save(processor(b64(spki), sha256Hex(spki), null));

        ProcessorKeyResolver resolver = new ProcessorKeyResolver(cache);
        ProcessorKeyResolver.ProcessorPublicKeys keys = resolver.keysFor(PROCESSOR_ID).orElseThrow();

        assertArrayEquals(spki, keys.rsa().getEncoded());
        assertNull(keys.kem());
        assertArrayEquals(spki, resolver.publicKeyFor(PROCESSOR_ID).orElseThrow().getEncoded());
    }

    @Test
    void test_undecodableKemKey_isNotDowngradedToRsaOnly() throws Exception {
        CreateKeys rsa = new CreateKeys(3072);
        byte[] spki = rsa.getPublicKey().getEncoded();
        InMemoryProcessorCache cache = new InMemoryProcessorCache();
        // an RSA SPKI where the ML-KEM one belongs: decodes as SPKI, but is not ML-KEM
        cache.save(processor(b64(spki), sha256Hex(spki), b64(spki)));

        ProcessorKeyResolver resolver = new ProcessorKeyResolver(cache);

        assertTrue(resolver.keysFor(PROCESSOR_ID).isEmpty());
        assertTrue(resolver.publicKeyFor(PROCESSOR_ID).isEmpty());
    }

    @Test
    void test_kemKeyChange_isPickedUp_evenWithTheSameRsaFingerprint() throws Exception {
        CreateKeys rsa = new CreateKeys(3072);
        byte[] spki = rsa.getPublicKey().getEncoded();
        byte[] kem1 = KemKeys.generate().getPublic().getEncoded();
        byte[] kem2 = KemKeys.generate().getPublic().getEncoded();
        InMemoryProcessorCache cache = new InMemoryProcessorCache();
        ProcessorKeyResolver resolver = new ProcessorKeyResolver(cache);

        cache.save(processor(b64(spki), sha256Hex(spki), b64(kem1)));
        assertArrayEquals(kem1, resolver.keysFor(PROCESSOR_ID).orElseThrow().kem().getEncoded());

        cache.save(processor(b64(spki), sha256Hex(spki), b64(kem2)));
        assertArrayEquals(kem2, resolver.keysFor(PROCESSOR_ID).orElseThrow().kem().getEncoded());
    }

    // ---- helpers -----------------------------------------------------------

    private static Processor processor(String spkiB64, String fp, @Nullable String kemSpkiB64) {
        Processor p = new Processor();
        p.id = PROCESSOR_ID;
        ProcessorStatusYaml psy = new ProcessorStatusYaml();
        psy.sessionId = "sess";
        psy.sessionCreatedOn = 0L;
        psy.ip = "0.0.0.0";
        psy.host = "h";
        psy.schedule = "";
        psy.logDownloadable = false;
        psy.taskParamsVersion = 0;
        psy.currDir = ".";
        psy.publicKeySpki = spkiB64;
        psy.keyFingerprint = fp;
        psy.kemPublicKeySpki = kemSpkiB64;
        p.updateParams(psy);
        return p;
    }

    private static String b64(byte[] data) {
        return Base64.getEncoder().encodeToString(data);
    }

    private static String sha256Hex(byte[] data) throws Exception {
        return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(data));
    }
}
