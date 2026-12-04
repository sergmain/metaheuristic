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
package ai.metaheuristic.ai.dispatcher.exec_context;

import ai.metaheuristic.ai.dispatcher.exec_context.ExecContextCloneService.CloneOptions;
import ai.metaheuristic.ai.dispatcher.exec_context.ExecContextCloneService.CloneStep;
import ai.metaheuristic.ai.dispatcher.exec_context.ExecContextCloneService.StepTimer;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.parallel.Execution;
import org.junit.jupiter.api.parallel.ExecutionMode;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;

/**
 * The step-timer contract of {@link ExecContextCloneService}, Spring-less: a step runs through the caller's
 * {@link StepTimer} exactly once and keeps its value and its exception; a timer that does not run the body once is
 * refused. The order of the steps in a real clone is covered by {@code ExecContextCloneStepsTest}.
 */
@Execution(ExecutionMode.CONCURRENT)
class ExecContextCloneStepTimerTest {

    @Test
    void test_none_runsTheBodyAndReturnsItsValue() {
        final AtomicInteger runs = new AtomicInteger();
        final String value = ExecContextCloneService.step(StepTimer.NONE, CloneStep.EC, () -> {
            runs.incrementAndGet();
            return "ec";
        });
        assertEquals("ec", value);
        assertEquals(1, runs.get());
    }

    @Test
    void test_step_theTimerSeesTheStep_theBodyRunsOnceOnTheCallingThread() {
        final List<CloneStep> seen = new ArrayList<>();
        final List<Thread> bodyThreads = new ArrayList<>();
        final StepTimer recording = (step, body) -> {
            seen.add(step);
            body.run();
        };
        // 072 Phase 15: was CloneStep.FILL - gone with the copying clone; VARIABLES is a step of a copy by reference
        final Integer value = ExecContextCloneService.step(recording, CloneStep.VARIABLES, () -> {
            bodyThreads.add(Thread.currentThread());
            return 23_483;
        });
        assertEquals(23_483, value);
        assertEquals(List.of(CloneStep.VARIABLES), seen);
        assertEquals(List.of(Thread.currentThread()), bodyThreads);
    }

    @Test
    void test_step_aBodyReturningNull_isAValue() {
        // 072 Phase 15: was CloneStep.TASKS_READ - gone with the copying clone
        assertNull(ExecContextCloneService.step(StepTimer.NONE, CloneStep.SEGMENTS, () -> null));
    }

    @Test
    void test_step_aTimerThatSkipsTheBody_isRefused() {
        final AtomicInteger runs = new AtomicInteger();
        final IllegalStateException e = assertThrows(IllegalStateException.class,
                () -> ExecContextCloneService.step((step, body) -> {}, CloneStep.SEGMENTS, runs::incrementAndGet));
        assertTrue(e.getMessage().startsWith("01.958.010 "), e.getMessage());
        assertTrue(e.getMessage().contains("SEGMENTS 0 time(s)"), e.getMessage());
        assertEquals(0, runs.get());
    }

    @Test
    void test_step_aTimerThatRunsTheBodyTwice_isRefused() {
        final IllegalStateException e = assertThrows(IllegalStateException.class,
                () -> ExecContextCloneService.step((step, body) -> {
                    body.run();
                    body.run();
                }, CloneStep.JOINS, () -> 1));
        assertTrue(e.getMessage().startsWith("01.958.010 "), e.getMessage());
        assertTrue(e.getMessage().contains("JOINS 2 time(s)"), e.getMessage());
    }

    @Test
    void test_step_whatTheBodyThrows_passesThroughTheTimer() {
        final IllegalArgumentException thrown = new IllegalArgumentException("Source ExecContext not found: 1");
        final IllegalArgumentException e = assertThrows(IllegalArgumentException.class,
                () -> ExecContextCloneService.step(StepTimer.NONE, CloneStep.EC, () -> {
                    throw thrown;
                }));
        assertSame(thrown, e);
    }

    @Test
    void test_stepRun_runsTheBodyThroughTheTimer() {
        final List<CloneStep> seen = new ArrayList<>();
        final AtomicInteger runs = new AtomicInteger();
        ExecContextCloneService.stepRun((step, body) -> {
            seen.add(step);
            body.run();
        }, CloneStep.FINALIZE, runs::incrementAndGet);
        assertEquals(List.of(CloneStep.FINALIZE), seen);
        assertEquals(1, runs.get());
    }

    @Test
    void test_options_noTimerByDefault_withStepTimerKeepsTheRest() {
        assertSame(StepTimer.NONE, CloneOptions.DEFAULTS.stepTimer());
        // 072 Phase 15: was assertSame(StepTimer.NONE, new CloneOptions(2, Set.of(7L)).stepTimer()); - the allow-list is gone
        assertSame(StepTimer.NONE, new CloneOptions(3).stepTimer());

        final StepTimer timer = (step, body) -> body.run();
        // 072 Phase 15: was final CloneOptions timed = new CloneOptions(2, Set.of(7L)).withStepTimer(timer);
        final CloneOptions timed = new CloneOptions(2).withStepTimer(timer);
        assertSame(timer, timed.stepTimer());
        assertEquals(2, timed.variableThreads());
        // 072 Phase 15: was assertEquals(Set.of(7L), timed.taskIdAllowList()); - the allow-list is gone
    }
}
