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
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.parallel.Execution;
import org.junit.jupiter.api.parallel.ExecutionMode;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.stream.IntStream;

import static org.junit.jupiter.api.Assertions.*;

@Execution(ExecutionMode.CONCURRENT)
public class EnvCoreCodeUtilsTest {

    private static void assertError(String code, String errorCode) {
        final CheckIntegrityFailedException e = assertThrows(CheckIntegrityFailedException.class, () -> EnvCoreCodeUtils.expandCode(code), code);
        assertNotNull(e.getMessage(), code);
        assertTrue(e.getMessage().startsWith(errorCode), "expected " + errorCode + " for " + code + ", actual: " + e.getMessage());
    }

    @Test
    public void test_codeWithoutBraces_isOneCore() {
        assertEquals(List.of("proc-01"), EnvCoreCodeUtils.expandCode("proc-01"));
    }

    @Test
    public void test_interval() {
        assertEquals(
            List.of("proc-1", "proc-2", "proc-3", "proc-4", "proc-5", "proc-6", "proc-7", "proc-8", "proc-9", "proc-10"),
            EnvCoreCodeUtils.expandCode("proc-{1..10}"));
    }

    @Test
    public void test_interval_60() {
        final List<String> actual = EnvCoreCodeUtils.expandCode("proc-{1..60}");

        assertEquals(60, actual.size());
        assertEquals("proc-1", actual.get(0));
        assertEquals("proc-9", actual.get(8));
        assertEquals("proc-10", actual.get(9));
        assertEquals("proc-59", actual.get(58));
        assertEquals("proc-60", actual.get(59));
        assertEquals(60, actual.stream().distinct().count());

        final List<String> expected = IntStream.rangeClosed(1, 60).mapToObj(i -> "proc-" + i).toList();
        assertEquals(expected, actual);
    }

    @Test
    public void test_bound_isIntMax() {
        assertEquals(List.of("proc-2147483647"), EnvCoreCodeUtils.expandCode("proc-{2147483647}"));
        assertEquals(List.of("proc-2147483646", "proc-2147483647"), EnvCoreCodeUtils.expandCode("proc-{2147483646..2147483647}"));
    }

    @Test
    public void test_dotsOutsideBraces_areText() {
        assertEquals(List.of("a..b-1-x", "a..b-2-x"), EnvCoreCodeUtils.expandCode("a..b-{1..2}-x"));
    }

    @Test
    public void test_intervalNotFromOne() {
        assertEquals(List.of("proc-11", "proc-12", "proc-13"), EnvCoreCodeUtils.expandCode("proc-{11..13}"));
    }

    @Test
    public void test_intervalWithEqualBounds() {
        assertEquals(List.of("proc-5"), EnvCoreCodeUtils.expandCode("proc-{5..5}"));
    }

    @Test
    public void test_specificNumber() {
        assertEquals(List.of("proc-11"), EnvCoreCodeUtils.expandCode("proc-{11}"));
    }

    @Test
    public void test_textAfterRange_isKept() {
        assertEquals(List.of("proc-1-gpu", "proc-2-gpu"), EnvCoreCodeUtils.expandCode("proc-{1..2}-gpu"));
    }

    @Test
    public void test_rangeOnly() {
        assertEquals(List.of("1", "2", "3"), EnvCoreCodeUtils.expandCode("{1..3}"));
    }

    @Test
    public void test_leadingZero_padsToWidthOfWiderBound() {
        assertEquals(
            List.of("proc-01", "proc-02", "proc-03", "proc-04", "proc-05", "proc-06", "proc-07", "proc-08", "proc-09", "proc-10"),
            EnvCoreCodeUtils.expandCode("proc-{01..10}"));
        assertEquals(List.of("proc-008", "proc-009", "proc-010"), EnvCoreCodeUtils.expandCode("proc-{8..010}"));
        assertEquals(List.of("proc-001", "proc-002"), EnvCoreCodeUtils.expandCode("proc-{001..2}"));
    }

    @Test
    public void test_leadingZero_onLowerBound_padsToWidthOfUpperBound() {
        final List<String> actual = EnvCoreCodeUtils.expandCode("proc-{01..100}");

        assertEquals(100, actual.size());
        assertEquals("proc-001", actual.get(0));
        assertEquals("proc-010", actual.get(9));
        assertEquals("proc-099", actual.get(98));
        assertEquals("proc-100", actual.get(99));
    }

