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

package ai.metaheuristic.ai.sec;

import ai.metaheuristic.ai.Globals;
import ai.metaheuristic.ai.processor.ProcessorAndCoreData;
import ai.metaheuristic.ai.yaml.dispatcher_lookup.DispatcherLookupExtendedParams;
import ai.metaheuristic.ai.yaml.dispatcher_lookup.DispatcherLookupParamsYaml;
import ai.metaheuristic.api.EnumsApi;
import ai.metaheuristic.commons.dispatcher_schedule.DispatcherSchedule;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.parallel.Execution;
import org.junit.jupiter.api.parallel.ExecutionMode;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Plan 079, Phase 3 - the Processor's credential through the 3A SPI, and the {@code local} mechanism's switch.
 * The header for a {@code basic} lookup is the one {@code DispatcherLookupExtended} built itself before plan 079:
 * {@code "Basic " + base64("rest_user:123")}.
 *
 * @author Sergio Lissner
 * Date: 12/15/2026
 */
@Execution(ExecutionMode.CONCURRENT)
public class DispatcherCredentialServiceTest {

    private static final String BASIC_REST_USER_123 = "Basic cmVzdF91c2VyOjEyMw==";

    private static DispatcherCredentialService passwordOnly() {
        return new DispatcherCredentialService(List.of(new PasswordDispatcherCredentialProvider()));
    }

    private static DispatcherLookupParamsYaml.DispatcherLookup lookup(EnumsApi.@Nullable AuthType authType, String username, @Nullable String password) {
        final DispatcherLookupParamsYaml.DispatcherLookup lookup = new DispatcherLookupParamsYaml.DispatcherLookup();
        lookup.url = "http://localhost:64967";
        lookup.authType = authType;
        lookup.restUsername = username;
        lookup.restPassword = password;
        return lookup;
    }

    @Test
    public void test_basicLookupGetsTheBasicHeader() {
        assertEquals(BASIC_REST_USER_123, passwordOnly().authorizationHeader(lookup(EnumsApi.AuthType.basic, "rest_user", "123")));
    }

    @Test
    public void test_lookupWithoutAuthTypeIsBasic() {
        assertEquals(BASIC_REST_USER_123, passwordOnly().authorizationHeader(lookup(null, "rest_user", "123")));
    }

    @Test
    public void test_authTypeWithoutProviderIsRefused() {
        final IllegalStateException e = assertThrows(IllegalStateException.class,
                () -> passwordOnly().authorizationHeader(lookup(EnumsApi.AuthType.token, "rest_user", "123")));
        assertTrue(e.getMessage().startsWith("01.791.020"), e.getMessage());
        assertTrue(e.getMessage().contains("'token'"), e.getMessage());
    }

    @Test
    public void test_twoProvidersOfOneAuthTypeAreRefused() {
        final IllegalStateException e = assertThrows(IllegalStateException.class,
                () -> new DispatcherCredentialService(List.of(new PasswordDispatcherCredentialProvider(), new PasswordDispatcherCredentialProvider())));
        assertTrue(e.getMessage().startsWith("01.791.010"), e.getMessage());
    }

    @Test
    public void test_lookupExtendedAsksTheResolver() {
        final DispatcherLookupExtendedParams.DispatcherLookupExtended extended = new DispatcherLookupExtendedParams.DispatcherLookupExtended(
                new ProcessorAndCoreData.DispatcherUrl("http://localhost:64967"), lookup(EnumsApi.AuthType.basic, "rest_user", "123"),
                DispatcherSchedule.createDispatcherSchedule(null), passwordOnly()::authorizationHeader);

        assertEquals(BASIC_REST_USER_123, extended.authHeader());
    }

    @Test
    public void test_lookupWithoutPasswordFailsAtConstruction() {
        assertThrows(IllegalArgumentException.class, () -> new DispatcherLookupExtendedParams.DispatcherLookupExtended(
                new ProcessorAndCoreData.DispatcherUrl("http://localhost:64967"), lookup(EnumsApi.AuthType.basic, "rest_user", null),
                DispatcherSchedule.createDispatcherSchedule(null), passwordOnly()::authorizationHeader));
    }

    @Test
    public void test_localMechanismIsOnByDefaultAndSwitchable() {
        final Globals globals = new Globals();
        final LocalAuthenticationMechanism local = new LocalAuthenticationMechanism(globals);

        assertEquals("local", local.code());
        assertTrue(local.enabled(), "mh.3a.local.enabled defaults to true");

        globals.threeALocalEnabled = false;
        assertFalse(local.enabled());
    }
}
