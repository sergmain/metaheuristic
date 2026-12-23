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

package ai.metaheuristic.ai.exec_context;

import ai.metaheuristic.ai.dispatcher.data.ExecContextData.VariableValue;
import ai.metaheuristic.api.data.exec_context.ExecContextParams;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.parallel.Execution;
import org.junit.jupiter.api.parallel.ExecutionMode;

import java.util.List;
import java.util.Map;

import static ai.metaheuristic.ai.dispatcher.exec_context.ExecContextCreatorService.checkInputVariables;
import static org.junit.jupiter.api.Assertions.*;

/**
 * Whether values fit the input Variables of a SourceCode, checked without creating an ExecContext. What the creation does
 * with the answer is in {@link CreateExecContextWithInputVariablesTest}.
 */
@Execution(ExecutionMode.CONCURRENT)
public class ExecContextInputVariablesCheckTest {

    // alpha - required, beta - nullable ('?')
    private static final List<ExecContextParams.Variable> INPUTS = List.of(variable("alpha", false), variable("beta", true));

    private static ExecContextParams.Variable variable(String name, boolean nullable) {
        final ExecContextParams.Variable v = new ExecContextParams.Variable();
        v.name = name;
        v.setNullable(nullable);
        return v;
    }

    @Test
    public void test_valuesFit() {
        assertEquals(List.of(), checkInputVariables(INPUTS, Map.of("alpha", new VariableValue("a"), "beta", new VariableValue("b"))));
        assertEquals(List.of(), checkInputVariables(INPUTS, Map.of("alpha", new VariableValue("a"), "beta", new VariableValue(null))),
                "a null for a nullable input");
        assertEquals(List.of(), checkInputVariables(List.of(), Map.of()));
    }

    @Test
    public void test_missingValue() {
        assertEquals(List.of("01.562.120 Tasks can't be created with execContext because SourceCode has input variable(s) which " +
                        "weren't initialized: beta. Supply a value for each of them, or initialize them before producing Tasks."),
                checkInputVariables(INPUTS, Map.of("alpha", new VariableValue("a"))));
        assertTrue(checkInputVariables(INPUTS, Map.of()).getFirst().contains("weren't initialized: alpha, beta."));
    }

    @Test
    public void test_undeclaredName() {
        assertEquals(List.of("01.562.122 Value(s) supplied for name(s) which the SourceCode doesn't declare as an input variable: " +
                        "gamma, declared: alpha, beta"),
                checkInputVariables(INPUTS, Map.of(
                        "alpha", new VariableValue("a"), "beta", new VariableValue("b"), "gamma", new VariableValue("c"))));
    }

    @Test
    public void test_nullForANotNullableInput() {
        assertEquals(List.of("01.562.124 Null supplied for input variable(s) which the SourceCode declares as not nullable (no '?'): " +
                        "alpha. Supply a value, or declare the variable with '?'."),
                checkInputVariables(INPUTS, Map.of("alpha", new VariableValue(null), "beta", new VariableValue("b"))));
    }

    @Test
    public void test_everyErrorIsReturned() {
        final List<ExecContextParams.Variable> inputs = List.of(variable("alpha", false), variable("beta", true), variable("delta", false));
        final List<String> errors = checkInputVariables(inputs, Map.of("alpha", new VariableValue(null), "gamma", new VariableValue("c"),
                "delta", new VariableValue("d")));

        assertEquals(List.of("01.562.120", "01.562.122", "01.562.124"), errors.stream().map(e -> e.substring(0, 10)).toList(),
                "the order in which the creation of an ExecContext checks them");
    }
}
