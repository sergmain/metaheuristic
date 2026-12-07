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

package ai.metaheuristic.ai.processor.event;

import ai.metaheuristic.ai.processor.ProcessorAndCoreData;
import ai.metaheuristic.ai.processor.data.ProcessorData;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.parallel.Execution;

import static org.junit.jupiter.api.Assertions.*;
import static org.junit.jupiter.api.parallel.ExecutionMode.CONCURRENT;

/**
 * equals of CleanTaskDirEvent is the dedup key of the cleaning queue of ProcessorTaskService, which runs with
 * checkForDouble==true: a Task dir of a core, whichever scan queued it. getId() is the tenant of the queue - the core.
 */
@Execution(CONCURRENT)
public class CleanTaskDirEventTest {

    private static final ProcessorAndCoreData.DispatcherUrl URL = new ProcessorAndCoreData.DispatcherUrl("http://localhost:64967");
    private static final ProcessorData.ProcessorCoreAndProcessorIdAndDispatcherUrlRef CORE_1 =
            new ProcessorData.ProcessorCoreAndProcessorIdAndDispatcherUrlRef(URL, "localhost-64967", 1L, "proc-1", 11L);
    private static final ProcessorData.ProcessorCoreAndProcessorIdAndDispatcherUrlRef CORE_2 =
            new ProcessorData.ProcessorCoreAndProcessorIdAndDispatcherUrlRef(URL, "localhost-64967", 1L, "proc-2", 12L);

    @Test
    public void test_equals_theTaskDirOfACore_whateverTheMomentOfTheScan() {
        final CleanTaskDirEvent first = new CleanTaskDirEvent(CORE_1, 318_193L, 1_000L);
        final CleanTaskDirEvent second = new CleanTaskDirEvent(CORE_1, 318_193L, 2_000L);

        assertEquals(first, second, "two scans queue one Task dir of a core once");
        assertEquals(first.hashCode(), second.hashCode());
    }

    @Test
    public void test_equals_anotherTask_or_anotherCore_isAnotherEvent() {
        final CleanTaskDirEvent event = new CleanTaskDirEvent(CORE_1, 318_193L, 1_000L);

        assertNotEquals(event, new CleanTaskDirEvent(CORE_1, 318_194L, 1_000L));
        assertNotEquals(event, new CleanTaskDirEvent(CORE_2, 318_193L, 1_000L), "the same id in the dir of another core is another Task dir");
    }

    @Test
    public void test_getId_isTheCore() {
        assertEquals(CORE_1, new CleanTaskDirEvent(CORE_1, 318_193L, 1_000L).getId());
        assertEquals(CORE_1, new CleanTaskDirEvent(CORE_1, 1L, 2_000L).getId(), "every Task dir of a core goes to one queue");
    }
}
