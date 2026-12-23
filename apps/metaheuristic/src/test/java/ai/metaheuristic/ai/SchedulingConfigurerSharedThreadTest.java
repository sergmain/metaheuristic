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

package ai.metaheuristic.ai;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.parallel.Execution;
import org.junit.jupiter.api.parallel.ExecutionMode;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.annotation.SchedulingConfigurer;
import org.springframework.scheduling.config.ScheduledTaskRegistrar;

import java.time.Instant;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Pins what the shape of the configs in {@link Schedulers} gives: every one of them sets a single-thread executor of its own,
 * but Spring hands one registrar to all of them, so the last executor runs the tasks of all. That's why the clock of the
 * scheduler of SourceCodes has an executor outside the registrar.
 */
@Execution(ExecutionMode.CONCURRENT)
public class SchedulingConfigurerSharedThreadTest {

    private static final Map<String, String> THREADS = new ConcurrentHashMap<>();
    private static final CountDownLatch BOTH = new CountDownLatch(2);

    @Configuration
    @EnableScheduling
    public static class TwoConfigs {
        @Bean public SchedulingConfigurer first() { return configurer("first"); }
        @Bean public SchedulingConfigurer second() { return configurer("second"); }

        private static SchedulingConfigurer configurer(String name) {
            return (ScheduledTaskRegistrar registrar) -> {
                registrar.setScheduler(Executors.newSingleThreadScheduledExecutor(r -> Thread.ofPlatform().daemon().name("executor-of-" + name).unstarted(r)));
                registrar.addTriggerTask(
                        () -> {
                            if (THREADS.putIfAbsent(name, Thread.currentThread().getName()) == null) {
                                BOTH.countDown();
                            }
                        },
                        context -> Instant.now().plusMillis(50));
            };
        }
    }

    @Test
    public void test_oneExecutorRunsTheTasksOfEveryConfig() throws InterruptedException {
        try (AnnotationConfigApplicationContext ignored = new AnnotationConfigApplicationContext(TwoConfigs.class)) {
            assertTrue(BOTH.await(30, TimeUnit.SECONDS));
        }
        assertEquals(Map.of("first", "executor-of-second", "second", "executor-of-second"), Map.copyOf(THREADS));
    }
}
