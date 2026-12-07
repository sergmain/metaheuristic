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

package ai.metaheuristic.ai.processor;

import ai.metaheuristic.ai.Consts;
import ai.metaheuristic.ai.Enums;
import ai.metaheuristic.ai.Globals;
import ai.metaheuristic.ai.processor.data.ProcessorData;
import ai.metaheuristic.ai.processor.event.CleanTaskDirEvent;
import ai.metaheuristic.ai.processor.processor_environment.ProcessorEnvironment;
import ai.metaheuristic.ai.yaml.metadata.MetadataParamsYaml;
import ai.metaheuristic.commons.utils.DigitUtils;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Service;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.LongConsumer;
import java.util.function.LongFunction;
import java.util.stream.Stream;

/**
 * Applies SourceCode's 'clean' and Functions' cleaning policies to every Task dir on disk, the dirs of Tasks of
 * FINISHED ExecContexts - which are never loaded, so ArtifactCleanerAtProcessor.fixedDelay() doesn't see them -
 * included. It's what applies a policy with a timeout, FULL_AFTER_ONE_WEEK, to every Task. Started every 12 hours by
 * Schedulers.ProcessorSchedulers, never as a part of the startup.
 *
 * <p>One virtual thread per group dir - the top-level part of a taskId, 41 in task/localhost-64967/41/456 - and the
 * Task dirs of a group are processed one by one inside it, not a thread per Task dir.
 *
 * <p>The scan only queues (the user, 2026-12-06): every Task dir it finds goes to the cleaning queue of
 * ProcessorTaskService as a CleanTaskDirEvent, and the cleaning itself - under the lock of the Task - is done by the
 * queue's processFunc, ProcessorTaskService.applyCleaning(), one Task dir after another per core. The lock of a Task is
 * never taken here.
 *
 * <p>Error code prefix: {@code 01.337.} (unique to this class).
 */
@Service
@Slf4j
@Profile("processor")
@RequiredArgsConstructor(onConstructor_={@Autowired})
public class ProcessorTaskDirCleaner {

    private final Globals globals;
    private final ProcessorEnvironment processorEnvironment;
    private final ProcessorTaskService processorTaskService;

    private final AtomicBoolean inProgress = new AtomicBoolean();

    // Was: record ScanResult(taskDirs, deletedTaskDirs, deletedAssetDirs) - what a scan did:
    //  @param taskDirs Task dirs which were looked at
    //  @param deletedTaskDirs Task dirs which were deleted as a whole
    //  @param deletedAssetDirs Task dirs whose 'asset' sub-dir was deleted
    // The scan only queues now - a scan tells how many Task dirs it queued, what is done with each one is logged by the
    // cleaning itself, see ProcessorTaskService.applyCleaning().

    /**
     * Starts cleanByPolicies() in a virtual thread of its own and returns at once - a scan of every Task dir may take
     * minutes, and the thread of a scheduler must not be held for that long. A scan which is still running isn't
     * started a second time.
     * The cleaning queue may still be busy with what the previous scan queued - a Task dir which is still queued isn't
     * queued again, see ProcessorTaskService.cleaningQueue.
     */
    public void startCleaningByPolicies() {
        if (!inProgress.compareAndSet(false, true)) {
            log.info("01.337.020 the previous cleaning of Task dirs by policies is still in progress");
            return;
        }
        Thread.ofVirtual().name("task-dir-cleaner").start(() -> {
            try {
                cleanByPolicies();
            }
            catch (Throwable th) {
                log.error("01.337.040 Error while cleaning Task dirs by policies", th);
            }
            finally {
                inProgress.set(false);
            }
        });
    }

