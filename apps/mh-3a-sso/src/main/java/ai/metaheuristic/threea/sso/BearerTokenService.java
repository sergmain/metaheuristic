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

package ai.metaheuristic.threea.sso;

import org.jspecify.annotations.Nullable;
import org.springframework.security.oauth2.core.DelegatingOAuth2TokenValidator;
import org.springframework.security.oauth2.jose.jws.MacAlgorithm;
import org.springframework.security.oauth2.jwt.JwsHeader;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtClaimsSet;
import org.springframework.security.oauth2.jwt.JwtEncoder;
import org.springframework.security.oauth2.jwt.JwtEncoderParameters;
import org.springframework.security.oauth2.jwt.JwtException;
import org.springframework.security.oauth2.jwt.JwtIssuerValidator;
import org.springframework.security.oauth2.jwt.JwtTimestampValidator;
import org.springframework.security.oauth2.jwt.NimbusJwtDecoder;
import org.springframework.security.oauth2.jwt.NimbusJwtEncoder;

import javax.crypto.SecretKey;
import javax.crypto.spec.SecretKeySpec;
import java.security.SecureRandom;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;

/**
 * plan 079, item 17: the bearer tokens of SSO sign-ins - JWTs signed (HS256) by Spring Security's JOSE support with a
 * key generated when the Dispatcher starts and kept in memory only. The REST API stays stateless and
 * header-authenticated: no session cookie, no CSRF, no cross-origin cookies between the UI and the Dispatcher.
 *
 * <ul>
 *     <li>a <b>session</b> token ({@value #SESSION_TTL_TEXT}) names the account, its company and the group mapping the
 *     person signed in as;</li>
 *     <li>a <b>selection</b> token ({@value #SELECTION_TTL_TEXT}) lists the mapped groups a person in several of them may
 *     choose from.</li>
 * </ul>
 *
 * <p>A restart invalidates every token - people go through the SSO round-trip again. One Dispatcher; a key shared by
 * several is not part of plan 079.
 */
public final class BearerTokenService {

    public static final Duration SESSION_TTL = Duration.ofHours(1);
    public static final Duration SELECTION_TTL = Duration.ofMinutes(5);
    static final String SESSION_TTL_TEXT = "1 hour";
    static final String SELECTION_TTL_TEXT = "5 minutes";

    static final String ISSUER = "mh-dispatcher";
    static final String CLAIM_USE = "use";
    static final String USE_SESSION = "session";
    static final String USE_SELECTION = "selection";
    static final String CLAIM_COMPANY = "company";
    static final String CLAIM_MAPPING = "mapping";
    static final String CLAIM_PROVIDER = "provider";
    static final String CLAIM_CHOICES = "choices";

    /** What a session token carries: sub = the account id. */
    public record Session(long accountId, long companyUniqueId, long mappingId) {}

    /** One mapped group a person may sign in as. */
    public record Choice(long mappingId, long companyUniqueId, String companyName, String roles) {}

    /** What a selection token carries: sub = the subject (NameID). */
    public record Selection(String subject, long providerId, List<Long> mappingIds) {}

    private final Clock clock;
    private final JwtEncoder encoder;
    private final NimbusJwtDecoder decoder;

    public BearerTokenService(Clock clock) {
        this(clock, newKey());
    }

    BearerTokenService(Clock clock, SecretKey key) {
        this.clock = clock;
        this.encoder = NimbusJwtEncoder.withSecretKey(key).algorithm(MacAlgorithm.HS256).build();
        this.decoder = NimbusJwtDecoder.withSecretKey(key).macAlgorithm(MacAlgorithm.HS256).build();
        final JwtTimestampValidator timestamps = new JwtTimestampValidator(Duration.ZERO);
        timestamps.setClock(clock);
        this.decoder.setJwtValidator(new DelegatingOAuth2TokenValidator<>(timestamps, new JwtIssuerValidator(ISSUER)));
    }

    static SecretKey newKey() {
        final byte[] key = new byte[32];
        new SecureRandom().nextBytes(key);
        return new SecretKeySpec(key, "HmacSHA256");
    }

    public String issueSession(Session session) {
        return encode(USE_SESSION, String.valueOf(session.accountId()), SESSION_TTL,
                Map.of(CLAIM_COMPANY, session.companyUniqueId(), CLAIM_MAPPING, session.mappingId()));
    }

    public String issueSelection(String subject, long providerId, List<Choice> choices) {
        final List<Map<String, Object>> list = choices.stream()
                .map(c -> Map.<String, Object>of("mappingId", c.mappingId(), "companyUniqueId", c.companyUniqueId(),
                        "companyName", c.companyName(), "roles", c.roles()))
                .toList();
        return encode(USE_SELECTION, subject, SELECTION_TTL, Map.of(CLAIM_PROVIDER, providerId, CLAIM_CHOICES, list));
    }

    /** The session a token names, or {@code null}: not a token of this Dispatcher, expired, tampered, not a session token. */
    public @Nullable Session readSession(@Nullable String token) {
        final Jwt jwt = decode(token, USE_SESSION);
        if (jwt == null) {
            return null;
        }
        try {
            return new Session(Long.parseLong(Objects.requireNonNull(jwt.getSubject())), number(jwt, CLAIM_COMPANY), number(jwt, CLAIM_MAPPING));
        }
        catch (RuntimeException e) {
            return null;
        }
    }

    /** The selection a token offers, or {@code null} - as {@link #readSession}. */
    public @Nullable Selection readSelection(@Nullable String token) {
        final Jwt jwt = decode(token, USE_SELECTION);
        if (jwt == null) {
            return null;
        }
        try {
            final List<?> choices = (List<?>) Objects.requireNonNull(jwt.getClaim(CLAIM_CHOICES));
            final List<Long> mappingIds = choices.stream()
                    .map(c -> ((Number) Objects.requireNonNull(((Map<?, ?>) c).get("mappingId"))).longValue())
                    .toList();
            return new Selection(Objects.requireNonNull(jwt.getSubject()), number(jwt, CLAIM_PROVIDER), mappingIds);
        }
        catch (RuntimeException e) {
            return null;
        }
    }

    private String encode(String use, String subject, Duration ttl, Map<String, Object> claims) {
        final Instant now = clock.instant();
        final JwtClaimsSet.Builder builder = JwtClaimsSet.builder()
                .issuer(ISSUER)
                .subject(subject)
                .issuedAt(now)
                .expiresAt(now.plus(ttl))
                .id(UUID.randomUUID().toString())
                .claim(CLAIM_USE, use);
        claims.forEach(builder::claim);
        return encoder.encode(JwtEncoderParameters.from(JwsHeader.with(MacAlgorithm.HS256).build(), builder.build())).getTokenValue();
    }

    private @Nullable Jwt decode(@Nullable String token, String use) {
        if (token == null || token.isBlank()) {
            return null;
        }
        try {
            final Jwt jwt = decoder.decode(token);
            return use.equals(jwt.getClaimAsString(CLAIM_USE)) ? jwt : null;
        }
        catch (JwtException e) {
            return null;
        }
    }

    private static long number(Jwt jwt, String claim) {
        return ((Number) Objects.requireNonNull(jwt.getClaim(claim))).longValue();
    }
}
