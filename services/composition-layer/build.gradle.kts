import com.google.protobuf.gradle.id

plugins {
	java
	id("org.springframework.boot") version "4.1.2"
	id("io.spring.dependency-management") version "1.1.7"
	id("com.google.protobuf") version "0.9.6"
}

group = "com.binaq"
version = "1.0"

java {
	toolchain {
		languageVersion = JavaLanguageVersion.of(25)
	}
}

extra["springCloudVersion"] = "2025.1.4"

repositories {
	mavenCentral()
}

dependencies {
	implementation("org.springframework.boot:spring-boot-starter-actuator")
	implementation("org.springframework.cloud:spring-cloud-starter-vault-config")
	implementation("org.springframework.boot:spring-boot-starter-grpc-client")
	implementation("org.springframework.boot:spring-boot-starter-security-oauth2-resource-server")
	implementation("org.springframework.boot:spring-boot-starter-validation")
	implementation("org.springframework.boot:spring-boot-starter-webflux")
	implementation("org.springframework.boot:spring-boot-starter-amqp")
	implementation("org.springframework.boot:spring-boot-starter-opentelemetry")
	implementation("org.springdoc:springdoc-openapi-starter-webflux-ui:3.2.0")
	implementation("jakarta.annotation:jakarta.annotation-api")
	implementation("com.github.librepdf:openpdf:3.0.5")
	runtimeOnly("io.micrometer:micrometer-registry-prometheus")

	testImplementation("org.springframework.boot:spring-boot-starter-actuator-test")
	testImplementation("org.springframework.boot:spring-boot-starter-grpc-client-test")
	testImplementation("org.springframework.boot:spring-boot-starter-security-oauth2-resource-server-test")
	testImplementation("org.springframework.boot:spring-boot-starter-validation-test")
	testImplementation("org.springframework.boot:spring-boot-starter-webflux-test")
	testImplementation("org.springframework.boot:spring-boot-starter-test")
	testImplementation("org.springframework.boot:spring-boot-starter-amqp-test")
	testRuntimeOnly("org.junit.platform:junit-platform-launcher")
}

dependencyManagement {
	imports {
		mavenBom("org.springframework.cloud:spring-cloud-dependencies:${property("springCloudVersion")}")
	}
}

sourceSets {
	main {
		proto {
			srcDir("../../proto")
		}
	}
}

protobuf {
	plugins {
		id("grpc")
	}
}

tasks.withType<Test> {
	useJUnitPlatform()
}