    public void cleanByPolicies() {
        if (!globals.processor.enabled) {
            return;
        }
        // one moment for the whole scan - the policies with a timeout are judged by it
        final long now = System.currentTimeMillis();
        for (ProcessorData.ProcessorCoreAndProcessorIdAndDispatcherUrlRef core : processorEnvironment.getProcessorEnv().metadataParams().getAllEnabledRefsForCores()) {
            final MetadataParamsYaml.ProcessorSession processorState = processorEnvironment.getProcessorEnv().metadataParams().processorStateByDispatcherUrl(core);
            final Path dispatcherDir = globals.processorPath.resolve(core.coreCode).resolve(Consts.TASK_DIR).resolve(processorState.dispatcherCode);
            final long mills = System.currentTimeMillis();
            // was: applyCleaning() of each Task dir right here, in the thread of its group dir
            final long queued = scanDispatcherDir(dispatcherDir,
                    taskId -> processorTaskService.putToCleaningQueue(new CleanTaskDirEvent(core, taskId, now)));
            log.info("01.337.060 core {}, {}: {} Task dir(s) queued for cleaning, {} ms",
                    core.coreCode, core.dispatcherUrl.url, queued, System.currentTimeMillis() - mills);
        }
    }

    /**
     * Scans the dir of a dispatcher in a core, {processorPath}/{core}/task/{dispatcherCode}: a virtual thread per group
     * dir, and in it the Task dirs one by one. Only dirs with numeric names are taken - the names are the two parts of
     * a taskId, see DirUtils.getPoweredPath(). Returns when every group is done.
     * Path-based and static on purpose - it's testable without a Spring context.
     *
     * @param onTaskDir gets the id of every Task dir found - cleanByPolicies() queues it for cleaning. Was: "@param cleaner
     *                  applies the cleaning which is due for a Task, by its id, and tells what was done"
     * @return the number of Task dirs found
     */
    public static long scanDispatcherDir(Path dispatcherDir, LongConsumer onTaskDir) {
        if (Files.notExists(dispatcherDir)) {
            return 0;
        }
        final List<Future<Long>> futures = new ArrayList<>();
        try (ExecutorService executor = Executors.newVirtualThreadPerTaskExecutor()) {
            for (Path groupDir : numericDirs(dispatcherDir)) {
                futures.add(executor.submit(() -> scanGroupDir(groupDir, onTaskDir)));
            }
        }
        // close() of the executor waited for every group
        return futures.stream().mapToLong(ProcessorTaskDirCleaner::resultOf).sum();
    }

    /**
     * The Task dirs of one group dir, one by one. An error with one Task doesn't stop the rest of the group.
     */
    public static long scanGroupDir(Path groupDir, LongConsumer onTaskDir) {
        final long group = Long.parseLong(groupDir.getFileName().toString());
        long found = 0;
        for (Path taskDir : numericDirs(groupDir)) {
            final long taskId = group * DigitUtils.DIV + Long.parseLong(taskDir.getFileName().toString());
            try {
                onTaskDir.accept(taskId);
            }
            catch (Throwable th) {
                log.error("01.337.080 Error while queueing dir of task #" + taskId + " for cleaning", th);
            }
            found++;
        }
        return found;
    }

    /** @return the sub-dirs of dir whose names are numbers, in the order of those numbers */
    public static List<Path> numericDirs(Path dir) {
        try (Stream<Path> stream = Files.list(dir)) {
            return stream.filter(Files::isDirectory)
                    .filter(p -> isNumber(p.getFileName().toString()))
                    .sorted(Comparator.comparingLong(p -> Long.parseLong(p.getFileName().toString())))
                    .toList();
        }
        catch (IOException e) {
            log.warn("01.337.100 dir {} can't be listed: {}", dir, e.toString());
            return List.of();
        }
    }

    private static boolean isNumber(String s) {
        // 18 digits at most - always a long
        return !s.isEmpty() && s.length() <= 18 && s.chars().allMatch(Character::isDigit);
    }

    private static long resultOf(Future<Long> future) {
        try {
            return future.get();
        }
        catch (Throwable th) {
            log.error("01.337.120 Error while scanning a group of Task dirs", th);
            return 0;
        }
    }
}
