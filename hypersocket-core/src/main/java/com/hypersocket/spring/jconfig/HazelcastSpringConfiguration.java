package com.hypersocket.spring.jconfig;

import java.io.File;
import java.io.IOException;
import java.net.URI;
import java.net.URISyntaxException;
import java.util.Properties;

import javax.cache.CacheManager;
import javax.cache.Caching;
import javax.cache.spi.CachingProvider;

import org.apache.commons.lang3.StringUtils;
import org.apache.commons.lang3.math.NumberUtils;
import org.hibernate.cache.spi.RegionFactory;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.beans.factory.config.PropertiesFactoryBean;
import org.springframework.context.ApplicationContext;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.env.Environment;
import org.springframework.core.io.FileSystemResource;

import com.hazelcast.cache.HazelcastCachingProvider;
import com.hazelcast.config.AwsConfig;
import com.hazelcast.config.CacheSimpleConfig;
import com.hazelcast.config.Config;
import com.hazelcast.config.EvictionConfig;
import com.hazelcast.config.EvictionPolicy;
import com.hazelcast.config.InterfacesConfig;
import com.hazelcast.config.JoinConfig;
import com.hazelcast.config.MapConfig;
import com.hazelcast.config.MaxSizePolicy;
import com.hazelcast.config.MulticastConfig;
import com.hazelcast.config.NetworkConfig;
import com.hazelcast.config.TcpIpConfig;
import com.hazelcast.core.Hazelcast;
import com.hazelcast.core.HazelcastInstance;
import com.hazelcast.hibernate.HazelcastCacheRegionFactory;

@Configuration
public class HazelcastSpringConfiguration {

	static Logger log = LoggerFactory.getLogger(HazelcastSpringConfiguration.class);

	@Autowired
	private ApplicationContext applicationContext;
	@Autowired
	private Environment environment;

	@Value("${user.dir}")
	private String userDir;

	@Bean
	Config config(NetworkConfig networkConfig, @Qualifier("hazelcastProperties") Properties hazelcastProperties) {
		Config config = new Config();
		
		// Hazelcast 4.x removed GroupConfig and merged it into cluster-name.
		// The group name is now part of the cluster identifier; joining members
		// must have the same cluster-name.
		config.setClusterName(hazelcastProperties.getProperty("ha.hazelcast.group", "hypersocket"));
		config.setInstanceName(applicationContext.getId());
		config.setNetworkConfig(networkConfig);
		config.setProperty("hazelcast.logging.type", "log4j2");
		
		// Disable Hazelcast phone home (version checks). The old
		// hazelcast.version.check.enabled property logs a deprecation warning in 3.7+.
		config.setProperty("hazelcast.phone.home.enabled", "false");
		
		if (StringUtils.isBlank(hazelcastProperties.getProperty("ha.hazelcast.interfaces"))) {
			// Without explicit interfaces, restrict Hazelcast to strict bind on the
			// picked (loopback) address instead of wildcard binding all interfaces.
			config.setProperty("hazelcast.socket.server.bind.any", "false");
		}

		if(Boolean.getBoolean("hypersocket.development")) {
			config.setProperty("hazelcast.operation.thread.count", "4");
			config.setProperty("hazelcast.event.thread.count", "3");
			config.setProperty("hazelcast.operation.generic.thread.count", "2");
			
		}

		/* For synchronization only */
		MapConfig mapConfig = new MapConfig("com.hypersocket.synchronize.*");
		mapConfig.setBackupCount(1);
		mapConfig.setTimeToLiveSeconds(3600);
		mapConfig.setMaxIdleSeconds(600);
		
		// Hazelcast 4.x consolidated MaxSizeConfig, eviction policy, and size policy
		// into EvictionConfig. Use the builder pattern.
		EvictionConfig evictionConfig = new EvictionConfig()
				.setSize(Integer.parseInt(System.getProperty("performance.maxSynchronizeCacheSize", "32")))
				.setMaxSizePolicy(MaxSizePolicy.PER_NODE)
				.setEvictionPolicy(EvictionPolicy.LRU);
		mapConfig.setEvictionConfig(evictionConfig);
		
		config.addMapConfig(mapConfig);

		// Enable cache statistics for all caches. When the server-side cache
		// config has statisticsEnabled == false (the Hazelcast default), the
		// 5.x cache proxy returns an empty statistics object and the System
		// Configuration -> Caches page shows "Never" for last access even
		// while hit counts rise. Config.findCacheConfig falls back to the
		// cache config named "default" when no name-pattern matches, and the
		// JSR-107 HazelcastCacheManagerConfigurationProvider applies the same
		// fallback, so registering one config covers caches created through
		// both the native API and the JSR-107 provider used by hypersocket.
		config.addCacheConfig(new CacheSimpleConfig("default")
				.setStatisticsEnabled(true));

		return config;
	}

