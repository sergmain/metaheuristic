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

import org.ehcache.jsr107.EhcacheCachingProvider;
import org.ehcache.xml.XmlConfiguration;
import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.Node;
import org.w3c.dom.NodeList;
import org.xml.sax.SAXException;

import javax.cache.Cache;
import javax.cache.CacheManager;
import javax.cache.Caching;
import javax.xml.parsers.DocumentBuilderFactory;
import javax.xml.parsers.ParserConfigurationException;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.net.URI;
import java.net.URL;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Builds Hibernate's L2 JCache CacheManager from MH's {@code ehcache.xml} plus the {@code mh-ehcache-cfg.xml}
 * every module (Legal, ...) ships at the root of its jar.
 *
 * <p>The merge is done on the XML documents, not on Ehcache's configuration objects. Ehcache's JSR-107 layer
 * ({@code org.ehcache.jsr107.ConfigurationMerger}) applies the {@code <jsr107:defaults default-template=...>} of
 * {@code ehcache.xml} only when the configuration it gets is an {@link XmlConfiguration} instance. A configuration
 * rebuilt through {@code Configuration.derive()} is not one, so every region Hibernate creates on the fly (the
 * cacheable entities no file declares) would get {@code heap(Long.MAX_VALUE)} entries with no expiry - the
 * unbounded-heap state of 2026-10-20. Merging the DOM and handing the result to
 * {@code new XmlConfiguration(Document, ClassLoader)} keeps the default template in force.
 *
 * <p>Rules for a module's file:
 * <ul>
 *     <li>its root is an Ehcache {@code <config>};</li>
 *     <li>it declares only {@code <cache>} and {@code <cache-template>} elements - services, persistence,
 *     thread pools and the JSR-107 defaults belong to MH's {@code ehcache.xml};</li>
 *     <li>a cache alias or a template name already declared by {@code ehcache.xml} or by another module fails
 *     the start;</li>
 *     <li>a {@code uses-template} may name a template of {@code ehcache.xml}: after the merge every template is
 *     in one document.</li>
 * </ul>
 *
 * <p>Every manager created here is registered until it is released, so {@code MhShutdown.cleanUp()} can clear
 * Hibernate's L2 caches between tests: the manager lives under its own URI, not under the provider's default
 * one that {@code Caching.getCachingProvider().getCacheManager()} returns.
 *
 * <p>Error code prefix: {@code 01.731.} (unique to this class).
 *
 * @author Sergio Lissner
 * Date: 12/7/2026
 */
public final class MhL2CacheUtils {

    public static final String BASE_CONFIG = "ehcache.xml";
    public static final String MODULE_CONFIG = "mh-ehcache-cfg.xml";
    public static final String EHCACHE_NS = "http://www.ehcache.org/v3";
    public static final String CACHE_MANAGER_URI_PREFIX = "urn:mh:l2-ehcache:";

    private static final String CONFIG = "config";
    private static final String CACHE = "cache";
    private static final String CACHE_TEMPLATE = "cache-template";

    private static final AtomicLong CACHE_MANAGER_SEQ = new AtomicLong();
    private static final Set<CacheManager> LIVE_CACHE_MANAGERS = ConcurrentHashMap.newKeySet();

    private MhL2CacheUtils() {
    }

    /**
     * @param name     where the document came from - used in error messages only
     * @param document a namespace-aware DOM of an Ehcache XML configuration
     */
    public record ConfigSource(String name, Document document) {
    }

    /**
     * Locates {@code ehcache.xml} and every {@code mh-ehcache-cfg.xml} through {@code classLoader}, merges them and
     * creates the CacheManager.
     */
    public static CacheManager createL2CacheManager(ClassLoader classLoader) {
        URL base = classLoader.getResource(BASE_CONFIG);
        if (base == null) {
            throw new IllegalStateException("01.731.010 " + BASE_CONFIG + " wasn't found on the classpath");
        }
        final List<URL> modules;
        try {
            modules = distinct(Collections.list(classLoader.getResources(MODULE_CONFIG)));
        }
        catch (IOException e) {
            throw new UncheckedIOException("01.731.020 can't list " + MODULE_CONFIG + " resources, " + e.getMessage(), e);
        }
        return createL2CacheManager(base, modules, classLoader);
    }

    public static CacheManager createL2CacheManager(URL baseConfig, List<URL> moduleConfigs, ClassLoader classLoader) {
        Document merged = merge(parse(baseConfig), moduleConfigs.stream().map(MhL2CacheUtils::parse).toList());
        return createCacheManager(new XmlConfiguration(merged, classLoader), classLoader);
    }

