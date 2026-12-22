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

import tools.jackson.core.JacksonException;
import tools.jackson.databind.json.JsonMapper;

import java.net.URI;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * plan 079, item 20: an STS {@code GetCallerIdentity} request a machine signed with its IAM role, as it travels to the
 * Dispatcher in {@code Authorization: MH-AWS-IAM <base64 of the JSON of this record>} - the pattern of HashiCorp Vault's
 * AWS IAM auth. The Dispatcher sends it on, unchanged, to its configured regional STS endpoint and learns from STS's
 * answer who signed it; it never sees a secret. The signed headers include {@value #SERVER_ID_HEADER}, naming the
 * Dispatcher the request is meant for, so a request captured on the way to one Dispatcher is refused by another.
 *
 * @param method  the HTTP method, always {@code POST}
 * @param url     the STS endpoint the request was signed for
 * @param headers the headers as signed - {@code Authorization} (SigV4), {@code X-Amz-Date}, {@code Host},
 *                {@value #SERVER_ID_HEADER}, and {@code X-Amz-Security-Token} for a role's temporary credentials
 * @param body    the form body, always {@value #GET_CALLER_IDENTITY_BODY}
 */
public record IamSignedRequest(String method, String url, Map<String, List<String>> headers, String body) {

    /** The scheme of the {@code Authorization} header of a machine on AWS. */
    public static final String SCHEME = "MH-AWS-IAM";

    /** The signed header naming the Dispatcher the request is meant for: its URL as the Processor's lookup names it. */
    public static final String SERVER_ID_HEADER = "X-MH-Server-ID";

    public static final String GET_CALLER_IDENTITY_BODY = "Action=GetCallerIdentity&Version=2011-06-15";

    public static final String CONTENT_TYPE = "application/x-www-form-urlencoded; charset=utf-8";

    private static final JsonMapper JSON = JsonMapper.builder().build();

    public IamSignedRequest {
        final Map<String, List<String>> copy = new LinkedHashMap<>();
        headers.forEach((name, values) -> copy.put(name, List.copyOf(values)));
        headers = Map.copyOf(copy);
    }

    /** base64 of the JSON - the value after {@value #SCHEME} in the {@code Authorization} header. */
    public String encode() {
        return Base64.getEncoder().encodeToString(JSON.writeValueAsBytes(this));
    }

    /** The request back from {@link #encode()}'s form; anything else is an {@link IllegalArgumentException}. */
    public static IamSignedRequest decode(String encoded) {
        final byte[] json;
        try {
            json = Base64.getDecoder().decode(encoded.strip());
        }
        catch (IllegalArgumentException e) {
            throw new IllegalArgumentException("not base64");
        }
        try {
            final IamSignedRequest request = JSON.readValue(json, IamSignedRequest.class);
            if (request == null) {
                throw new IllegalArgumentException("no request");
            }
            return request;
        }
        catch (JacksonException | NullPointerException e) {
            throw new IllegalArgumentException("not a signed request: " + e.getClass().getSimpleName());
        }
    }

    /** The values of a header, its name matched without regard to case - an empty list when there is none. */
    public List<String> header(String name) {
        return headers.entrySet().stream()
                .filter(e -> e.getKey().equalsIgnoreCase(name))
                .flatMap(e -> e.getValue().stream())
                .toList();
    }

    /**
     * A URL in the one form the Dispatcher compares: lower-case scheme and host, the port when it is given, the path
     * ({@code /} when there is none); a query, a fragment or a user part make it no endpoint.
     */
    public static String normalizedUrl(String url) {
        final URI uri;
        try {
            uri = URI.create(url.strip());
        }
        catch (IllegalArgumentException e) {
            throw new IllegalArgumentException("not a URL: " + url);
        }
        if (uri.getScheme() == null || uri.getHost() == null || uri.getRawQuery() != null || uri.getRawFragment() != null
            || uri.getRawUserInfo() != null) {
            throw new IllegalArgumentException("not an endpoint URL: " + url);
        }
        final String path = uri.getRawPath() == null || uri.getRawPath().isEmpty() ? "/" : uri.getRawPath();
        return uri.getScheme().toLowerCase(Locale.ROOT) + "://" + uri.getHost().toLowerCase(Locale.ROOT)
               + (uri.getPort() == -1 ? "" : ":" + uri.getPort()) + path;
    }

    /** The server ID of a Dispatcher URL: {@link #normalizedUrl} without a trailing {@code /}. */
    public static String serverIdOf(String dispatcherUrl) {
        final String normalized = normalizedUrl(dispatcherUrl);
        return normalized.endsWith("/") ? normalized.substring(0, normalized.length() - 1) : normalized;
    }
}