	@Bean(name = "hazelcastInstance", destroyMethod = "shutdown")
	HazelcastInstance hazelcast(
			Config config,
			ObjectProvider<com.hypersocket.cache.CacheService> cacheServiceProvider) {
		// ObjectProvider is resolved lazily inside the listener callbacks to
		// avoid a CacheManager -> hazelcastInstance bean-creation cycle.
		HazelcastInstance instance = Hazelcast.newHazelcastInstance(config);
		// Emit cluster-wide distributedObjectCreated/Destroyed events so
		// services (e.g. CacheServiceImpl) can keep their local registrations
		// in sync with caches created/destroyed remotely or by other
		// components (e.g. I18NService.destroyCache).
		instance.addDistributedObjectListener(new com.hazelcast.core.DistributedObjectListener() {
			@Override
			public void distributedObjectCreated(com.hazelcast.core.DistributedObjectEvent event) {
				cacheServiceProvider.getObject().onDistributedObjectEvent(event);
			}

			@Override
			public void distributedObjectDestroyed(com.hazelcast.core.DistributedObjectEvent event) {
				cacheServiceProvider.getObject().onDistributedObjectEvent(event);
			}
		});
		return instance;
	}

	@Bean
	NetworkConfig networkConfig(JoinConfig joinConfig,
			@Qualifier("hazelcastProperties") Properties hazelcastProperties) {
		NetworkConfig networkConfig = new NetworkConfig();

		// Default to loopback binding; ha.hazelcast.interfaces may override with
		// other interfaces (comma-separated).
		String interfaces = hazelcastProperties.getProperty("ha.hazelcast.interfaces");
		if (StringUtils.isBlank(interfaces)) {
			interfaces = "127.0.0.1";
			log.info("No ha.hazelcast.interfaces set, defaulting Hazelcast to bind to {}.", interfaces);
		} else {
			log.info("Binding Hazelcast to interface(s): {}.", interfaces);
		}
		InterfacesConfig interfaceConfig = new InterfacesConfig().setEnabled(true);
		for (String iface : interfaces.split(",")) {
			if (StringUtils.isNotBlank(iface)) {
				interfaceConfig.addInterface(iface.trim());
			}
		}
		networkConfig.setInterfaces(interfaceConfig);

		String port = hazelcastProperties.getProperty("ha.hazelcast.port");
		if (StringUtils.isNotEmpty(port) && NumberUtils.isCreatable(port)) {
			networkConfig.setPort(Integer.parseInt(port));
		}

		if (environment.acceptsProfiles("HA")
				&& "TCP/IP".equals(hazelcastProperties.get("ha.hazelcast.network.type"))) {
			if (StringUtils.isNotBlank(hazelcastProperties.getProperty("ha.hazelcast.tcp.ip.interface"))) {
				networkConfig.getInterfaces().setEnabled(true)
						.addInterface(hazelcastProperties.getProperty("ha.hazelcast.tcp.ip.interface"));
			}
		}

		String outBoundPortDef = hazelcastProperties.getProperty("ha.hazelcast.outbound.port.range");
		if (StringUtils.isNotEmpty(outBoundPortDef)) {
			networkConfig.addOutboundPortDefinition(outBoundPortDef);
		}

		networkConfig.setJoin(joinConfig);
		networkConfig.setPortAutoIncrement(true);
		networkConfig.setReuseAddress(true);
		return networkConfig;
	}

	@Bean
	JoinConfig joinConfig(@Qualifier("hazelcastProperties") Properties hazelcastProperties) {
		JoinConfig joinConfig = new JoinConfig();
		awsConfig(joinConfig);
		multicastConfig(joinConfig, hazelcastProperties);
		tcpIpConfig(joinConfig, hazelcastProperties);
		return joinConfig;
	}

	@Bean(destroyMethod = "stop")
	RegionFactory regionFactory(HazelcastInstance instance) {
		HazelcastCacheRegionFactory cacheRegionFactory = new HazelcastCacheRegionFactory();
		// hazelcast-hibernate5 2.x has no (HazelcastInstance) constructor; expose the
		// instance via reflection so the plugin does not spin up a second instance.
		// Hibernate calls start() later, which uses this when set.
		try {
			java.lang.reflect.Field instanceField = com.hazelcast.hibernate.AbstractHazelcastCacheRegionFactory.class
					.getDeclaredField("instance");
			instanceField.setAccessible(true);
			instanceField.set(cacheRegionFactory, instance);
		} catch (NoSuchFieldException | IllegalAccessException e) {
			throw new IllegalStateException(
					"Unable to wire HazelcastInstance into HazelcastCacheRegionFactory", e);
		}
		return cacheRegionFactory;
	}

