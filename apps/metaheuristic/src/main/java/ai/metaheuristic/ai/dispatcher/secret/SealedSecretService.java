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

package ai.metaheuristic.ai.dispatcher.secret;

import ai.metaheuristic.ai.Consts;
import ai.metaheuristic.ai.dispatcher.processor.security.ProcessorKeyResolver;
import ai.metaheuristic.ai.dispatcher.vault.VaultService;
import ai.metaheuristic.commons.security.AsymmetricEncryptor;
import ai.metaheuristic.commons.security.SealedSecret;
import ai.metaheuristic.commons.security.SealedSecretCodec;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.jspecify.annotations.Nullable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Service;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.PublicKey;
import java.util.Arrays;
import java.util.Base64;
import java.util.HexFormat;
import java.util.Optional;
import java.util.concurrent.TimeUnit;

/**
 * Non-transactional orchestrator for the per-task sealed-secret endpoint.
 *
 * <p>For an authenticated Processor request asking for {@code (companyId, keyCode)}:
 * <ol>
 *   <li>Resolve the Processor's RSA public key from {@link ProcessorKeyResolver}.
 *       Absent → {@link Outcome#processorNotEnrolled()}.</li>
 *   <li>Read the plaintext from Vault via {@link VaultService#getKeyBytes(long, String)}.
 *       Absent → {@link Outcome#vaultEntryMissing()}.</li>
 *   <li>Hybrid-seal under the Processor's public key via
 *       {@link AsymmetricEncryptor#encrypt(byte[], PublicKey)}.</li>
 *   <li>Base64-encode the wire bytes, fingerprint the plaintext (SHA-256 hex),
 *       zero the plaintext buffer, and return.</li>
 * </ol>
 *
 * <p>Error-code prefix: {@code 0664.} is unique to this class per project
 * convention; suffixes distinguish scenarios.
 *
 * @author Sergio Lissner
 */
@Service
@Profile("dispatcher")
@Slf4j
@RequiredArgsConstructor(onConstructor_={@Autowired})
public class SealedSecretService {

    /** Default TTL backstop. Signal-bus invalidation is the primary mechanism. */
    private static final long DEFAULT_TTL_MILLIS = TimeUnit.HOURS.toMillis(1);

    private final VaultService vaultService;
    private final ProcessorKeyResolver processorKeyResolver;

    /** Outcome of a sealed-secret request. Either a {@link #payload} or a reason. */
    public record Outcome(
        @Nullable SealedPayload payload,
        Reason reason
    ) {
        public enum Reason {
            OK,
            PROCESSOR_NOT_ENROLLED,    // 404 — Stage 4 prerequisite not satisfied
            VAULT_LOCKED,              // 423 - the company's Vault is locked in dispatcher memory
            VAULT_ENTRY_MISSING,       // 410 — Vault has no entry for (companyId, keyCode)
            INTERNAL_ERROR             // 500 — seal/decode failed unexpectedly
        }
        public static Outcome ok(SealedPayload p) { return new Outcome(p, Reason.OK); }
        public static Outcome processorNotEnrolled() { return new Outcome(null, Reason.PROCESSOR_NOT_ENROLLED); }
        public static Outcome vaultEntryMissing() { return new Outcome(null, Reason.VAULT_ENTRY_MISSING); }
        public static Outcome vaultLocked() { return new Outcome(null, Reason.VAULT_LOCKED); }
        public static Outcome internalError() { return new Outcome(null, Reason.INTERNAL_ERROR); }
    }

    /** Sealed-payload bundle returned in the 200 response. */
    public record SealedPayload(
        String sealed,
        String fingerprint,
        long issuedOn,
        long notAfter
    ) {}

