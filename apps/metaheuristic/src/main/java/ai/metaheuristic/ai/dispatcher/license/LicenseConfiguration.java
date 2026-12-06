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

package ai.metaheuristic.ai.dispatcher.license;

import ai.metaheuristic.ai.Globals;
import ai.metaheuristic.commons.S;
import ai.metaheuristic.commons.spi.license.LicenseVerificationKeys;
import ai.metaheuristic.api.data.license.LicenseClaims;
import ai.metaheuristic.commons.spi.license.LicenseAggregate;
import ai.metaheuristic.commons.spi.license.LicenseState;
import ai.metaheuristic.commons.spi.license.LicenseVerificationResult;
import ai.metaheuristic.commons.spi.license.SignedFileLicenseSource;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;

import java.util.List;
import java.time.Clock;
import java.time.Instant;

/**
 * The whole Spring surface of the offline license backend: four suppliers and one bean.
 *
 * <p>The verify core is Spring-less by construction, so this class owns no verification logic of
 * its own — it supplies where the tokens come from, what time it is, which deployment we are on,
 * and who we are. Everything else lives in {@code ai.metaheuristic.commons.spi.license}.
 *
 * <p>❗ <b>A licence-manager profile is REQUIRED.</b> Every {@code *-lm} backend declares itself
 * POSITIVELY, exactly as the storage backends do — {@code internal-lm} here, {@code aws-lm} for
 * AWS, and {@code mh-test-lm} for this module's test harness. A dispatcher started
 * with none of them has no {@code LicenseSource} and FAILS TO START. That is the point: running
 * unlicensed is not a state this application has, and a licence you can switch off by deleting a
 * profile name is not a licence.
 *
 * <p>❗ The expression is positive on purpose. An earlier attempt used {@code !aws-lm & !test},
 * which made every new backend an edit to every existing annotation and buried the list of what
 * exists inside a pile of negations. Adding a backend must be additive: declare its own profile,
 * add its own configuration class, touch nothing here.
 *
 * <p>The bean is typed {@code SignedFileLicenseSource} rather than {@code LicenseSource} so the
 * admin projection can reach {@code currentResult()} for the per-license breakdown. Gates inject
 * the interface and stay backend-blind; only the status page, which exists to report which backend
 * is active, knows the difference.
 *
 * <p>Error code prefix: {@code 01.266.} (unique to this class).
 *
 * @author Serge
 */
@Configuration
@Profile("dispatcher & internal-lm")
@Slf4j
@RequiredArgsConstructor(onConstructor_ = {@Autowired})
public class LicenseConfiguration {

    private final Globals globals;
    private final LicenseTokenSupplier licenseTokenSupplier;
    private final LicenseInstallationService licenseInstallationService;
    private final DeploymentValuesResolverHolder deploymentValuesResolverHolder;

