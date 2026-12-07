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

package ai.metaheuristic.ai.dispatcher.task;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.parallel.Execution;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.parallel.ExecutionMode.CONCURRENT;

/**
 * The timeout of the outputs of a Task - checked in TaskService.variableReceivingChecker(), it was a part of the JPQL of
 * TaskRepository.findForMissingResultVariables() before (2026-12-06): {@code :mills - t.resultResourceScheduledOn > 15000}.
 * A row is {@code t.id, t.resultResourceScheduledOn}.
 */
@Execution(CONCURRENT)
public class TaskServiceOutputsDueTest {

    private static final long NOW = 1_800_000_000_000L;

    private static Object[] row(long taskId, long resultResourceScheduledOn) {
        return new Object[]{taskId, resultResourceScheduledOn};
    }

    @Test
    public void test_dueOnlyPast15Seconds_asTheJpqlWas() {
        final List<Object[]> rows = List.of(
                row(1L, NOW - 15_001),
                row(2L, NOW - 15_000),
                row(3L, NOW - 1),
                row(4L, NOW),
                row(5L, NOW - 60_000));

        // strictly more than 15 s, as ':mills - t.resultResourceScheduledOn > 15000' was
        assertEquals(List.of(1L, 5L), TaskService.taskIdsWithOutputsDue(rows, NOW));
    }

    @Test
    public void test_neverScheduled_isDue() {
        // resultResourceScheduledOn is 0 until a result is stored - such a Task was selected by the JPQL as well
        assertEquals(List.of(7L), TaskService.taskIdsWithOutputsDue(List.<Object[]>of(row(7L, 0L)), NOW));
    }

    @Test
    public void test_theOrderOfTheRowsIsKept_andNumbersOfAnyTypeAreRead() {
        final List<Object[]> rows = List.of(
                new Object[]{30, NOW - 20_000},
                new Object[]{10L, (int) 0},
                new Object[]{20L, NOW - 16_000L});

        assertEquals(List.of(30L, 10L, 20L), TaskService.taskIdsWithOutputsDue(rows, NOW));
    }

    @Test
    public void test_noRows() {
        assertEquals(List.of(), TaskService.taskIdsWithOutputsDue(List.of(), NOW));
    }
}
