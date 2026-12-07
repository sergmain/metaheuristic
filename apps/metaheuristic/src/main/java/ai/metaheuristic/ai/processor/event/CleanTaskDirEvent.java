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

import ai.metaheuristic.ai.processor.data.ProcessorData;
import ai.metaheuristic.commons.utils.threads.EventWithId;
import lombok.AllArgsConstructor;
import lombok.EqualsAndHashCode;

/**
 * A Task dir to clean by SourceCode's 'clean' and Functions' cleaning policies. Queued by ProcessorTaskDirCleaner,
 * cleaned by ProcessorTaskService.applyCleaning() - the processFunc of the cleaning queue of ProcessorTaskService.
 * The tenant of the queue is the core of a Dispatcher, so the Task dirs of a core are cleaned one by one.
 *
 * <p>❗ equals is the dedup key of the queue, which runs with checkForDouble==true: a Task dir of a core is queued once,
 * whichever scan queued it - the moment of the scan isn't a part of the key. taskId is compared first, it's what tells
 * two events of a core apart.
 * The key is the taskId only (the user, 2026-12-06) - a queue is per core, so within a queue a taskId is one Task dir.
 * Was: {@code @EqualsAndHashCode(of = {"taskId", "core"})}.
 */
@AllArgsConstructor
@EqualsAndHashCode(of = {"taskId"})
public class CleanTaskDirEvent implements EventWithId<ProcessorData.ProcessorCoreAndProcessorIdAndDispatcherUrlRef> {
    public final ProcessorData.ProcessorCoreAndProcessorIdAndDispatcherUrlRef core;
    public final long taskId;
    /** the moment of the scan which queued the Task dir - the policies with a timeout are judged by it */
    public final long now;

    @Override
    public ProcessorData.ProcessorCoreAndProcessorIdAndDispatcherUrlRef getId() {
        return core;
    }
}
