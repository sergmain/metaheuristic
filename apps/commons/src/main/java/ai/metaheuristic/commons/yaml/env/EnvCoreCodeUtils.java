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

package ai.metaheuristic.commons.yaml.env;

import ai.metaheuristic.commons.exceptions.CheckIntegrityFailedException;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.IntStream;

/**
 * env.yaml, coreGroups: the code of a group carries one range expression in braces, which stands for the cores of
 * the group.
 * The expression is either an interval {from..to} (both bounds included) or a single number {n}:
 * <ul>
 *     <li>proc-{1..10} - proc-1, proc-2, ... proc-10</li>
 *     <li>proc-{11} - proc-11</li>
 *     <li>proc-{01..10} - proc-01, proc-02, ... proc-10: a bound written with a leading zero pads every number
 *     with zeros to the width of the wider bound, as bash's brace expansion does</li>
 * </ul>
 * A code without braces stands for one core.
 *
 * <p>Error code prefix: {@code 01.133.} (unique to this class).
 */
public class EnvCoreCodeUtils {

    private static final Pattern RANGE_PATTERN = Pattern.compile("(\\d+)(?:\\.\\.(\\d+))?");

    public static List<String> expandCode(String code) {
        final int start = code.indexOf('{');
        final int end = code.indexOf('}');
        if (start==-1 && end==-1) {
            return List.of(code);
        }
        if (start==-1 || end<start || code.indexOf('{', start + 1)!=-1 || code.indexOf('}', end + 1)!=-1) {
            throw new CheckIntegrityFailedException(
                "01.133.010 code of core must contain one range expression in braces, like proc-{1..10} or proc-{11}, actual: " + code);
        }
        final String range = code.substring(start + 1, end);
        final Matcher m = RANGE_PATTERN.matcher(range);
        if (!m.matches()) {
            throw new CheckIntegrityFailedException(
                "01.133.020 range expression must be {from..to} or {n}, actual: {" + range + "} in code " + code);
        }
        final String fromStr = m.group(1);
        final String toStr = m.group(2)==null ? fromStr : m.group(2);
        final int from = toInt(fromStr, code);
        final int to = toInt(toStr, code);
        if (from>to) {
            throw new CheckIntegrityFailedException(
                "01.133.030 lower bound of range must not be greater than upper bound, actual: {" + range + "} in code " + code);
        }
        final int width = hasLeadingZero(fromStr) || hasLeadingZero(toStr) ? Math.max(fromStr.length(), toStr.length()) : 0;
        final String prefix = code.substring(0, start);
        final String suffix = code.substring(end + 1);
        return IntStream.rangeClosed(from, to).mapToObj(i -> prefix + pad(i, width) + suffix).toList();
    }

    /**
     * @return every code present in codes more than once, each one once, in the order of its first repetition
     */
    public static List<String> duplicateCodes(List<String> codes) {
        final Set<String> seen = new HashSet<>();
        final Set<String> duplicates = new LinkedHashSet<>();
        for (String code : codes) {
            if (!seen.add(code)) {
                duplicates.add(code);
            }
        }
        return new ArrayList<>(duplicates);
    }

    private static int toInt(String number, String code) {
        try {
            return Integer.parseInt(number);
        }
        catch (NumberFormatException e) {
            throw new CheckIntegrityFailedException("01.133.040 number in range expression is too big: " + number + " in code " + code);
        }
    }

    private static boolean hasLeadingZero(String number) {
        return number.length()>1 && number.charAt(0)=='0';
    }

    private static String pad(int i, int width) {
        final String s = Integer.toString(i);
        return s.length()>=width ? s : "0".repeat(width - s.length()) + s;
    }
}
