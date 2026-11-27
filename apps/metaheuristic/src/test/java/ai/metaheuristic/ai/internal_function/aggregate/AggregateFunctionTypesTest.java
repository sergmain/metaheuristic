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

package ai.metaheuristic.ai.internal_function.aggregate;

import ai.metaheuristic.api.EnumsApi;
import ai.metaheuristic.api.data.SourceCodeGraph;
import ai.metaheuristic.api.data.exec_context.ExecContextParams;
import ai.metaheuristic.commons.graph.source_code_graph.SourceCodeGraphFactory;
import ai.metaheuristic.commons.utils.MetaUtils;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.parallel.Execution;
import org.junit.jupiter.api.parallel.ExecutionMode;

import java.util.List;
import java.util.Map;

import static ai.metaheuristic.ai.dispatcher.internal_functions.aggregate.AggregateFunction.VARIABLES;
import static ai.metaheuristic.ai.dispatcher.internal_functions.aggregate.AggregateFunction.VARIABLE_TYPES;
import static ai.metaheuristic.ai.dispatcher.internal_functions.aggregate.AggregateFunction.getNamesOfVariables;
import static ai.metaheuristic.ai.dispatcher.internal_functions.aggregate.AggregateFunction.getNamesOfVariablesByTypes;
import static ai.metaheuristic.ai.dispatcher.internal_functions.aggregate.AggregateFunction.getTypesOfVariables;
import static ai.metaheuristic.ai.dispatcher.internal_functions.aggregate.AggregateFunction.unionOfNames;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

/**
 * mh.aggregate's meta "variable-types": the names of every process output of the ExecContext that declares one of the
 * listed types, nested processes included, each once.
 *
 * @author Sergio Lissner
 * Date: 11/27/2026
 */
@Execution(ExecutionMode.CONCURRENT)
public class AggregateFunctionTypesTest {

    // one branch per line; each branch writes one of two typed outputs - the shape of a per-line score collected at
    // the top level
    private static final String MHSC = """
            source "test-aggregate-by-type-1.0" {
                variables {
                    <- lines
                    -> scores: type=t-scores, ext=".txt"
                }
                split := internal mh.batch-line-splitter {
                    meta number-of-lines-per-task = "1",
                         variable-for-splitting = "lines",
                         output-is-dynamic = "true",
                         output-variable = "line",
                         is-array = "false"
                    sequential {
                        step := internal mh.nop {
                            <- line
                            -> kind: ext=".txt"
                        }
                        gate := internal mh.nop {
                            parallel {
                                solved := internal mh.nop {
                                    sequential {
                                        score := internal mh.nop {
                                            <- line
                                            -> scoreSolved: type=t-score, ext=".json",
                                               note: type=t-note, ext=".txt"
                                        }
                                    }
                                }
                                unsolved := internal mh.nop {
                                    sequential {
                                        no-score := internal mh.nop {
                                            <- line
                                            -> scoreUnsolved: type=t-score, ext=".json"
                                        }
                                        again := internal mh.nop {
                                            <- line
                                            -> scoreSolved: type=t-score, ext=".json"
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
                gather := internal mh.aggregate {
                    meta variable-types = "t-score",
                         type = "text"
                    -> scores: type=t-scores, ext=".txt"
                }
            }
            """;

    private static SourceCodeGraph graph() {
        return SourceCodeGraphFactory.parse(EnumsApi.SourceCodeLang.mhsc, MHSC);
    }

    private static ExecContextParams params() {
        final SourceCodeGraph g = graph();
        final ExecContextParams params = new ExecContextParams();
        params.processes.addAll(g.processes);
        params.groups.addAll(g.groups);
        return params;
    }

    private static ExecContextParams.Variable typed(String name, String type) {
        final ExecContextParams.Variable v = new ExecContextParams.Variable(name);
        v.type = type;
        return v;
    }

    @Test
    public void test_byType_collectsTheOutputsOfNestedProcesses_eachNameOnce() {
        assertEquals(List.of("scoreSolved", "scoreUnsolved"), getNamesOfVariablesByTypes(params(), List.of("t-score")),
                "both branches' scores, 3 levels below the splitter; scoreSolved is declared twice and collected once");
    }

