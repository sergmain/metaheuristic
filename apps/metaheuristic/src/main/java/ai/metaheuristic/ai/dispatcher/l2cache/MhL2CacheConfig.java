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

import lombok.extern.slf4j.Slf4j;
import org.hibernate.cache.jcache.ConfigSettings;
import org.springframework.boot.hibernate.autoconfigure.HibernatePropertiesCustomizer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;
import org.springframework.util.ClassUtils;

import javax.cache.CacheManager;
import java.util.Objects;

/**
 * Hands Hibernate an explicit L2 CacheManager built from MH's {@code ehcache.xml} merged with every module's
 * {@code mh-ehcache-cfg.xml} (see {@link MhL2CacheUtils}).
 *
 * <p>With {@code hibernate.javax.cache.cache_manager} set, Hibernate's {@code JCacheRegionFactory} uses this
 * manager and ignores {@code hibernate.javax.cache.uri} / {@code hibernate.javax.cache.provider}; those properties
 * stay in {@code application.properties} for a context without the dispatcher profile.
 *
 * <p>The manager is exposed wrapped in {@link MhL2CacheManager}, not as a {@code javax.cache.CacheManager} bean:
 * Spring Boot's cache auto-configuration (MH has {@code @EnableCaching}) adopts any {@code javax.cache.CacheManager}
 * bean it finds, and Spring's caches must not land in Hibernate's L2 manager.
 *
 * <p>Error code prefix: {@code 01.732.} (unique to this class).
 *
 * @author Sergio Lissner
 * Date: 12/7/2026
 */
@Configuration
@Profile("dispatcher")
@Slf4j
public class MhL2CacheConfig {

    /**
     * Closed by Spring at context shutdown (inferred {@code close()}). Hibernate closes the manager too when its
     * SessionFactory closes; the second close is a no-op in Ehcache.
     */
    public record MhL2CacheManager(CacheManager cacheManager) implements AutoCloseable {
        @Override
        public void close() {
            MhL2CacheUtils.release(cacheManager);
        }
    }

    @Bean
    public MhL2CacheManager mhL2CacheManager() {
        ClassLoader classLoader = Objects.requireNonNull(ClassUtils.getDefaultClassLoader());
        CacheManager cacheManager = MhL2CacheUtils.createL2CacheManager(classLoader);
        log.info("01.732.010 Hibernate L2 CacheManager {} created, caches declared: {}", cacheManager.getURI(), cacheManager.getCacheNames());
        return new MhL2CacheManager(cacheManager);
    }

    @Bean
    public HibernatePropertiesCustomizer mhL2CacheHibernatePropertiesCustomizer(MhL2CacheManager mhL2CacheManager) {
        return props -> props.put(ConfigSettings.CACHE_MANAGER, mhL2CacheManager.cacheManager());
    }
}
