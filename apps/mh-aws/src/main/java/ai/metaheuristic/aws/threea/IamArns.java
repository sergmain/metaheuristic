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

import org.jspecify.annotations.Nullable;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * plan 079, item 20: the one form of an IAM role in MH - {@code arn:<partition>:iam::<account>:role/<name>}. STS names a
 * role's caller by an assumed-role ARN, {@code arn:<partition>:sts::<account>:assumed-role/<name>/<session>}, which carries
 * no role path; a role's name is unique in its account whatever its path, so a path given in a mapping is dropped too.
 */
public final class IamArns {

    private static final String PARTITION = "(aws(?:-[a-z]+)*)";
    private static final String ACCOUNT = "(\\d{12})";
    private static final String NAME = "([\\w+=,.@-]{1,64})";

    private static final Pattern ASSUMED_ROLE = Pattern.compile("^arn:" + PARTITION + ":sts::" + ACCOUNT + ":assumed-role/" + NAME + "/[\\w+=,.@-]{2,64}$");
    private static final Pattern ROLE = Pattern.compile("^arn:" + PARTITION + ":iam::" + ACCOUNT + ":role/(?:[\\x21-\\x7e&&[^/]]+/)*" + NAME + "$");

    private IamArns() {
    }

    /** The role of an assumed-role ARN as STS's {@code GetCallerIdentity} names it - {@code null} for any other caller. */
    public static @Nullable String roleOfCaller(String callerArn) {
        final Matcher m = ASSUMED_ROLE.matcher(callerArn.strip());
        return m.matches() ? roleArn(m.group(1), m.group(2), m.group(3)) : null;
    }

    /** A role ARN as a mapping gives it, with or without a path - {@code null} when it isn't a role ARN. */
    public static @Nullable String normalizedRole(String roleArn) {
        final Matcher m = ROLE.matcher(roleArn.strip());
        return m.matches() ? roleArn(m.group(1), m.group(2), m.group(3)) : null;
    }

    private static String roleArn(String partition, String account, String name) {
        return "arn:" + partition + ":iam::" + account + ":role/" + name;
    }
}
