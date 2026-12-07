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

package ai.metaheuristic.ai.dispatcher.l2cache;

import ai.metaheuristic.ai.Consts;
import ai.metaheuristic.ai.MhComplexTestConfig;
import ai.metaheuristic.ai.MhSharedItTest;
import ai.metaheuristic.ai.SharedItEnv;
import ai.metaheuristic.ai.dispatcher.beans.Processor;
import ai.metaheuristic.ai.dispatcher.processor.ProcessorTxService;
import ai.metaheuristic.ai.dispatcher.repositories.ProcessorRepository;
import ai.metaheuristic.ai.spi.MhSpi;
import ai.metaheuristic.ai.yaml.processor_status.ProcessorStatusYaml;
import ai.metaheuristic.api.EnumsApi;
import ai.metaheuristic.commons.utils.GtiUtils;
import ai.metaheuristic.commons.yaml.task.TaskParamsYamlUtils;
import jakarta.persistence.EntityManagerFactory;
import org.ehcache.config.ResourceType;
import org.ehcache.config.SizedResourcePool;
import org.ehcache.config.units.EntryUnit;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.parallel.Execution;
import org.junit.jupiter.api.parallel.ExecutionMode;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.cache.test.autoconfigure.AutoConfigureCache;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;

import javax.cache.Cache;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Hibernate's L2 regions live in the CacheManager {@link MhL2CacheConfig} builds, and {@code MhShutdown.cleanUp()}
 * (the harness's per-test reset) clears them.
 *
 * @author Sergio Lissner
 * Date: 12/7/2026
 */
@SpringBootTest(classes = MhComplexTestConfig.class)
@ActiveProfiles({"dispatcher", "h2", "test", "mh-test-lm"})
@Execution(ExecutionMode.SAME_THREAD)
@AutoConfigureCache
public class MhL2CacheConfigTest extends MhSharedItTest {

    @Autowired private MhL2CacheConfig.MhL2CacheManager mhL2CacheManager;
    @Autowired private EntityManagerFactory entityManagerFactory;
    @Autowired private ProcessorTxService processorTxService;
    @Autowired private ProcessorRepository processorRepository;

    private static ProcessorStatusYaml processorStatus() {
        ProcessorStatusYaml.Env envYaml = new ProcessorStatusYaml.Env();
        envYaml.quotas.disabled = true;
        return new ProcessorStatusYaml(envYaml,
            new GtiUtils.GitStatusInfo(EnumsApi.GitStatus.not_found), "",
            ""+ UUID.randomUUID(), System.currentTimeMillis(),
            Consts.UNKNOWN_INFO, Consts.UNKNOWN_INFO, null, false,
            TaskParamsYamlUtils.UTILS.getDefault().getVersion(), EnumsApi.OS.unknown, Consts.UNKNOWN_INFO, null,
            null, null, null, null);
    }

    private static long heapEntries(Cache<?, ?> cache) {
        SizedResourcePool heap = cache.unwrap(org.ehcache.Cache.class).getRuntimeConfiguration().getResourcePools()
                .getPoolForResource(ResourceType.Core.HEAP);
        assertEquals(EntryUnit.ENTRIES, heap.getUnit());
        return heap.getSize();
    }

    @Test
    public void test_hibernateRegionsAreInTheMergedManager_andMhShutdownClearsThem() {
        Processor processor = processorTxService.createProcessor(
                "MhL2CacheConfigTest " + SharedItEnv.uniqueCode("L2CACHE"), "127.0.0.1", processorStatus());
        try {
            assertTrue(mhL2CacheManager.cacheManager().getURI().toString().startsWith(MhL2CacheUtils.CACHE_MANAGER_URI_PREFIX),
                    mhL2CacheManager.cacheManager().getURI().toString());

            Cache<Object, Object> region = mhL2CacheManager.cacheManager().getCache(Processor.class.getName());
            assertNotNull(region, "Processor region isn't in the merged manager");
            assertEquals(1000, heapEntries(region), "template-1000-1-day of ehcache.xml");

            // a load by id puts the entity into its L2 region
            assertTrue(processorRepository.findById(processor.id).isPresent());
            assertTrue(entityManagerFactory.getCache().contains(Processor.class, processor.id),
                    "PHASE #1: Processor #" + processor.id + " must be in Hibernate's L2 cache after a load");

            // clearing ONLY the merged manager's region empties Hibernate's L2 entry - so Hibernate's region is that one
            region.clear();
            assertFalse(entityManagerFactory.getCache().contains(Processor.class, processor.id),
                    "PHASE #2: Hibernate's Processor region must be the merged manager's region");

            assertTrue(processorRepository.findById(processor.id).isPresent());
            assertTrue(entityManagerFactory.getCache().contains(Processor.class, processor.id),
                    "PHASE #3: Processor #" + processor.id + " must be back in the L2 cache after a reload");

            MhSpi.cleanUpOnShutdown();
            assertFalse(entityManagerFactory.getCache().contains(Processor.class, processor.id),
                    "PHASE #4: MhShutdown.cleanUp() must clear Hibernate's L2 regions");
        }
        finally {
            processorRepository.deleteById(processor.id);
        }
    }
}