	@Bean(destroyMethod = "close")
	CacheManager cacheManager(HazelcastInstance instance) throws URISyntaxException {
		CachingProvider cachingProvider = Caching
				.getCachingProvider("com.hazelcast.cache.impl.HazelcastServerCachingProvider", null);

		Properties properties = HazelcastCachingProvider.propertiesByInstanceName(applicationContext.getId());

		URI cacheManagerName = new URI("hypersocket-cache-manager");
		return cachingProvider.getCacheManager(cacheManagerName, null, properties);
	}

	@Bean
	@Qualifier("hazelcastProperties")
	public Properties hazelcastProperties() {
		File file = new File(userDir + "/conf/hazelcast-conf.properties");
		if (!file.exists()) {
			return new Properties();
		}
		PropertiesFactoryBean propertiesFactoryBean = new PropertiesFactoryBean();
		propertiesFactoryBean.setLocation(new FileSystemResource(file));
		Properties properties = null;
		try {
			propertiesFactoryBean.afterPropertiesSet();
			properties = propertiesFactoryBean.getObject();

		} catch (IOException e) {
			throw new IllegalStateException(e.getMessage(), e);
		}

		return properties;
	}

	private void tcpIpConfig(JoinConfig joinConfig, Properties hazelcastProperties) {
		TcpIpConfig tcpIpConfig = new TcpIpConfig();
		if (environment.acceptsProfiles("HA")
				&& "TCP/IP".equals(hazelcastProperties.get("ha.hazelcast.network.type"))) {

			log.info("TCP IP settings enabled for hazelcast.");

			tcpIpConfig.setEnabled(true);

			String member = hazelcastProperties.getProperty("ha.hazelcast.tcp.ip.member");
			if (StringUtils.isNotEmpty(member)) {
				log.info(String.format("TCP/IP member is %s.", member));
				tcpIpConfig.addMember(member);
			} else {
				tcpIpConfig.addMember("127.0.0.1");
			}

			String timeout = hazelcastProperties.getProperty("ha.hazelcast.tcp.ip.con.time.out");
			if (StringUtils.isNotEmpty(timeout)) {
				log.info(String.format("TCP/IP connection timeout is %s.", timeout));
				tcpIpConfig.setConnectionTimeoutSeconds(Integer.parseInt(timeout));
			}

		} else {
			tcpIpConfig.setEnabled(false);
		}

		joinConfig.setTcpIpConfig(tcpIpConfig);
	}

	private void multicastConfig(JoinConfig joinConfig, Properties hazelcastProperties) {
		MulticastConfig multicastConfig = new MulticastConfig();
		if (environment.acceptsProfiles("HA")
				&& ("Multicast".equals(hazelcastProperties.get("ha.hazelcast.network.type"))
						|| StringUtils.isEmpty(hazelcastProperties.getProperty("ha.hazelcast.network.type")))) {

			log.info("Multicast settings enabled for hazelcast.");

			multicastConfig.setEnabled(true);

			String group = hazelcastProperties.getProperty("ha.hazelcast.multicast.group");
			if (StringUtils.isNotEmpty(group)) {
				log.info(String.format("Multicast group is %s.", group));
				multicastConfig.setMulticastGroup(group);
			}

			String port = hazelcastProperties.getProperty("ha.hazelcast.multicast.port");
			if (StringUtils.isNotEmpty(port)) {
				log.info(String.format("Multicast port is %s.", port));
				multicastConfig.setMulticastPort(Integer.parseInt(port));
			}

			String trustedInterfaces = hazelcastProperties.getProperty("ha.hazelcast.multicast.trusted.interfaces");
			if (StringUtils.isNotEmpty(trustedInterfaces)) {
				log.info(String.format("Multicast trusted interfaces is %s.", trustedInterfaces));
				multicastConfig.addTrustedInterface(trustedInterfaces);
			}
		} else {
			multicastConfig.setEnabled(false);
		}
		joinConfig.setMulticastConfig(multicastConfig);
	}

	private void awsConfig(JoinConfig joinConfig) {
		AwsConfig awsConfig = new AwsConfig();
		awsConfig.setEnabled(false);
		joinConfig.setAwsConfig(awsConfig);
	}
}
