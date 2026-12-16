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

package ai.metaheuristic.aws.threea;

import lombok.extern.slf4j.Slf4j;
import org.jspecify.annotations.Nullable;
import org.w3c.dom.Document;
import org.w3c.dom.NodeList;
import org.xml.sax.InputSource;

import javax.xml.XMLConstants;
import javax.xml.parsers.DocumentBuilderFactory;
import java.io.IOException;
import java.io.StringReader;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.Arrays;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * plan 079, item 20 - Dispatcher side: who signed a machine's {@link IamSignedRequest}. The request is checked first -
 * {@code GetCallerIdentity} and nothing else, for the configured STS endpoint only (so the Dispatcher calls no other
 * host), {@value IamSignedRequest#SERVER_ID_HEADER} naming this Dispatcher and covered by the signature, signed less
 * than 15 minutes ago - then sent to STS, whose answer names the caller. The caller must be a role session; its
 * assumed-role ARN becomes the role ARN MH maps ({@link IamArns}).
 *
 * <p>An accepted request is cached until its signature expires (15 minutes after its {@code X-Amz-Date}): a Processor
 * sends the same header for minutes, and STS is asked once for it. Only the identity is cached - the role's mapping and
 * its account are read on every request, so deleting a mapping or disabling the account takes effect at once.
 *
 * <p>Error code prefix: {@code 05.101.} (unique to this class).
 */
@Slf4j
public final class IamRequestVerifier {

    /** How long STS accepts a signed request. */
    static final Duration VALIDITY = Duration.ofMinutes(15);

    static final int CACHE_SIZE = 1_000;

    static final DateTimeFormatter AMZ_DATE = DateTimeFormatter.ofPattern("yyyyMMdd'T'HHmmss'Z'").withZone(ZoneOffset.UTC);

    public sealed interface Outcome permits Accepted, Refused {}

    /** STS named a role session; {@code roleArn} is its role in MH's form. */
    public record Accepted(String roleArn) implements Outcome {}

    /** Refused - {@code reason} for the audit; {@code roleArn} when STS named the caller. */
    public record Refused(String reason, @Nullable String roleArn) implements Outcome {}

    private record Cached(String roleArn, Instant expiresAt) {}

    private final String stsEndpoint;
    private final String serverId;
    private final StsGateway sts;
    private final Clock clock;
    private final LinkedHashMap<String, Cached> cache = new LinkedHashMap<>(64, 0.75f, true) {
        @Override
        protected boolean removeEldestEntry(Map.Entry<String, Cached> eldest) {
            return size() > CACHE_SIZE;
        }
    };

    /**
     * @param stsEndpoint the one STS endpoint requests are sent to
     * @param serverId    this Dispatcher's server ID ({@link IamSignedRequest#serverIdOf})
     */
    public IamRequestVerifier(String stsEndpoint, String serverId, StsGateway sts, Clock clock) {
        this.stsEndpoint = IamSignedRequest.normalizedUrl(stsEndpoint);
        this.serverId = IamSignedRequest.serverIdOf(serverId);
        this.sts = sts;
        this.clock = clock;
    }

    /** @param encoded the value after {@value IamSignedRequest#SCHEME} of the {@code Authorization} header */
    public Outcome verify(String encoded) {
        final IamSignedRequest request;
        try {
            request = IamSignedRequest.decode(encoded);
        }
        catch (IllegalArgumentException e) {
            return new Refused("malformed", null);
        }
        final String refusal = refusal(request);
        if (refusal != null) {
            return new Refused(refusal, null);
        }
        final Instant signedAt = signedAt(request);
        if (signedAt == null) {
            return new Refused("malformed", null);
        }
        final Instant expiresAt = signedAt.plus(VALIDITY);
        final Instant now = clock.instant();
        final String key = sha256(encoded);
        if (!now.isBefore(expiresAt)) {
            forget(key);
            return new Refused("expired", null);
        }
        final Cached cached = cached(key);
        if (cached != null && now.isBefore(cached.expiresAt())) {
            return new Accepted(cached.roleArn());
        }

        final StsGateway.Answer answer;
        try {
            answer = sts.send(request);
        }
        catch (IOException e) {
            log.warn("05.101.010 STS {} didn't answer: {}", stsEndpoint, e.toString());
            return new Refused("sts-unreachable", null);
        }
        catch (IllegalArgumentException e) {
            return new Refused("malformed", null);
        }
        if (answer.status() != 200) {
            return new Refused("sts-refused", null);
        }
        final String callerArn = callerArnOf(answer.body());
        if (callerArn == null) {
            log.warn("05.101.020 STS {} answered 200 with no caller ARN", stsEndpoint);
            return new Refused("sts-answer-unreadable", null);
        }
        final String roleArn = IamArns.roleOfCaller(callerArn);
        if (roleArn == null) {
            return new Refused("not-a-role", callerArn);
        }
        remember(key, new Cached(roleArn, expiresAt));
        return new Accepted(roleArn);
    }

    /** Why the request is not one this Dispatcher sends to STS - {@code null} when it is. */
    private @Nullable String refusal(IamSignedRequest request) {
        if (!"POST".equals(request.method()) || !IamSignedRequest.GET_CALLER_IDENTITY_BODY.equals(request.body())) {
            return "not-get-caller-identity";
        }
        final String url;
        try {
            url = IamSignedRequest.normalizedUrl(request.url());
        }
        catch (IllegalArgumentException e) {
            return "not-the-sts-endpoint";
        }
        if (!stsEndpoint.equals(url)) {
            return "not-the-sts-endpoint";
        }
        final List<String> serverIds = request.header(IamSignedRequest.SERVER_ID_HEADER);
        if (serverIds.size() != 1 || !serverId.equals(serverIdOrNull(serverIds.getFirst()))) {
            return "other-server-id";
        }
        final List<String> authorization = request.header("Authorization");
        if (authorization.size() != 1 || !signedHeadersOf(authorization.getFirst()).contains(IamSignedRequest.SERVER_ID_HEADER.toLowerCase(Locale.ROOT))) {
            return "server-id-not-signed";
        }
        return null;
    }

    private static @Nullable String serverIdOrNull(String value) {
        try {
            return IamSignedRequest.serverIdOf(value);
        }
        catch (IllegalArgumentException e) {
            return null;
        }
    }

    /** The {@code SignedHeaders} of a SigV4 {@code Authorization} header, lower case - empty when it isn't SigV4. */
    static List<String> signedHeadersOf(String authorization) {
        if (!authorization.startsWith("AWS4-HMAC-SHA256 ")) {
            return List.of();
        }
        return Arrays.stream(authorization.substring("AWS4-HMAC-SHA256 ".length()).split(","))
                .map(String::strip)
                .filter(p -> p.startsWith("SignedHeaders="))
                .findFirst()
                .map(p -> Arrays.stream(p.substring("SignedHeaders=".length()).split(";")).map(String::strip).toList())
                .orElse(List.of());
    }

    private static @Nullable Instant signedAt(IamSignedRequest request) {
        final List<String> dates = request.header("X-Amz-Date");
        if (dates.size() != 1) {
            return null;
        }
        try {
            return Instant.from(AMZ_DATE.parse(dates.getFirst()));
        }
        catch (DateTimeParseException e) {
            return null;
        }
    }

    /** {@code GetCallerIdentityResult/Arn} of STS's XML answer - {@code null} when there is no single one. */
    static @Nullable String callerArnOf(String xml) {
        try {
            final DocumentBuilderFactory factory = DocumentBuilderFactory.newInstance();
            factory.setNamespaceAware(true);
            factory.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true);
            factory.setFeature(XMLConstants.FEATURE_SECURE_PROCESSING, true);
            factory.setXIncludeAware(false);
            factory.setExpandEntityReferences(false);
            final Document document = factory.newDocumentBuilder().parse(new InputSource(new StringReader(xml)));
            final NodeList arns = document.getElementsByTagNameNS("*", "Arn");
            if (arns.getLength() != 1) {
                return null;
            }
            final String arn = arns.item(0).getTextContent();
            return arn == null || arn.isBlank() ? null : arn.strip();
        }
        catch (Exception e) {
            return null;
        }
    }

    private synchronized @Nullable Cached cached(String key) {
        return cache.get(key);
    }

    private synchronized void remember(String key, Cached cached) {
        cache.put(key, cached);
    }

    private synchronized void forget(String key) {
        cache.remove(key);
    }

    synchronized int cacheSize() {
        return cache.size();
    }

    private static String sha256(String value) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8)));
        }
        catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("05.101.030 SHA-256 isn't available", e);
        }
    }
}