    @Test
    public void test_byType_severalTypes_inDeclarationOrder() {
        assertEquals(List.of("scoreSolved", "note", "scoreUnsolved"),
                getNamesOfVariablesByTypes(params(), List.of("t-note", "t-score")));
    }

    @Test
    public void test_byType_theTypeOfTheTopLevelOutput() {
        assertEquals(List.of("scores"), getNamesOfVariablesByTypes(params(), List.of("t-scores")));
    }

    @Test
    public void test_byType_noneForATypeNothingDeclares() {
        assertEquals(List.of(), getNamesOfVariablesByTypes(params(), List.of("t-absent")));
        assertEquals(List.of(), getNamesOfVariablesByTypes(params(), List.of()));
        assertEquals(List.of(), getNamesOfVariablesByTypes(new ExecContextParams(), List.of("t-score")));
    }

    @Test
    public void test_byType_anOutputWithNoTypeIsNeverCollected() {
        // 'kind' declares no type
        assertEquals(List.of(), getNamesOfVariablesByTypes(params(), List.of("")));
    }

    @Test
    public void test_byType_theBodiesOfGroups() {
        final ExecContextParams params = new ExecContextParams();
        final ExecContextParams.Process top = new ExecContextParams.Process("top", "top", "1",
                new ExecContextParams.FunctionDefinition("mh.nop", EnumsApi.FunctionExecContext.internal));
        top.outputs.add(typed("fromTop", "t-score"));
        params.processes.add(top);

        final ExecContextParams.Group group = new ExecContextParams.Group("g");
        final ExecContextParams.Process body = new ExecContextParams.Process("body", "body", "1,2",
                new ExecContextParams.FunctionDefinition("mh.nop", EnumsApi.FunctionExecContext.internal));
        body.outputs.add(typed("fromGroup", "t-score"));
        body.outputs.add(typed("fromTop", "t-score"));
        group.body.add(body);
        params.groups.add(group);

        assertEquals(List.of("fromTop", "fromGroup"), getNamesOfVariablesByTypes(params, List.of("t-score")));
    }

    @Test
    public void test_theGatherOfTheFlow_declaresItsTypeAsMeta() {
        final ExecContextParams.Process gather = graph().processes.stream()
                .filter(p -> "gather".equals(p.processCode)).findFirst().orElseThrow();
        assertEquals(List.of("t-score"), getTypesOfVariables(gather.metas));
        assertNull(getNamesOfVariables(gather.metas), "no meta 'variables' - collected by type only");
        assertEquals("text", MetaUtils.getValue(gather.metas, "type"));
    }

    @Test
    public void test_getTypesOfVariables() {
        assertNull(getTypesOfVariables(List.of()));
        assertNull(getTypesOfVariables(List.of(Map.of(VARIABLE_TYPES, ""))));
        assertNull(getTypesOfVariables(List.of(Map.of(VARIABLE_TYPES, " "))));
        assertNull(getTypesOfVariables(List.of(Map.of(VARIABLE_TYPES, " , "))));
        assertNull(getTypesOfVariables(List.of(Map.of(VARIABLES, "aaa"))));

        assertEquals(List.of("t-score"), getTypesOfVariables(List.of(Map.of(VARIABLE_TYPES, "t-score"))));
        assertEquals(List.of("t-score", "mh.metrics"), getTypesOfVariables(List.of(Map.of(VARIABLE_TYPES, " t-score , mh.metrics "))));
        assertEquals(List.of("t-score"), getTypesOfVariables(List.of(Map.of(VARIABLE_TYPES, "t-score,t-score"))));
    }

    @Test
    public void test_unionOfNames_variablesFirst_eachNameOnce() {
        assertEquals(List.of("a", "b", "c"), unionOfNames(List.of("a", "b"), List.of("b", "c")));
        assertEquals(List.of("a"), unionOfNames(List.of("a"), null));
        assertEquals(List.of("c"), unionOfNames(null, List.of("c")));
        assertEquals(List.of(), unionOfNames(null, List.of()));
        assertEquals(List.of(), unionOfNames(null, null));
    }
}