    @Bean
    public SignedFileLicenseSource licenseSource() {
        log.info("Initializing the internal (offline signed-file) license manager, dir: {}, cache TTL: {}",
                licenseTokenSupplier.licenseDir(), globals.license.cacheTtl);
        // ! The verification key comes from mh.key-store.license.public-key, NOT from a compiled-in
        // constant. Deliberate: this product's value is S3 compliance mode, which is protected
        // structurally (the S3 beans require the aws-lm profile, so there is no check to remove) and
        // cannot be forged, since it needs a real Object Lock bucket in a real AWS account. Desktop
        // piracy is therefore not what this key defends against, and a property buys rotation
        // without a binary release.
        // ! It is a SEPARATE property from mh.publicKeyStore, which holds function-signature keys:
        // one array for both would let a 'code' collision promote one kind of trust anchor to the other.
        // ❗ An installation with no key material CANNOT verify anything: LicenseVerificationKeys
        // builds a resolver that answers to no kid, and every licence - correctly signed or not -
        // is refused NO_VERIFICATION_KEY. Said at startup because the alternative is finding out
        // by installing a licence and being told the licence is at fault. Nothing else here
        // reports it: the dispatcher starts, serves, and looks entirely healthy.
        // Two independent keys since ML-DSA: the EC key verifies every ES256 licence (kid mh-lm-1), the
        // ML-DSA-87 key the post-quantum ones (kid mh-lm-2). Only when NEITHER is set can nothing verify.
        if (S.b(globals.keyStore.license.publicKey) && S.b(globals.keyStore.license.mlDsaPublicKey)) {
            log.error("01.266.010 mh.key-store.license.public-key isn't configured. NO license can "
                    + "be verified on this installation - every licence, however it was signed, is "
                    + "refused with the state NO_VERIFICATION_KEY and every licensed capability "
                    + "stays off. Configure the base64 X.509 EC P-256 public half of the vendor "
                    + "signing key (mh.key-store.license.public-key, ES256 licences) and/or the "
                    + "ML-DSA-87 one (mh.key-store.license.ml-dsa-public-key, post-quantum licences).");
        }

        final SignedFileLicenseSource source = new SignedFileLicenseSource(
                licenseTokenSupplier::tokens,
                LicenseVerificationKeys.resolver(globals.keyStore.license.publicKey, globals.keyStore.license.mlDsaPublicKey),
                () -> Instant.now(Clock.systemUTC()),
                deploymentValuesResolverHolder::current,
                licenseInstallationService::installationId,
                globals.license.cacheTtl);

        reportLicenses(source);
        return source;
    }

    /**
     * Says at boot what the dispatcher made of the licenses it found.
     *
     * <p>The verify core is Spring-less and reports by RETURN VALUE: a refused license is a state
     * in {@link LicenseVerificationResult}, never an exception and never a log line. Nothing in
     * {@code ai.metaheuristic.commons.spi.license} owns a logger, deliberately. The consequence was
     * that a license which reads fine and then fails verification produced no server-side trace at
     * all - a wrong kid, an expired token, a foreign installation id and a mismatched database all
     * looked identical from the log, which is to say invisible. The only place the state surfaced
     * was the admin UI, which is no help to anyone reading a startup log or a support bundle.
     *
     * <p>Closed here rather than inside the core: the core stays logger-free, and this is the one
     * place that both owns the source and runs exactly once at startup.
     *
     * <p>One line per license so a SET can be read, plus one for the folded entitlement. Grants are
     * printed only for a VALID license - listing the claims of a refused token invites reading them
     * as though they were in force.
     */
    private static void reportLicenses(SignedFileLicenseSource source) {
        final LicenseAggregate aggregate = source.currentResult();
        final List<LicenseVerificationResult> licenses = aggregate.licenses();
        if (licenses.isEmpty()) {
            log.info("No license is installed. Every licensed capability is off until one is.");
            return;
        }
        for (LicenseVerificationResult r : licenses) {
            final LicenseClaims c = r.claims();
            if (r.state()==LicenseState.VALID && c!=null) {
                log.info("License '{}' ({}): {}, exp: {}, capabilities: {}, databases: {}, storages: {}",
                        c.licensee, c.edition, r.state(), c.exp, c.capabilities, c.databases, c.storages);
            }
            else if (c!=null) {
                log.warn("License '{}' ({}): {} - it grants nothing", c.licensee, c.edition, r.state());
            }
            else {
                // unparseable: no claims to name it by, so a token prefix is the only handle there is.
                log.warn("License [{}...]: {} - it couldn't be parsed and grants nothing",
                        r.token().substring(0, Math.min(16, r.token().length())), r.state());
            }
        }
        log.info("Effective entitlement: {}, capabilities: {}, databases: {}, storages: {}, coverage ends: {}",
                aggregate.state(), aggregate.capabilities(), aggregate.databases(), aggregate.storages(),
                aggregate.expiresAt());
    }

}
