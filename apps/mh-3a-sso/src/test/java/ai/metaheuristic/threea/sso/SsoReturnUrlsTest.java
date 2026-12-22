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

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.parallel.Execution;
import org.junit.jupiter.api.parallel.ExecutionMode;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Plan 079, Phase 10 - {@link SsoReturnUrls}: a token goes only to a return URL of an origin listed in
 * {@code mh.cors-allowed-origins}; {@code *} lists none.
 *
 * @author Sergio Lissner
 * Date: 12/15/2026
 */
@Execution(ExecutionMode.CONCURRENT)
public class SsoReturnUrlsTest {

    private static final List<String> ORIGINS = List.of("http://localhost:4200", "https://ui.079.test/");

    @Test
    public void test_returnUrlOfAListedOriginIsAllowed() {
        assertEquals("http://localhost:4200/sso", SsoReturnUrls.allowed("http://localhost:4200/sso", ORIGINS));
        assertEquals("http://localhost:4200", SsoReturnUrls.allowed("http://localhost:4200", ORIGINS));
        assertEquals("HTTPS://UI.079.TEST:443/a?b=c", SsoReturnUrls.allowed("HTTPS://UI.079.TEST:443/a?b=c", ORIGINS),
                "PHASE #10: scheme, host and the default port are normalized");
    }

    @Test
    public void test_returnUrlOfAnyOtherOriginIsRefused() {
        for (String url : List.of(
                "http://localhost:4201/sso",
                "https://localhost:4200/sso",
                "https://ui.079.test.evil.example/",
                "https://evil.example/?https://ui.079.test/",
                "https://user@ui.079.test/",
                "https://ui.079.test/#already",
                "//ui.079.test/",
                "/sso",
                "javascript:alert(1)",
                "file:///c:/x",
                "not a url",
                " ")) {
            assertNull(SsoReturnUrls.allowed(url, ORIGINS), () -> "PHASE #10: refused " + url);
        }
        assertNull(SsoReturnUrls.allowed(null, ORIGINS));
    }

    @Test
    public void test_aStarListsNoOrigin() {
        assertNull(SsoReturnUrls.allowed("https://ui.079.test/", List.of("*")), "PHASE #10: a token never goes to a site nobody named");
        assertNull(SsoReturnUrls.fallback(List.of("*")));
        assertEquals(List.of("https://ui.079.test"), SsoReturnUrls.explicitOrigins(List.of("*", "https://ui.079.test", "https://*.079.test")));
    }

    @Test
    public void test_fallbackIsTheFirstListedOrigin() {
        assertEquals("http://localhost:4200/", SsoReturnUrls.fallback(ORIGINS));
        assertNull(SsoReturnUrls.fallback(List.of()));
    }

    @Test
    public void test_fragmentValueIsEncoded() {
        assertEquals("https://ui.079.test/sso#sso-error=a+b%26c", SsoReturnUrls.withFragment("https://ui.079.test/sso", "sso-error", "a b&c"));
    }
}
