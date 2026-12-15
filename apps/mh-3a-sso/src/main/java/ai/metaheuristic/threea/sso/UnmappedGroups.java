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
import ai.metaheuristic.threea.spi.MhAuditSink;
import org.jspecify.annotations.Nullable;

import java.time.Instant;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * plan 079, item 14: the group values seen in refused sign-ins - the {@link MhAuditEventType#ACCESS_DENIED} events of
 * the {@code sso} mechanism with the reason {@value SsoSessions#NO_MAPPED_GROUP} - so the management admin picks the
 * values to map instead of copying IDs from the identity provider's console. An audit sink of its own: the audit is the
 * source, as the plan has it.
 *
 * <p>In memory: a restart forgets them, and the next refused sign-in shows them again. At most
 * {@value #MAX_PER_PROVIDER} values per provider, the least recently seen dropped first; a value is forgotten once it
 * is mapped.
 */
public final class UnmappedGroups implements MhAuditSink {

    static final int MAX_PER_PROVIDER = 500;

    public record Seen(long providerId, String value, Instant lastSeen, long count) {}

    private final Map<Long, LinkedHashMap<String, Seen>> byProvider = new HashMap<>();

    @Override
    public void record(MhAuditEvent event) {
        if (event.type() != MhAuditEventType.ACCESS_DENIED || !SsoAuthenticationMechanism.CODE.equals(event.mechanism())
                || !SsoSessions.NO_MAPPED_GROUP.equals(event.details().get("reason"))) {
            return;
        }
        final Long providerId = DbRelyingPartyRegistrationRepository.parseId(event.details().get("provider"));
        final String groups = event.details().get("groups");
        if (providerId == null || groups == null || groups.isBlank()) {
            return;
        }
        final List<String> values = Arrays.stream(groups.split(","))
                .map(String::strip)
                .filter(v -> !v.isEmpty())
                .toList();
        synchronized (this) {
            final LinkedHashMap<String, Seen> seen = byProvider.computeIfAbsent(providerId, k -> new LinkedHashMap<>(16, 0.75f, true) {
                @Override
                protected boolean removeEldestEntry(Map.Entry<String, Seen> eldest) {
                    return size() > MAX_PER_PROVIDER;
                }
            });
            values.stream()
                    // the audit caps the detail - a value cut there isn't a value the provider sent
                    .filter(v -> !v.endsWith("..."))
                    .forEach(v -> {
                        final @Nullable Seen before = seen.get(v);
                        seen.put(v, new Seen(providerId, v, event.at(), before == null ? 1 : before.count() + 1));
                    });
        }
    }

    /** Every value seen, the most recently seen first. */
    public synchronized List<Seen> all() {
        return byProvider.values().stream()
                .flatMap(m -> m.values().stream())
                .sorted(Comparator.comparing(Seen::lastSeen).reversed().thenComparing(Seen::value))
                .toList();
    }

    /** A value that is now mapped. */
    public synchronized void forget(long providerId, String value) {
        final LinkedHashMap<String, Seen> seen = byProvider.get(providerId);
        if (seen != null) {
            seen.remove(value);
        }
    }
}
