package com.hypersocket.cache;

import java.util.Map;
import java.util.function.Supplier;

import javax.cache.Cache;
import javax.cache.CacheManager;
import javax.cache.configuration.Factory;
import javax.cache.expiry.ExpiryPolicy;

import com.hazelcast.cache.ICache;

public interface CacheService {
	
	public final static class CacheRegistration {
		private final ICache<?,?> cache;
		private Class<?> keyClass;
		private String name;
		private Class<?> valueClass;

		/**
		 * True while this registration's proxy is known-closed: a
		 * DistributedObjectDestroyed event arrived (or the proxy threw on use)
		 * without a successful re-registration since.
		 */
		private volatile boolean closed = false;
		
		CacheRegistration(String name, Class<?> keyClass, Class<?> valueClass, ICache<?,?> cache) {
			super();
			this.name = name;
			this.keyClass = keyClass;
			this.valueClass = valueClass;
			this.cache = cache;
		}

		public ICache<?, ?> getCache() {
			return cache;
		}

		public boolean isClosed() {
			return closed;
		}

		void setClosed(boolean closed) {
			this.closed = closed;
		}


		public Class<?> getKeyClass() {
			return keyClass;
		}

		public String getName() {
			return name;
		}

		public Class<?> getValueClass() {
			return valueClass;
		}
	}

	<K, V> Cache<K, V> getCacheOrCreate(String name, Class<K> keyClass, Class<V> valClass);

	<K, V> Cache<K, V> getCacheOrCreate(String name, Class<K> keyClass, Class<V> valClass,
			Factory<? extends ExpiryPolicy> expiryPolicyFactory);

	CacheManager getCacheManager();

	<K, V> V getOrGet(Cache<K, V> cache, K key, Supplier<V> supplier);

	<K, V> Cache<K, V> getCacheIfExists(String name, Class<K> key, Class<V> value);

	Map<String, CacheRegistration> getCaches();

	void clearCache(String name);

	/**
	 * Handle distributedObjectCreated/Destroyed events from Hazelcast so local
	 * registrations track cache creation and destruction, wherever it happened
	 * (another cluster member, or another component such as I18NService).
	 */
	void onDistributedObjectEvent(com.hazelcast.core.DistributedObjectEvent event);

}
