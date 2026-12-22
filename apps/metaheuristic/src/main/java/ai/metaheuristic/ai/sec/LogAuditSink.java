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

import ai.metaheuristic.threea.spi.MhAuditEvent;
import ai.metaheuristic.threea.spi.MhAuditSink;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.Map;
import java.util.TreeMap;

/**
 * The audit sink of the {@code local} and {@code sso} 3A implementations (plan 079): one line per event in the log
 * category {@code mh.audit}, no table. The line is {@code type=... mechanism=... subject=... company=... account=...
 * details={...}}; CR and LF in a value become {@code _}, so a subject taken from a request cannot forge a second line.
 *
 * @author Sergio Lissner
 * Date: 12/15/2026
 */
public class LogAuditSink implements MhAuditSink {

    public static final String AUDIT_LOGGER = "mh.audit";

    private static final Logger AUDIT = LoggerFactory.getLogger(AUDIT_LOGGER);

    @Override
    public void record(MhAuditEvent event) {
        AUDIT.info("type={} mechanism={} subject={} company={} account={} details={}",
                event.type(), oneLine(event.mechanism()), oneLine(event.subject()), event.companyUniqueId(), event.accountId(),
                oneLine(new TreeMap<>(event.details())));
    }

    private static @Nullable String oneLine(@Nullable String s) {
        return s == null ? null : s.replace('\r', '_').replace('\n', '_');
    }

    private static String oneLine(Map<String, String> details) {
        final StringBuilder sb = new StringBuilder("{");
        details.forEach((k, v) -> {
            if (sb.length() > 1) {
                sb.append(", ");
            }
            sb.append(oneLine(k)).append('=').append(oneLine(v));
        });
        return sb.append('}').toString();
    }
}
