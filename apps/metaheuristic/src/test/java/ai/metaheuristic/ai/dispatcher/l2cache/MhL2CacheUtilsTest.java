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

import org.ehcache.config.CacheConfiguration;
import org.ehcache.config.Configuration;
import org.ehcache.config.ResourceType;
import org.ehcache.config.SizedResourcePool;
import org.ehcache.config.units.EntryUnit;
import org.ehcache.expiry.ExpiryPolicy;
import org.ehcache.jsr107.EhcacheCachingProvider;
import org.ehcache.xml.XmlConfiguration;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.api.parallel.Execution;
import org.junit.jupiter.api.parallel.ExecutionMode;

import javax.cache.Cache;
import javax.cache.CacheManager;
import javax.cache.Caching;
import javax.cache.configuration.MutableConfiguration;
import java.net.URI;
import java.net.URL;
import java.net.URLClassLoader;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Spring-less tests of {@link MhL2CacheUtils}: the merge of MH's real {@code ehcache.xml} with module files from
 * {@code src/test/resources/l2cache/}, and the JCache CacheManager built from it.
 *
 * <p>Only {@link #test_clearLiveCacheManagers_clearsTheL2Caches} calls the static
 * {@code clearLiveCacheManagers()}, so no other method here asserts that an entry is present.
 */
@Execution(ExecutionMode.CONCURRENT)
public class MhL2CacheUtilsTest {

    private static final ClassLoader CL = MhL2CacheUtilsTest.class.getClassLoader();
    private static final String MODULE_ENTITY = "test.l2.ModuleEntity";
    private static final String EXEC_CONTEXT = "ai.metaheuristic.ai.dispatcher.beans.ExecContextImpl";

    private static URL resource(String name) {
        URL url = CL.getResource(name);
        assertNotNull(url, "test resource " + name + " wasn't found");
        return url;
    }

    private static URL base() {
        return resource(MhL2CacheUtils.BASE_CONFIG);
    }

    private static URL module(String file) {
        return resource("l2cache/" + file);
    }

    private static XmlConfiguration mergedConfiguration(String... moduleFiles) {
        List<MhL2CacheUtils.ConfigSource> modules = Arrays.stream(moduleFiles).map(f -> MhL2CacheUtils.parse(module(f))).toList();
        return new XmlConfiguration(MhL2CacheUtils.merge(MhL2CacheUtils.parse(base()), modules), CL);
    }

    private static CacheConfiguration<?, ?> cacheConfig(XmlConfiguration cfg, String alias) {
        CacheConfiguration<?, ?> c = cfg.getCacheConfigurations().get(alias);
        assertNotNull(c, "cache '" + alias + "' isn't in the merged configuration");
        return c;
    }

    private static long heapEntries(CacheConfiguration<?, ?> cfg) {
        SizedResourcePool heap = cfg.getResourcePools().getPoolForResource(ResourceType.Core.HEAP);
        assertEquals(EntryUnit.ENTRIES, heap.getUnit());
        return heap.getSize();
    }

    private static long heapEntries(Cache<?, ?> cache) {
        assertNotNull(cache);
        return heapEntries(cache.unwrap(org.ehcache.Cache.class).getRuntimeConfiguration());
    }

    @SuppressWarnings("unchecked")
    private static Duration ttl(CacheConfiguration<?, ?> cfg) {
        return ((ExpiryPolicy<Object, Object>) cfg.getExpiryPolicy()).getExpiryForCreation("k", "v");
    }

    @Test
    public void test_merge_addsModuleCachesAndKeepsBaseCaches() {
        XmlConfiguration cfg = mergedConfiguration("module-caches.xml");

        assertEquals(200, heapEntries(cacheConfig(cfg, EXEC_CONTEXT)), "a cache of ehcache.xml stays as declared there");
        assertEquals(Duration.ofHours(1), ttl(cacheConfig(cfg, EXEC_CONTEXT)));

        assertEquals(1000, heapEntries(cacheConfig(cfg, MODULE_ENTITY)));
        assertEquals(Duration.ofHours(1), ttl(cacheConfig(cfg, MODULE_ENTITY)));

        assertEquals(200, heapEntries(cacheConfig(cfg, "test.l2.OnBaseTemplate")), "a module cache resolves a template of ehcache.xml");
        assertEquals(Duration.ofHours(1), ttl(cacheConfig(cfg, "test.l2.OnBaseTemplate")));

        assertEquals(33, heapEntries(cacheConfig(cfg, "test.l2.OnModuleTemplate")), "a module cache resolves the module's own template");
        assertEquals(Duration.ofMinutes(3), ttl(cacheConfig(cfg, "test.l2.OnModuleTemplate")));
    }

    @Test
    public void test_merge_leavesItsInputsUnchanged() {
        MhL2CacheUtils.ConfigSource base = MhL2CacheUtils.parse(base());
        MhL2CacheUtils.ConfigSource module = MhL2CacheUtils.parse(module("module-caches.xml"));
        int baseChildren = base.document().getDocumentElement().getChildNodes().getLength();
        int moduleChildren = module.document().getDocumentElement().getChildNodes().getLength();

        MhL2CacheUtils.merge(base, List.of(module));

        assertEquals(baseChildren, base.document().getDocumentElement().getChildNodes().getLength());
        assertEquals(moduleChildren, module.document().getDocumentElement().getChildNodes().getLength());
    }

    @Test
    public void test_merge_prefixedModule_namespaceIsFixedUp() {
        XmlConfiguration cfg = mergedConfiguration("module-prefixed.xml");
        assertEquals(7, heapEntries(cacheConfig(cfg, "test.l2.Prefixed")));
    }

    @Test
    public void test_merge_aliasOfBase_fails() {
        IllegalStateException e = assertThrows(IllegalStateException.class, () -> mergedConfiguration("module-duplicate-of-base.xml"));
        assertTrue(e.getMessage().startsWith("01.731.060 cache 'ai.metaheuristic.ai.dispatcher.beans.Account' is declared twice"), e.getMessage());
        assertTrue(e.getMessage().contains("ehcache.xml"), e.getMessage());
        assertTrue(e.getMessage().contains("module-duplicate-of-base.xml"), e.getMessage());
    }

    @Test
    public void test_merge_aliasOfOtherModule_fails() {
        IllegalStateException e = assertThrows(IllegalStateException.class,
                () -> mergedConfiguration("module-caches.xml", "module-duplicate-of-module.xml"));
        assertTrue(e.getMessage().startsWith("01.731.060 cache 'test.l2.ModuleEntity' is declared twice"), e.getMessage());
        assertTrue(e.getMessage().contains("module-caches.xml"), e.getMessage());
        assertTrue(e.getMessage().contains("module-duplicate-of-module.xml"), e.getMessage());
    }

    @Test
    public void test_merge_serviceInModule_fails() {
        IllegalStateException e = assertThrows(IllegalStateException.class, () -> mergedConfiguration("module-with-service.xml"));
        assertTrue(e.getMessage().startsWith("01.731.050 "), e.getMessage());
        assertTrue(e.getMessage().contains("<service>"), e.getMessage());
    }

    @Test
    public void test_merge_wrongRoot_fails() {
        IllegalStateException e = assertThrows(IllegalStateException.class, () -> mergedConfiguration("module-wrong-root.xml"));
        assertTrue(e.getMessage().startsWith("01.731.070 "), e.getMessage());
        assertTrue(e.getMessage().contains("module-wrong-root.xml"), e.getMessage());
    }

    /**
     * What Hibernate's JCacheRegionFactory does for a region no file declares (missing_cache_strategy=create):
     * {@code createCache(region, new MutableConfiguration<>())}. The default-template of ehcache.xml must bound it.
     */
    @Test
    public void test_createL2CacheManager_regionCreatedOnTheFlyGetsDefaultTemplate() {
        CacheManager cm = MhL2CacheUtils.createL2CacheManager(base(), List.of(module("module-caches.xml")), CL);
        try {
            Cache<Object, Object> created = cm.createCache("test.l2.Undeclared", new MutableConfiguration<>());
            assertEquals(100, heapEntries(created), "jsr107:defaults default-template of ehcache.xml");

            assertEquals(1000, heapEntries(cm.getCache(MODULE_ENTITY)));
            assertEquals(200, heapEntries(cm.getCache(EXEC_CONTEXT)));
        }
        finally {
            MhL2CacheUtils.release(cm);
        }
    }

    /**
     * Pins the reason the merge works on XML documents: a configuration rebuilt through {@code derive()} is not an
     * {@code XmlConfiguration}, and Ehcache's JSR-107 layer then ignores the default-template - an undeclared region
     * gets an unbounded heap. If this ever fails, Ehcache started honouring templates for derived configurations.
     */
    @Test
    public void test_derivedConfiguration_losesDefaultTemplate() {
        Configuration derived = new XmlConfiguration(base(), CL).derive().build();
        EhcacheCachingProvider provider = (EhcacheCachingProvider) Caching.getCachingProvider(EhcacheCachingProvider.class.getName(), CL);
        CacheManager cm = provider.getCacheManager(URI.create("urn:mh:l2-ehcache-test:derived:" + UUID.randomUUID()), derived);
        try {
            Cache<Object, Object> created = cm.createCache("test.l2.UndeclaredDerived", new MutableConfiguration<>());
            assertEquals(Long.MAX_VALUE, heapEntries(created));
        }
        finally {
            cm.close();
        }
    }

    @Test
    public void test_createL2CacheManager_eachManagerIsSeparate() {
        CacheManager cm1 = MhL2CacheUtils.createL2CacheManager(base(), List.of(module("module-caches.xml")), CL);
        CacheManager cm2 = MhL2CacheUtils.createL2CacheManager(base(), List.of(module("module-caches.xml")), CL);
        try {
            assertNotEquals(cm1.getURI(), cm2.getURI());
            assertTrue(cm1.getURI().toString().startsWith(MhL2CacheUtils.CACHE_MANAGER_URI_PREFIX), cm1.getURI().toString());

            cm1.<Object, Object>getCache(MODULE_ENTITY).put(1L, "v1");
            assertFalse(cm2.<Object, Object>getCache(MODULE_ENTITY).containsKey(1L));
        }
        finally {
            MhL2CacheUtils.release(cm1);
            MhL2CacheUtils.release(cm2);
        }
    }

    @Test
    public void test_clearLiveCacheManagers_clearsTheL2Caches() {
        CacheManager cm = MhL2CacheUtils.createL2CacheManager(base(), List.of(module("module-caches.xml")), CL);
        try {
            Cache<Object, Object> cache = cm.getCache(MODULE_ENTITY);
            cache.put(1L, "v");
            assertTrue(cache.containsKey(1L));

            MhL2CacheUtils.clearLiveCacheManagers();

            assertFalse(cache.containsKey(1L));
        }
        finally {
            MhL2CacheUtils.release(cm);
        }
    }

    @Test
    public void test_release_afterHibernateClosedTheManager_isNoOp() {
        CacheManager cm = MhL2CacheUtils.createL2CacheManager(base(), List.of(), CL);
        // Hibernate 7.4's JCacheRegionFactory.releaseFromUse() closes the manager when the SessionFactory closes
        cm.close();
        assertDoesNotThrow(() -> MhL2CacheUtils.release(cm));
        assertTrue(cm.isClosed());
        assertDoesNotThrow(MhL2CacheUtils::clearLiveCacheManagers);
    }

    @Test
    public void test_createL2CacheManager_fromClassLoader_sameFileTwiceIsOneModule(@TempDir Path dir) throws Exception {
        Files.copy(Path.of(module("module-caches.xml").toURI()), dir.resolve(MhL2CacheUtils.MODULE_CONFIG));
        URL dirUrl = dir.toUri().toURL();
        try (URLClassLoader parent = new URLClassLoader(new URL[]{dirUrl}, CL);
             URLClassLoader child = new URLClassLoader(new URL[]{dirUrl}, parent)) {
            assertEquals(2, Collections.list(child.getResources(MhL2CacheUtils.MODULE_CONFIG)).size(),
                    "fixture: the class loader must report the same file twice");

            CacheManager cm = MhL2CacheUtils.createL2CacheManager(child);
            try {
                assertEquals(1000, heapEntries(cm.getCache(MODULE_ENTITY)));
                assertEquals(200, heapEntries(cm.getCache(EXEC_CONTEXT)));
            }
            finally {
                MhL2CacheUtils.release(cm);
            }
        }
    }
}