    /**
     * Resolve, seal, and return one Vault entry for the requesting Processor.
     *
     * @param processorId authenticated Processor id (resolved upstream by the controller).
     * @param companyId   ownership anchor for the Vault lookup.
     * @param taskCompanyId company that owns the task's ExecContext. The Vault actually read is chosen by
     *                    {@link VaultKeyPriorityUtils#vaultCompanyIdFor}: the management company's Vault
     *                    wins whenever it holds {@code keyCode}.
     * @param keyCode     Vault entry code.
     * @return an {@link Outcome} carrying either the sealed payload or a reason.
     */
    public Outcome sealFor(long processorId, long taskCompanyId, String keyCode) {
        Optional<ProcessorKeyResolver.ProcessorPublicKeys> keysOpt = processorKeyResolver.keysFor(processorId);
        if (keysOpt.isEmpty()) {
            log.info("0664.010 Processor {} has no publicKeySpki on file yet — answering processorNotEnrolled", processorId);
            return Outcome.processorNotEnrolled();
        }
        PublicKey pubKey = keysOpt.get().rsa();
        // ML-KEM public key of the Processor; null only for a Processor that predates the hybrid v2 sealing
        PublicKey kemPubKey = keysOpt.get().kem();

        // The management company's Vault has priority over the task company's own Vault for the same keyCode.
        // Everything below works against the Vault that answers, so it is resolved here and named companyId.
        final long companyId = VaultKeyPriorityUtils.vaultCompanyIdFor(
            taskCompanyId, keyCode, Consts.MANAGEMENT_COMPANY_ID,
            vaultService::isOpened, vaultService::hasVault,
            (id, code) -> vaultService.getKeyBytes(id, code).map(b -> { Arrays.fill(b, (byte) 0); return true; }).orElse(false));

        // A locked Vault and a Vault without this entry both make getKeyBytes answer empty, but they are
        // opposite conditions: a lock clears when an operator unlocks, a missing entry never clears by itself.
        // Collapsing them gave both the same free retry downstream, which turned the permanent case into an
        // unbounded livelock - the Task never spent a try, so it never reached ERROR and nobody was told.
        // Ask about the lock first, so the two arrive at the execution gate as different reasons.
        if (!vaultService.isOpened(companyId)) {
            log.info("0664.015 Vault is locked for companyId={} - answering vaultLocked (keyCode={})", companyId, keyCode);
            return Outcome.vaultLocked();
        }

        Optional<byte[]> plainOpt = vaultService.getKeyBytes(companyId, keyCode);
        if (plainOpt.isEmpty()) {
            log.info("0664.020 Vault has no entry for companyId={}, keyCode={} — answering vaultEntryMissing", companyId, keyCode);
            return Outcome.vaultEntryMissing();
        }
        byte[] plaintext = plainOpt.get();
        try {
            final SealedSecret sealed;
            if (kemPubKey != null) {
                sealed = AsymmetricEncryptor.encryptHybrid(plaintext, pubKey, kemPubKey);
            } else {
                log.info("0664.040 Processor {} sent no ML-KEM key (it predates hybrid sealing) - sealing keyCode={} with RSA only (v1)",
                    processorId, keyCode);
                sealed = AsymmetricEncryptor.encrypt(plaintext, pubKey);
            }
            byte[] wire = SealedSecretCodec.toBytes(sealed);
            String sealedB64 = Base64.getEncoder().encodeToString(wire);
            String fingerprint = sha256Hex(plaintext);

            long now = System.currentTimeMillis();
            long notAfter = now + DEFAULT_TTL_MILLIS;
            return Outcome.ok(new SealedPayload(sealedB64, fingerprint, now, notAfter));
        } catch (Exception e) {
            log.error("0664.030 Failed to seal entry for companyId={}, keyCode={}: {}", companyId, keyCode, e.getMessage(), e);
            return Outcome.internalError();
        } finally {
            // Zero the plaintext buffer the moment we're done. The caller (VaultService.getKeyBytes)
            // returned a fresh copy that we own per its contract.
            Arrays.fill(plaintext, (byte) 0);
        }
    }

    private static String sha256Hex(byte[] data) throws NoSuchAlgorithmException {
        MessageDigest md = MessageDigest.getInstance("SHA-256");
        return HexFormat.of().formatHex(md.digest(data));
    }

    // Charset reference kept for future signed-AAD use (not load-bearing right now).
    @SuppressWarnings("unused")
    private static final java.nio.charset.Charset UTF8 = StandardCharsets.UTF_8;
}
