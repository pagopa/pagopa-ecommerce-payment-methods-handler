plugins {
  kotlin("jvm") version "2.4.0"
  id("io.quarkus")
  id("org.sonarqube") version "6.0.1.5171"
  id("com.diffplug.spotless") version "7.0.2"
  id("com.dipien.semantic-version") version "2.0.0" apply false
  id("org.openapi.generator") version "7.15.0"
  jacoco
}

repositories {
  mavenCentral()
  // It is a test-only dependency (see PaymentMethodNamesTest), never used at runtime.
  maven {
    url = uri("https://maven.pkg.github.com/pagopa/pagopa-ecommerce-commons")
    credentials {
      username = "token"
      password = providers.environmentVariable("GITHUB_TOKEN").map { it.trim() }.orNull
    }
    content { includeModule("it.pagopa", "pagopa-ecommerce-commons") }
  }
}

val quarkusPlatformGroupId: String by project
val quarkusPlatformArtifactId: String by project
val quarkusPlatformVersion: String by project
val ecommerceCommonsVersion = "3.12.0"
val mockitoVersion = "5.19.0"
val mockitoKotlinVersion = "5.1.0"
val wireMockVersion = "3.13.1"
val quarkusOpenApiGeneratorVersion = "2.12.1"

dependencies {
  implementation("io.quarkus:quarkus-jacoco")
  implementation(kotlin("stdlib-jdk8"))
  implementation(
    enforcedPlatform(
      "${quarkusPlatformGroupId}:${quarkusPlatformArtifactId}:${quarkusPlatformVersion}"
    )
  )
  implementation("io.quarkus:quarkus-kotlin")
  implementation("io.quarkus:quarkus-rest")
  implementation("io.quarkus:quarkus-rest-jackson")
  implementation("io.quarkus:quarkus-rest-client")
  implementation("io.quarkus:quarkus-rest-client-jackson")
  implementation("io.quarkus:quarkus-arc")
  implementation("io.quarkus:quarkus-smallrye-health")
  implementation("io.quarkus:quarkus-opentelemetry")
  implementation("io.quarkus:quarkus-logging-json")
  implementation(
    "io.quarkiverse.openapi.generator:quarkus-openapi-generator:$quarkusOpenApiGeneratorVersion"
  )
  implementation("io.quarkus:quarkus-hibernate-validator")
  implementation("io.quarkus:quarkus-cache")
  implementation("io.quarkus:quarkus-smallrye-openapi")
  implementation("io.quarkus:quarkus-redis-client")
  implementation("io.quarkus:quarkus-smallrye-context-propagation")
  testImplementation("com.fasterxml.jackson.module:jackson-module-kotlin")
  testImplementation("io.quarkus:quarkus-junit5")
  testImplementation("io.quarkus:quarkus-junit5-mockito")
  testImplementation(kotlin("test"))
  testImplementation("io.rest-assured:rest-assured")
  testImplementation("org.mockito:mockito-core:$mockitoVersion")
  testImplementation("org.mockito:mockito-junit-jupiter:$mockitoVersion")
  testImplementation("org.mockito.kotlin:mockito-kotlin:$mockitoKotlinVersion")
  testImplementation("io.quarkus:quarkus-junit5-mockito")
  testImplementation("org.wiremock:wiremock:$wireMockVersion")
  // Test-only: PaymentMethodNamesTest checks that PaymentMethodNames is aligned with commons
  // NpgClient.PaymentMethod. Non transitive on purpose: only the enum is needed, and this avoids
  // pulling Spring and its libraries into the Quarkus test classpath.
  testImplementation("it.pagopa:pagopa-ecommerce-commons:$ecommerceCommonsVersion") {
    isTransitive = false
  }
}

group = "it.pagopa.ecommerce"

version = "1.13.1-SNAPSHOT"

java {
  sourceCompatibility = JavaVersion.VERSION_21
  targetCompatibility = JavaVersion.VERSION_21
}

tasks.withType<Test> {
  systemProperty("java.util.logging.manager", "org.jboss.logmanager.LogManager")
}

tasks.withType<JavaCompile> {
  options.encoding = "UTF-8"
  options.compilerArgs.add("-parameters")
}

kotlin {
  compilerOptions {
    jvmTarget = org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_21
    javaParameters = true
  }
}

openApiGenerate {
  generatorName.set("jaxrs-spec")
  inputSpec.set(layout.projectDirectory.file("api-spec/v1/api.yaml").asFile.absolutePath)
  outputDir.set(layout.buildDirectory.dir("generated").get().asFile.absolutePath)

  apiPackage.set("it.pagopa.ecommerce.payment.methods.v1.server.api")
  modelPackage.set("it.pagopa.ecommerce.payment.methods.v1.server.model")

  configOptions.set(
    mapOf(
      "interfaceOnly" to "true",
      "openApiNullable" to "true",
      "hideGenerationTimestamp" to "true",
      "skipDefaultInterface" to "true",
      "useSwaggerUI" to "false",
      "dateLibrary" to "java8",
      "useJakartaEe" to "true",
      "useBeanValidation" to "true",
      "oas3" to "true",
      "useSwaggerAnnotations" to "false",
      "generateSupportingFiles" to "true",
      "supportAsync" to "true",
    )
  )

  generateApiDocumentation.set(false)
  generateApiTests.set(false)
  generateModelTests.set(false)
}

sourceSets {
  named("main") {
    java {
      // OpenAPI generator output
      srcDir(layout.buildDirectory.dir("generated/src/gen/java"))
      // Quarkus code generation
      srcDir("build/classes/java/quarkus-generated-sources/open-api")
    }
  }
}

tasks.named("compileKotlin") { dependsOn(tasks.named("openApiGenerate")) }

tasks
  .register("applySemanticVersionPlugin") {
    group = "Versioning"
    description =
      "Applies the semantic-version plugin after the Kotlin build script model is prepared."

    dependsOn("prepareKotlinBuildScriptModel")
  }
  .apply { apply(plugin = "com.dipien.semantic-version") }

tasks.jacocoTestReport {
  dependsOn(tasks.test) // tests are required to run before generating the report
  // quarkus-jacoco writes the coverage of @QuarkusTest classes into jacoco-quarkus.exec instead of
  // jacoco/test.exec: include it, otherwise Sonar sees those classes as uncovered.
  executionData(layout.buildDirectory.file("jacoco-quarkus.exec"))
  reports { xml.required.set(true) }
}

tasks.test {
  useJUnitPlatform()
  finalizedBy(tasks.jacocoTestReport) // report is always generated after tests run
}

tasks.named("compileJava") { dependsOn("quarkusGenerateCode") }

configure<com.diffplug.gradle.spotless.SpotlessExtension> {
  kotlin {
    toggleOffOn()
    targetExclude("build/**/*")
    ktfmt().kotlinlangStyle()
  }
  kotlinGradle {
    toggleOffOn()
    targetExclude("build/**/*.kts")
    ktfmt().googleStyle()
  }
}