    @Test
    public void test_zeros() {
        assertEquals(List.of("proc-00"), EnvCoreCodeUtils.expandCode("proc-{00}"));
        assertEquals(List.of("proc-00", "proc-01", "proc-02"), EnvCoreCodeUtils.expandCode("proc-{00..02}"));
    }

    @Test
    public void test_leadingZero_specificNumber() {
        assertEquals(List.of("proc-07"), EnvCoreCodeUtils.expandCode("proc-{07}"));
    }

    @Test
    public void test_zeroAsBound_isNotLeadingZero() {
        assertEquals(List.of("proc-0", "proc-1", "proc-2"), EnvCoreCodeUtils.expandCode("proc-{0..2}"));
    }

    @Test
    public void test_unbalancedOrRepeatedBraces() {
        assertError("proc-{1..10", "01.133.010");
        assertError("proc-1..10}", "01.133.010");
        assertError("proc-}1..10{", "01.133.010");
        assertError("proc-{1..2}-{3}", "01.133.010");
        assertError("proc-{{1..2}}", "01.133.010");
    }

    @Test
    public void test_malformedRangeExpression() {
        assertError("proc-{}", "01.133.020");
        assertError("proc-{a..b}", "01.133.020");
        assertError("proc-{1..}", "01.133.020");
        assertError("proc-{..2}", "01.133.020");
        assertError("proc-{1...3}", "01.133.020");
        assertError("proc-{1,2}", "01.133.020");
        assertError("proc-{-1..2}", "01.133.020");
        assertError("proc-{ 1..2}", "01.133.020");
        assertError("proc-{1..2 }", "01.133.020");
        assertError("proc-{1 ..2}", "01.133.020");
        assertError("proc-{1..2\n}", "01.133.020");
    }

    @Test
    public void test_signAndNonAsciiDigits_areRejected() {
        // Integer.parseInt accepts a sign and non-ASCII digits - the range pattern (ASCII \d) is what rejects them
        assertError("proc-{+1..2}", "01.133.020");
        assertError("proc-{1..+2}", "01.133.020");
        assertError("proc-{+5}", "01.133.020");
        assertError("proc-{\u0661..\u0662}", "01.133.020");
        assertError("proc-{\uFF11}", "01.133.020");
    }

    @Test
    public void test_lowerBoundGreaterThanUpperBound() {
        assertError("proc-{10..1}", "01.133.030");
    }

    @Test
    public void test_duplicateCodes_none() {
        assertEquals(List.of(), EnvCoreCodeUtils.duplicateCodes(List.of()));
        assertEquals(List.of(), EnvCoreCodeUtils.duplicateCodes(List.of("proc-1", "proc-2", "proc-01")));
    }

    @Test
    public void test_duplicateCodes_eachOnce_inOrderOfFirstRepetition() {
        assertEquals(List.of("proc-1"), EnvCoreCodeUtils.duplicateCodes(List.of("proc-1", "proc-1")));
        assertEquals(List.of("proc-1"), EnvCoreCodeUtils.duplicateCodes(List.of("proc-1", "proc-1", "proc-1")));
        assertEquals(List.of("b", "a"), EnvCoreCodeUtils.duplicateCodes(List.of("a", "b", "b", "a")));
    }

    @Test
    public void test_duplicateCodes_ofExpandedDefinitions() {
        // cores: proc-1, coreGroups: proc-{1..10} and proc-{10}
        final List<String> codes = new ArrayList<>(List.of("proc-1"));
        codes.addAll(EnvCoreCodeUtils.expandCode("proc-{1..10}"));
        codes.addAll(EnvCoreCodeUtils.expandCode("proc-{10}"));

        assertEquals(List.of("proc-1", "proc-10"), EnvCoreCodeUtils.duplicateCodes(codes));
    }

    @Test
    public void test_duplicateCodes_nullCode() {
        assertEquals(Arrays.asList((String) null), EnvCoreCodeUtils.duplicateCodes(Arrays.asList(null, "proc-1", null)));
    }

    @Test
    public void test_numberTooBig() {
        assertError("proc-{2147483648}", "01.133.040");
        assertError("proc-{1..2147483648}", "01.133.040");
        assertError("proc-{99999999999}", "01.133.040");
        assertError("proc-{1..99999999999}", "01.133.040");
    }
}
