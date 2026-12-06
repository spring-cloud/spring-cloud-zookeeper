/*
 * Copyright 2015-present the original author or authors.
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *      https://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */

package org.springframework.cloud.zookeeper.serviceregistry;

import java.time.Duration;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.atomic.AtomicBoolean;

import org.apache.commons.logging.Log;
import org.apache.commons.logging.LogFactory;

import org.springframework.beans.factory.DisposableBean;
import org.springframework.boot.health.actuate.endpoint.HealthDescriptor;
import org.springframework.boot.health.actuate.endpoint.HealthEndpoint;
import org.springframework.cloud.zookeeper.discovery.ZookeeperDiscoveryProperties;
import org.springframework.context.SmartLifecycle;
import org.springframework.scheduling.concurrent.ThreadPoolTaskScheduler;
import org.springframework.util.Assert;

/**
 * Periodically polls Actuator {@link HealthEndpoint} and updates the registered instance
 * status in Zookeeper when the health status changes.
 *
 * @author Divyansh Kumar
 */
public class ZookeeperInstanceHealthPublisher implements SmartLifecycle, DisposableBean {

	private static final Log log = LogFactory.getLog(ZookeeperInstanceHealthPublisher.class);

	private final HealthEndpoint healthEndpoint;

	private final ZookeeperServiceRegistry serviceRegistry;

	private final ZookeeperRegistration registration;

	private final ZookeeperAutoServiceRegistration autoServiceRegistration;

	private final ZookeeperDiscoveryProperties properties;

	private final AtomicBoolean running = new AtomicBoolean(false);

	private volatile ThreadPoolTaskScheduler taskScheduler;

	private volatile ScheduledFuture<?> scheduledFuture;

	public ZookeeperInstanceHealthPublisher(HealthEndpoint healthEndpoint, ZookeeperServiceRegistry serviceRegistry,
			ZookeeperRegistration registration, ZookeeperAutoServiceRegistration autoServiceRegistration,
			ZookeeperDiscoveryProperties properties) {
		Assert.notNull(healthEndpoint, "healthEndpoint must not be null");
		Assert.notNull(serviceRegistry, "serviceRegistry must not be null");
		Assert.notNull(registration, "registration must not be null");
		Assert.notNull(autoServiceRegistration, "autoServiceRegistration must not be null");
		Assert.notNull(properties, "properties must not be null");
		this.healthEndpoint = healthEndpoint;
		this.serviceRegistry = serviceRegistry;
		this.registration = registration;
		this.autoServiceRegistration = autoServiceRegistration;
		this.properties = properties;
	}

	@Override
	public void start() {
		if (this.running.compareAndSet(false, true)) {
			Duration interval = this.properties.getHealthStatusPublishInterval();
			if (interval == null || interval.isNegative() || interval.isZero()) {
				interval = Duration.ofSeconds(10);
			}
			ThreadPoolTaskScheduler scheduler = new ThreadPoolTaskScheduler();
			scheduler.setPoolSize(1);
			scheduler.setThreadNamePrefix("zookeeper-health-publisher-");
			scheduler.setDaemon(true);
			scheduler.initialize();
			this.taskScheduler = scheduler;
			this.scheduledFuture = scheduler.scheduleWithFixedDelay(this::publishHealthStatus, interval);
		}
	}

	@Override
	public void stop() {
		if (this.running.compareAndSet(true, false)) {
			ScheduledFuture<?> future = this.scheduledFuture;
			if (future != null) {
				future.cancel(false);
				this.scheduledFuture = null;
			}
			ThreadPoolTaskScheduler scheduler = this.taskScheduler;
			if (scheduler != null) {
				scheduler.destroy();
				this.taskScheduler = null;
			}
		}
	}

	@Override
	public void destroy() {
		stop();
	}

	@Override
	public boolean isRunning() {
		return this.running.get();
	}

	void publishHealthStatus() {
		if (!this.properties.isRegister() || !this.autoServiceRegistration.isRunning()) {
			return;
		}
		try {
			HealthDescriptor health = this.healthEndpoint.health();
			if (health == null || health.getStatus() == null) {
				return;
			}
			String currentInstanceStatus = health.getStatus().getCode();
			Object registeredStatus = this.serviceRegistry.getStatus(this.registration);
			String currentRegisteredStatus = registeredStatus != null ? registeredStatus.toString() : null;
			if (!currentInstanceStatus.equals(currentRegisteredStatus)) {
				if (log.isDebugEnabled()) {
					log.debug("Updating Zookeeper instance status from '" + currentRegisteredStatus + "' to '"
							+ currentInstanceStatus + "'");
				}
				this.serviceRegistry.setStatus(this.registration, currentInstanceStatus);
			}
		}
		catch (Exception ex) {
			log.warn("Failed to publish instance health status to Zookeeper", ex);
		}
	}

}
