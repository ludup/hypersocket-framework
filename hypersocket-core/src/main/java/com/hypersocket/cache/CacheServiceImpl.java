package com.hypersocket.cache;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Supplier;

import javax.cache.Cache;
import javax.cache.CacheManager;
import javax.cache.configuration.CompleteConfiguration;
import javax.cache.configuration.Factory;
import javax.cache.configuration.MutableConfiguration;
import javax.cache.expiry.ExpiryPolicy;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import com.hazelcast.cache.ICache;

@Service
public class CacheServiceImpl implements CacheService {

	static Logger log = LoggerFactory.getLogger(CacheServiceImpl.class);

	// Hazelcast distributed service name for caches (ICacheService.SERVICE_NAME).
	private static final String CACHE_SERVICE_NAME = "hz:impl:cacheService";
	
	@Autowired
	private CacheManager cacheManager;
	
	private Map<String, CacheRegistration> caches = new ConcurrentHashMap<>();
	
	@Override
	public <K,V> Cache<K, V> getCacheIfExists(String name, Class<K> key, Class<V> value){
		Cache<K, V> cache = cacheManager.getCache(name,key,value);
		if(cache != null) {
			CacheRegistration existing = caches.get(name);
			if(existing == null || existing.isClosed() || existing.getCache() != cache) {
				caches.put(name, new CacheRegistration(name, key, value, (ICache<?, ?>) cache));
			}
		}
		return cache;
	}

	@Override
	public CacheManager getCacheManager() {
		return cacheManager;
	}

	@Override
	public <K, V> Cache<K, V> getCacheOrCreate(String name, Class<K> keyClass, Class<V> valClass) {
		return cache(name, keyClass, valClass, baseConfiguration(keyClass, valClass));
	}

	@Override
	public <K, V> Cache<K, V> getCacheOrCreate(String name, Class<K> keyClass, Class<V> valClass,Factory<? extends ExpiryPolicy> expiryPolicyFactory) {
		return (ICache<K, V>)cache(name, keyClass, valClass, ((MutableConfiguration<K, V>)baseConfiguration(keyClass, valClass)).setExpiryPolicyFactory(expiryPolicyFactory));
	}

	public String getName() {
		return getClass().getName();
	}

	@Override
	public <K, V> V getOrGet(Cache<K, V> cache, K key, Supplier<V> supplier) {
		var el = cache.get(key);
		if(el == null) {
			el = supplier.get();
			if(el != null)
				cache.put(key, el);
		}
		return el;
	}

	private <K,V> CompleteConfiguration<K, V> baseConfiguration(Class<K> key, Class<V> value){
		MutableConfiguration<K, V> config = new MutableConfiguration<K, V>()
			.setReadThrough(true)
			.setWriteThrough(true)
			.setTypes(key, value)
			.setStatisticsEnabled(true);
		if (!config.isStatisticsEnabled()) {
			log.warn("MutableConfiguration did not honor setStatisticsEnabled(true) for cache");
		}
		return config;
	}

	private <K,V> Cache<K, V> cache(String name, Class<K> key, Class<V> value, CompleteConfiguration<K, V> config){
		Cache<K, V> cache = cacheManager.getCache(name,key,value);
		if(cache == null) {
			cache = cacheManager.createCache(name, config);
		}
		// Register on retrieve as well as create: caches created externally (or on
		// another node) must still be discoverable/deletable from the UI. Replace
		// the registration if it holds a stale (closed) proxy so callers and the
		// UI pick up the fresh, working one.
		CacheRegistration existing = caches.get(name);
		if(existing == null || existing.isClosed() || existing.getCache() != cache) {
			caches.put(name, new CacheRegistration(name, key, value, (ICache<?, ?>) cache));
		}
		return cache;
	}

	@Override
	public void onDistributedObjectEvent(com.hazelcast.core.DistributedObjectEvent event) {
		if(!CACHE_SERVICE_NAME.equals(event.getServiceName())) {
			return;
		}
		String cacheName = String.valueOf(event.getObjectName());
		// Cache proxies are plain javax.cache Cache instances once opened; only
		// track names we actually know about so unrelated cache service usage
		// (e.g. Hibernate L2CACHE) doesn't create phantom registrations.
		if(com.hazelcast.core.DistributedObjectEvent.EventType.DESTROYED.equals(event.getEventType())) {
			CacheRegistration registration = caches.get(cacheName);
			if(registration != null) {
				// Keep the entry (so the UI can still see it was destroyed) but
				// mark it closed; CacheInfoServiceImpl skips closed caches in the
				// listing and re-registers a fresh proxy once the cache exists again.
				registration.setClosed(true);
				log.info("Cache destroyed: {}", cacheName);
			}
		}
		else if(com.hazelcast.core.DistributedObjectEvent.EventType.CREATED.equals(event.getEventType())) {
			// Do not reopen the registration here. It still points at the proxy
			// that Hazelcast closed during destruction. cache() replaces that
			// registration when the cache is next obtained; marking it open would
			// prevent the isClosed() guard from performing that replacement.
			log.info("Cache created: {}", cacheName);
		}
	}

	@Override
	public Map<String, CacheRegistration> getCaches() {
		return caches;
	}

	@Override
	public void clearCache(String name) {
		CacheRegistration registration = caches.get(name);
		if(registration == null) {
			throw new IllegalStateException("Cache not found: " + name);
		}
		registration.getCache().clear();
	}

}
