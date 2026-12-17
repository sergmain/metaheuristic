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

package ai.metaheuristic.threea.emulator;

import org.jspecify.annotations.Nullable;

import java.io.Serial;
import java.security.MessageDigest;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Pattern;

import static java.nio.charset.StandardCharsets.UTF_8;

/**
 * plan 079, 2026-12-17 - the people of the SSO emulator, in memory.
 * <ul>
 *     <li>{@code q} / {@code 123} in {@value #MAIN_ADMINS_GROUP} and {@code qqq} / {@code 123} in
 *     {@value #COMPANY_2_ADMINS_GROUP} - the password accounts of the {@code local} implementation, with the same roles
 *     through their groups' mappings ({@link SsoEmulatorRegistration}): q - company 1, {@code ROLE_MAIN_ADMIN}; qqq -
 *     company 2, {@code ROLE_ADMIN} (user: "assign the same roles to q and qqq as in 'local' implementation").</li>
 *     <li>the people the management admin adds at run time - forgotten at a restart (user: "that 3rd user is only for
 *     testing MH functionality of adding a new user in SSO deployment scenario").</li>
 * </ul>
 * A person's NameID is {@code <username>@}{@value #DOMAIN}.
 *
 * <p>❗ For evaluating a deployment only: the passwords are in this class, so the module never goes into the Marketplace
 * jar ({@code apps/metaheuristic-aws}) - only into {@code apps/metaheuristic-aws-eval}.
 */
public final class EmulatedUsers {

    public static final String DOMAIN = "mh-emulator.local";
    public static final String MAIN_ADMINS_GROUP = "mh-emulator-main-admins";
    public static final String COMPANY_2_ADMINS_GROUP = "mh-emulator-company-2-admins";

    static final Pattern USERNAME = Pattern.compile("[a-z0-9][a-z0-9._-]{0,49}");
    static final Pattern GROUP = Pattern.compile("[A-Za-z0-9][A-Za-z0-9._:/-]{0,249}");
    static final int PASSWORD_LENGTH = 100;

    /** A refusal of {@link #add}: the HTTP status and a reason a caller can act on. */
    public static final class Refused extends RuntimeException {
        @Serial
        private static final long serialVersionUID = 5513873040231987321L;

        public final int status;
        public final String error;

        public Refused(int status, String error, String message) {
            super(message);
            this.status = status;
            this.error = error;
        }
    }

    public record User(String username, String group) {
        public String nameId() {
            return username + "@" + DOMAIN;
        }
    }

    private record Entry(User user, byte[] password) {}

    private final Map<String, Entry> users = new ConcurrentHashMap<>();

    public EmulatedUsers() {
        put(new User("q", MAIN_ADMINS_GROUP), "123");
        put(new User("qqq", COMPANY_2_ADMINS_GROUP), "123");
    }

    /** The person, or null when the username or the password is wrong - which one is not told. */
    public @Nullable User authenticate(@Nullable String username, @Nullable String password) {
        if (username == null || password == null) {
            return null;
        }
        final Entry entry = users.get(username);
        // compared in constant time, and compared at all when the name is unknown
        final boolean same = MessageDigest.isEqual(entry == null ? new byte[0] : entry.password(), password.getBytes(UTF_8));
        return entry != null && same ? entry.user() : null;
    }

    /** A new person in a group - the group is a value only; whether MH maps it is MH's business. */
    public User add(@Nullable String username, @Nullable String password, @Nullable String group) {
        if (username == null || !USERNAME.matcher(username).matches()) {
            throw new Refused(400, "invalid-user", "the username must match " + USERNAME.pattern());
        }
        if (password == null || password.isEmpty() || password.length() > PASSWORD_LENGTH) {
            throw new Refused(400, "invalid-user", "the password must be 1 - " + PASSWORD_LENGTH + " characters");
        }
        if (group == null || !GROUP.matcher(group).matches()) {
            throw new Refused(400, "invalid-user", "the group must match " + GROUP.pattern());
        }
        final User user = new User(username, group);
        if (users.putIfAbsent(username, new Entry(user, password.getBytes(UTF_8))) != null) {
            throw new Refused(409, "user-exists", "the SSO emulator already has the user " + username);
        }
        return user;
    }

    public List<User> all() {
        return users.values().stream().map(Entry::user).sorted(Comparator.comparing(User::username)).toList();
    }

    private void put(User user, String password) {
        users.put(user.username(), new Entry(user, password.getBytes(UTF_8)));
    }
}
