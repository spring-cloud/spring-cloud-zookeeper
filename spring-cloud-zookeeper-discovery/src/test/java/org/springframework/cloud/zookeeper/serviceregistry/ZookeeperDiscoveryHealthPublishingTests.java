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

import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

import org.junit.Test;
import org.junit.runner.RunWith;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.EnableAutoConfiguration;
import org.springframework.boot.health.actuate.endpoint.CompositeHealthDescriptor;
import org.springframework.boot.health.actuate.endpoint.HealthEndpoint;
import org.springframework.boot.health.contributor.AbstractHealthIndicator;
import org.springframework.boot.health.contributor.Health.Builder;
import org.springframework.boot.health.contributor.Status;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.cloud.commons.util.InetUtils;
import org.springframework.cloud.commons.util.InetUtilsProperties;
import org.springframework.cloud.zookeeper.discovery.ZookeeperDiscoveryProperties;
import org.springframework.cloud.zookeeper.discovery.test.CommonTestConfig;
import org.springframework.cloud.zookeeper.test.ZookeeperTestingServer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.ContextConfiguration;
import org.springframework.test.context.junit4.SpringRunner;

import static com.jayway.awaitility.Awaitility.await;
import static org.assertj.core.api.BDDAssertions.then;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.boot.test.context.SpringBootTest.WebEnvironment.RANDOM_PORT;

/**
 * Integration and unit tests for {@link ZookeeperInstanceHealthPublisher}.
 *
 * @author Divyansh Kumar
 */
@RunWith(SpringRunner.class)
@SpringBootTest(classes = ZookeeperDiscoveryHealthPublishingTests.Config.class, webEnvironment = RANDOM_PORT,
		properties = { "spring.application.name=instanceStatusPublishingApp",
				"spring.cloud.zookeeper.discovery.publish-instance-health-status=true",
				"spring.cloud.zookeeper.discovery.health-status-publish-interval=200ms",
				"management.endpoints.web.exposure.include=*" })
@ContextConfiguration(loader = ZookeeperTestingServer.Loader.class)
@DirtiesContext
public class ZookeeperDiscoveryHealthPublishingTests {

	@Autowired
	private ZookeeperRegistration zookeeperRegistration;

	@Autowired
	private ZookeeperServiceRegistry zookeeperServiceRegistry;

	@Autowired
	private ToggleableHealthIndicator toggleableHealthIndicator;

	@Autowired
	private ZookeeperInstanceHealthPublisher healthPublisher;

	@Test
	public void shouldPublishHealthStatusTransitionsToServiceRegistry() {
		then(this.healthPublisher.isRunning()).isTrue();
		await().atMost(5, TimeUnit.SECONDS)
			.until(() -> "UP".equals(this.zookeeperServiceRegistry.getStatus(this.zookeeperRegistration)));

		this.toggleableHealthIndicator.setHealthy(false);
		await().atMost(5, TimeUnit.SECONDS)
			.until(() -> "DOWN".equals(this.zookeeperServiceRegistry.getStatus(this.zookeeperRegistration)));

		this.toggleableHealthIndicator.setHealthy(true);
		await().atMost(5, TimeUnit.SECONDS)
			.until(() -> "UP".equals(this.zookeeperServiceRegistry.getStatus(this.zookeeperRegistration)));
	}

	@Test
	public void shouldSkipPublishingWhenAutoRegistrationNotRunningOrRegisterDisabled() {
		HealthEndpoint healthEndpoint = mock(HealthEndpoint.class);
		ZookeeperServiceRegistry serviceRegistry = mock(ZookeeperServiceRegistry.class);
		ZookeeperRegistration registration = mock(ZookeeperRegistration.class);
		ZookeeperAutoServiceRegistration autoRegistration = mock(ZookeeperAutoServiceRegistration.class);
		ZookeeperDiscoveryProperties props = new ZookeeperDiscoveryProperties(new InetUtils(new InetUtilsProperties()));

		when(autoRegistration.isRunning()).thenReturn(false);
		ZookeeperInstanceHealthPublisher publisher = new ZookeeperInstanceHealthPublisher(healthEndpoint,
				serviceRegistry, registration, autoRegistration, props);
		publisher.publishHealthStatus();
		verifyNoInteractions(healthEndpoint, serviceRegistry);

		props.setRegister(false);
		when(autoRegistration.isRunning()).thenReturn(true);
		publisher.publishHealthStatus();
		verifyNoInteractions(healthEndpoint, serviceRegistry);
	}

	@Test
	public void shouldIgnoreHealthEndpointExceptionWithoutCrashing() {
		HealthEndpoint healthEndpoint = mock(HealthEndpoint.class);
		ZookeeperServiceRegistry serviceRegistry = mock(ZookeeperServiceRegistry.class);
		ZookeeperRegistration registration = mock(ZookeeperRegistration.class);
		ZookeeperAutoServiceRegistration autoRegistration = mock(ZookeeperAutoServiceRegistration.class);
		ZookeeperDiscoveryProperties props = new ZookeeperDiscoveryProperties(new InetUtils(new InetUtilsProperties()));

		when(autoRegistration.isRunning()).thenReturn(true);
		when(healthEndpoint.health()).thenThrow(new IllegalStateException("health check failure"));

		ZookeeperInstanceHealthPublisher publisher = new ZookeeperInstanceHealthPublisher(healthEndpoint,
				serviceRegistry, registration, autoRegistration, props);
		publisher.publishHealthStatus();
		verifyNoInteractions(serviceRegistry);
	}

	@Test
	public void shouldUpdateStatusOnlyWhenChanged() {
		HealthEndpoint healthEndpoint = mock(HealthEndpoint.class);
		ZookeeperServiceRegistry serviceRegistry = mock(ZookeeperServiceRegistry.class);
		ZookeeperRegistration registration = mock(ZookeeperRegistration.class);
		ZookeeperAutoServiceRegistration autoRegistration = mock(ZookeeperAutoServiceRegistration.class);
		ZookeeperDiscoveryProperties props = new ZookeeperDiscoveryProperties(new InetUtils(new InetUtilsProperties()));

		CompositeHealthDescriptor descriptor = mock(CompositeHealthDescriptor.class);
		when(descriptor.getStatus()).thenReturn(Status.UP);
		when(autoRegistration.isRunning()).thenReturn(true);
		when(healthEndpoint.health()).thenReturn(descriptor);
		when(serviceRegistry.getStatus(registration)).thenReturn("UP");

		ZookeeperInstanceHealthPublisher publisher = new ZookeeperInstanceHealthPublisher(healthEndpoint,
				serviceRegistry, registration, autoRegistration, props);
		publisher.publishHealthStatus();

		verify(serviceRegistry, never()).setStatus(any(), anyString());
	}

	@Configuration(proxyBeanMethods = false)
	@EnableAutoConfiguration
	@Import(CommonTestConfig.class)
	static class Config {

		@Bean
		public ToggleableHealthIndicator toggleableHealthIndicator() {
			return new ToggleableHealthIndicator();
		}

	}

	static class ToggleableHealthIndicator extends AbstractHealthIndicator {

		private final AtomicBoolean healthy = new AtomicBoolean(true);

		@Override
		protected void doHealthCheck(Builder builder) {
			if (this.healthy.get()) {
				builder.up();
			}
			else {
				builder.down();
			}
		}

		void setHealthy(boolean healthy) {
			this.healthy.set(healthy);
		}

	}

}