    public static ConfigSource parse(URL url) {
        try (InputStream is = url.openStream()) {
            DocumentBuilderFactory factory = DocumentBuilderFactory.newInstance();
            factory.setNamespaceAware(true);
            factory.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true);
            factory.setXIncludeAware(false);
            factory.setExpandEntityReferences(false);
            return new ConfigSource(url.toExternalForm(), factory.newDocumentBuilder().parse(is, url.toExternalForm()));
        }
        catch (IOException e) {
            throw new UncheckedIOException("01.731.030 can't read " + url + ", " + e.getMessage(), e);
        }
        catch (ParserConfigurationException | SAXException e) {
            throw new IllegalStateException("01.731.040 can't parse " + url + ", " + e.getMessage(), e);
        }
    }

    /**
     * Returns a new document: a deep copy of {@code base} with every {@code <cache>} and {@code <cache-template>} of
     * {@code modules} appended to its root. Neither input is changed.
     */
    public static Document merge(ConfigSource base, List<ConfigSource> modules) {
        Document merged = (Document) base.document().cloneNode(true);
        Element root = requireConfigRoot(merged, base.name());

        Map<String, String> declaredIn = new HashMap<>();
        for (Element e : childElements(root)) {
            if (isEhcacheElement(e, CACHE) || isEhcacheElement(e, CACHE_TEMPLATE)) {
                declaredIn.put(declaredKey(e, base.name()), base.name());
            }
        }

        for (ConfigSource module : modules) {
            Element moduleRoot = requireConfigRoot(module.document(), module.name());
            for (Element e : childElements(moduleRoot)) {
                if (!isEhcacheElement(e, CACHE) && !isEhcacheElement(e, CACHE_TEMPLATE)) {
                    throw new IllegalStateException("01.731.050 only <cache> and <cache-template> can be declared in " +
                            MODULE_CONFIG + ", found <" + e.getNodeName() + "> in " + module.name());
                }
                String key = declaredKey(e, module.name());
                String prev = declaredIn.putIfAbsent(key, module.name());
                if (prev != null) {
                    throw new IllegalStateException("01.731.060 " + key + " is declared twice, in " + prev + " and in " + module.name());
                }
                root.appendChild(merged.importNode(e, true));
            }
        }
        // namespace fixup: an imported element keeps its namespace URI, but a prefix declared on the module's root
        // isn't declared anywhere in the merged document until it's normalized
        merged.normalizeDocument();
        return merged;
    }

    public static CacheManager createCacheManager(XmlConfiguration configuration, ClassLoader classLoader) {
        EhcacheCachingProvider provider = (EhcacheCachingProvider) Caching.getCachingProvider(EhcacheCachingProvider.class.getName(), classLoader);
        // a URI of its own per manager: two Spring contexts in one JVM (tests) must not share one manager, because
        // Hibernate closes its CacheManager when its SessionFactory closes
        URI uri = URI.create(CACHE_MANAGER_URI_PREFIX + CACHE_MANAGER_SEQ.incrementAndGet());
        CacheManager cacheManager = provider.getCacheManager(uri, configuration);
        LIVE_CACHE_MANAGERS.add(cacheManager);
        return cacheManager;
    }

    public static void release(CacheManager cacheManager) {
        LIVE_CACHE_MANAGERS.remove(cacheManager);
        cacheManager.close();
    }

    /**
     * Clears every cache of every live manager created by {@link #createCacheManager}. A manager closed by its
     * SessionFactory is dropped from the registry.
     */
    public static void clearLiveCacheManagers() {
        for (CacheManager cacheManager : LIVE_CACHE_MANAGERS) {
            if (cacheManager.isClosed()) {
                LIVE_CACHE_MANAGERS.remove(cacheManager);
                continue;
            }
            for (String name : cacheManager.getCacheNames()) {
                Cache<?, ?> cache = cacheManager.getCache(name);
                if (cache != null) {
                    cache.clear();
                }
            }
        }
    }

    private static List<URL> distinct(List<URL> urls) {
        // URL.equals() resolves host names - compare the external forms instead
        Map<String, URL> byForm = new LinkedHashMap<>();
        for (URL url : urls) {
            byForm.putIfAbsent(url.toExternalForm(), url);
        }
        return List.copyOf(byForm.values());
    }

    private static Element requireConfigRoot(Document document, String name) {
        Element root = document.getDocumentElement();
        if (root == null || !isEhcacheElement(root, CONFIG)) {
            throw new IllegalStateException("01.731.070 the root of " + name + " must be <config> in namespace " + EHCACHE_NS +
                    ", actual: " + (root == null ? "none" : "<" + root.getNodeName() + "> in " + root.getNamespaceURI()));
        }
        return root;
    }

    private static boolean isEhcacheElement(Element e, String localName) {
        return EHCACHE_NS.equals(e.getNamespaceURI()) && localName.equals(e.getLocalName());
    }

    private static String declaredKey(Element e, String name) {
        boolean isCache = isEhcacheElement(e, CACHE);
        String attr = isCache ? "alias" : "name";
        String value = e.getAttribute(attr);
        if (value.isBlank()) {
            throw new IllegalStateException("01.731.080 <" + e.getNodeName() + "> without '" + attr + "' in " + name);
        }
        return (isCache ? CACHE : CACHE_TEMPLATE) + " '" + value + "'";
    }

    private static List<Element> childElements(Element parent) {
        List<Element> elements = new ArrayList<>();
        NodeList nodes = parent.getChildNodes();
        for (int i = 0; i < nodes.getLength(); i++) {
            if (nodes.item(i).getNodeType() == Node.ELEMENT_NODE) {
                elements.add((Element) nodes.item(i));
            }
        }
        return elements;
    }
}
