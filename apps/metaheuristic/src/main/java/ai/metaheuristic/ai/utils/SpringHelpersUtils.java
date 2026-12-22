/*
 * Metaheuristic, Copyright (C) 2017-2025, Innovation platforms, LLC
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

package ai.metaheuristic.ai.utils;

import ai.metaheuristic.commons.S;
import lombok.extern.slf4j.Slf4j;
import org.apache.commons.lang3.StringUtils;
import org.jspecify.annotations.Nullable;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import static ai.metaheuristic.ai.Consts.COMM_JVM_PROFILE;
import static ai.metaheuristic.ai.Consts.COMM_REMOTE_PROFILE;
import static ai.metaheuristic.ai.Consts.STANDALONE_PROFILE;
import static ai.metaheuristic.ai.Consts.WEBSOCKET_PROFILE;

/**
 * @author Sergio Lissner
 * Date: 7/15/2023
 * Time: 11:18 PM
 */
@Slf4j
public class SpringHelpersUtils {

    // Concurrent set - plugins register their own profiles at load time from a static
    // initializer of their auto-config class. Reads happen during dispatcher startup
    // (checkProfiles in Config). Mixed read/write is rare but possible, so the storage
    // must be safe under it.
    private static final Set<String> POSSIBLE_PROFILES = ConcurrentHashMap.newKeySet();
    static {
        POSSIBLE_PROFILES.addAll(List.of(
            // Spring's profiles
            "dispatcher",
            "processor",
            "quickstart",
            STANDALONE_PROFILE, // standalone это профиль для запуска в режиме приложения на базе electron
            "external-storage", // data of all Variables will be stored in external storage (not in DB)
            "disk-storage", // disk as external storage
            "test",
            "disable-check-frontend",
            WEBSOCKET_PROFILE, // turn on a notification of Processor by Dispatcher over websockets
            COMM_REMOTE_PROFILE, // Processor -> Dispatcher over HTTP + STOMP websocket (plan 081)
            COMM_JVM_PROFILE, // Processor in the Dispatcher's JVM, direct calls + @Async events (plan 081)
            "mcp",

            // licence-manager backends. EXACTLY ONE must be active on a dispatcher: the LicenseSource
            // bean is selected by these and nothing else provides one, so a dispatcher started without
            // one has no licence backend at all. They are listed POSITIVELY - adding a backend must
            // never mean editing a negative @Profile expression somewhere else.
            "internal-lm",   // offline signed file, authority = us. The production backend.
            "mh-test-lm",    // this module's own test harness; its config lives in src/test.
            // Only the backends MH itself owns are listed here. Every other module registers its
            // own profile name from its auto-config static initializer via registerProfile(), so
            // MH never has to know what those names are. A profile that means something only when
            // a jar is on the classpath should be ACCEPTED only when that jar is present:
            // activating it against a build that excludes the module is then correctly rejected as
            // unknown, instead of being accepted and failing later with a missing bean.

            // db's profiles
            "mysql", "mariadb", "postgresql", "h2", "derby", "generic", "custom"
        ));
    }

    /**
     * Read-only view of all currently registered profiles (base + everything plugins added).
     */
    public static Set<String> getPossibleProfiles() {
        return Collections.unmodifiableSet(POSSIBLE_PROFILES);
    }

    /**
     * Plugin extension point. Call from a plugin auto-config static initializer to
     * make the dispatcher accept the plugin's profile without complaining as "unknown".
     */
    public static void registerProfile(@Nullable String profile) {
        if (profile == null || profile.isBlank()) {
            return;
        }
        if (POSSIBLE_PROFILES.add(profile)) {
            log.info("Registered plugin profile: {}", profile);
        }
    }

    public static List<String> getProfiles(String activeProfiles) {
        List<String> profiles = Arrays.stream(StringUtils.split(activeProfiles, ", "))
                .filter(o -> !POSSIBLE_PROFILES.contains(o))
                .peek(o -> log.error(S.f("\n!!! Unknown profile: %s\n", o)))
                .toList();
        return profiles;
    }

    /**
     * Rules for the comm profiles (plan 081).
     *
     * @param activeProfiles the active profiles
     * @return empty - the set is valid, otherwise one message per broken rule
     */
    public static List<String> checkCommProfiles(Set<String> activeProfiles) {
        final boolean processor = activeProfiles.contains("processor");
        final boolean dispatcher = activeProfiles.contains("dispatcher");
        final boolean commRemote = activeProfiles.contains(COMM_REMOTE_PROFILE);
        final boolean commJvm = activeProfiles.contains(COMM_JVM_PROFILE);

        final List<String> errors = new ArrayList<>();
        if (commRemote && commJvm) {
            errors.add(S.f("profiles %s and %s can't be active together", COMM_REMOTE_PROFILE, COMM_JVM_PROFILE));
        }
        if (!processor) {
            if (commRemote || commJvm) {
                String commProfiles = Stream.of(COMM_REMOTE_PROFILE, COMM_JVM_PROFILE).filter(activeProfiles::contains).collect(Collectors.joining(", "));
                errors.add(S.f("profile(s) %s can be used only together with profile processor", commProfiles));
            }
            return errors;
        }
        if (dispatcher && commRemote) {
            errors.add(S.f("profiles processor and dispatcher can't be used with profile %s, a Processor in the Dispatcher's JVM uses profile %s", COMM_REMOTE_PROFILE, COMM_JVM_PROFILE));
        }
        if (!dispatcher && commJvm) {
            errors.add(S.f("profile %s requires profile dispatcher, a Processor without the Dispatcher in its JVM uses profile %s", COMM_JVM_PROFILE, COMM_REMOTE_PROFILE));
        }
        return errors;
    }

    /**
     * The comm profile a launch gets when it names none (plan 081): a Processor with the Dispatcher in its JVM -
     * comm-jvm, a Processor alone - comm-remote.
     *
     * @param activeProfiles the active profiles
     * @return the profile to add; null - nothing to add (no processor, or a comm profile already given)
     */
    public static @Nullable String deriveCommProfile(Set<String> activeProfiles) {
        if (!activeProfiles.contains("processor") || activeProfiles.contains(COMM_REMOTE_PROFILE) || activeProfiles.contains(COMM_JVM_PROFILE)) {
            return null;
        }
        return activeProfiles.contains("dispatcher") ? COMM_JVM_PROFILE : COMM_REMOTE_PROFILE;
    }

}
