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

import ai.metaheuristic.threea.spi.MhAuditEvent;
import ai.metaheuristic.threea.spi.MhAuditEventType;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.parallel.Execution;
import org.junit.jupiter.api.parallel.ExecutionMode;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;
import java.util.stream.IntStream;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Plan 079, Phase 12 - the group values of refused sign-ins, as the management API lists them.
 *
 * @author Sergio Lissner
 * Date: 12/15/2026
 */
@Execution(ExecutionMode.CONCURRENT)
public class UnmappedGroupsTest {

    private static final Instant T0 = Instant.parse("2026-12-15T10:00:00Z");

    private static MhAuditEvent denied(String mechanism, String reason, String provider, String groups, Instant at) {
        return new MhAuditEvent(MhAuditEventType.ACCESS_DENIED, at, mechanism, "ann@079.test", null, null,
                Map.of("provider", provider, "reason", reason, "groups", groups));
    }

    @Test
    public void test_recordsTheValuesOfANoMappedGroupRefusal() {
        final UnmappedGroups u = new UnmappedGroups();

        u.record(denied("sso", SsoSessions.NO_MAPPED_GROUP, "3", "b, a", T0));
        u.record(denied("sso", SsoSessions.NO_MAPPED_GROUP, "3", "a", T0.plusSeconds(5)));

        final List<UnmappedGroups.Seen> all = u.all();
        assertEquals(2, all.size());
        assertEquals(new UnmappedGroups.Seen(3, "a", T0.plusSeconds(5), 2), all.get(0), "the most recently seen first, counted");
        assertEquals(new UnmappedGroups.Seen(3, "b", T0, 1), all.get(1));
    }

    @Test
    public void test_ignoresEverythingElse() {
        final UnmappedGroups u = new UnmappedGroups();

        u.record(denied("local", SsoSessions.NO_MAPPED_GROUP, "3", "a", T0));
        u.record(denied("sso", "account-disabled", "3", "a", T0));
        u.record(denied("sso", SsoSessions.NO_MAPPED_GROUP, "x3", "a", T0));
        u.record(denied("sso", SsoSessions.NO_MAPPED_GROUP, "3", " , ", T0));
        u.record(new MhAuditEvent(MhAuditEventType.AUTH_FAILURE, T0, "sso", "ann@079.test", null, null,
                Map.of("provider", "3", "reason", SsoSessions.NO_MAPPED_GROUP, "groups", "a")));
        u.record(new MhAuditEvent(MhAuditEventType.ACCESS_DENIED, T0, "sso", "ann@079.test", null, null,
                Map.of("provider", "3", "reason", SsoSessions.NO_MAPPED_GROUP)));

        assertTrue(u.all().isEmpty(), u.all().toString());
    }

    @Test
    public void test_aValueCutByTheAuditCapIsNotRecorded() {
        final UnmappedGroups u = new UnmappedGroups();

        u.record(denied("sso", SsoSessions.NO_MAPPED_GROUP, "3", "a,b,cut-in-the-mid...", T0));

        assertEquals(List.of("a", "b"), u.all().stream().map(UnmappedGroups.Seen::value).sorted().toList());
    }

    @Test
    public void test_forgetRemovesOneValueOfOneProvider() {
        final UnmappedGroups u = new UnmappedGroups();
        u.record(denied("sso", SsoSessions.NO_MAPPED_GROUP, "3", "a,b", T0));
        u.record(denied("sso", SsoSessions.NO_MAPPED_GROUP, "4", "a", T0));

        u.forget(3, "a");
        u.forget(5, "a");

        assertEquals("3:b,4:a", u.all().stream().map(s -> s.providerId() + ":" + s.value()).sorted().collect(Collectors.joining(",")));
    }

    @Test
    public void test_boundedPerProviderTheLeastRecentlySeenDroppedFirst() {
        final UnmappedGroups u = new UnmappedGroups();
        IntStream.range(0, UnmappedGroups.MAX_PER_PROVIDER).forEach(i ->
                u.record(denied("sso", SsoSessions.NO_MAPPED_GROUP, "3", "g" + i, T0.plusSeconds(i))));
        u.record(denied("sso", SsoSessions.NO_MAPPED_GROUP, "3", "g0", T0.plusSeconds(1000)));
        u.record(denied("sso", SsoSessions.NO_MAPPED_GROUP, "4", "other", T0));

        u.record(denied("sso", SsoSessions.NO_MAPPED_GROUP, "3", "new", T0.plusSeconds(1001)));

        final List<String> of3 = u.all().stream().filter(s -> s.providerId() == 3).map(UnmappedGroups.Seen::value).toList();
        assertEquals(UnmappedGroups.MAX_PER_PROVIDER, of3.size());
        assertTrue(of3.contains("g0"), "seen again - kept");
        assertFalse(of3.contains("g1"), "the least recently seen - dropped");
        assertTrue(of3.contains("new"));
        assertTrue(u.all().stream().anyMatch(s -> s.providerId() == 4), "another provider's values aren't touched");
    }
}
