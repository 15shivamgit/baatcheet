package dev.baatcheet.core;

import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;
import static com.tngtech.archunit.library.dependencies.SlicesRuleDefinition.slices;

import com.tngtech.archunit.core.importer.ImportOption;
import com.tngtech.archunit.junit.AnalyzeClasses;
import com.tngtech.archunit.junit.ArchTest;
import com.tngtech.archunit.lang.ArchRule;
import com.tngtech.archunit.library.GeneralCodingRules;

/** NFR-06 / ADR-006: the core stays independent of transports and frameworks, and well layered. */
@AnalyzeClasses(
    packages = "dev.baatcheet.core",
    importOptions = ImportOption.DoNotIncludeTests.class)
class CoreArchitectureTest {

  @ArchTest
  static final ArchRule coreHasNoFrameworkOrNetworkDependencies =
      noClasses()
          .that()
          .resideInAPackage("dev.baatcheet.core..")
          .should()
          .dependOnClassesThat()
          .resideInAnyPackage(
              "java.net..",
              "org.springframework..",
              "jakarta..",
              "redis..",
              "io.lettuce..",
              "ch.qos.logback..",
              "dev.baatcheet.protocol..",
              "dev.baatcheet.tcp..",
              "dev.baatcheet.cli..",
              "dev.baatcheet.web..")
          .allowEmptyShould(true);

  /** Value types, errors, events and the rate limiter know nothing about services or ports. */
  @ArchTest
  static final ArchRule buildingBlocksDoNotDependOnServices =
      noClasses()
          .that()
          .resideInAnyPackage(
              "dev.baatcheet.core.domain..",
              "dev.baatcheet.core.error..",
              "dev.baatcheet.core.event..",
              "dev.baatcheet.core.ratelimit..")
          .should()
          .dependOnClassesThat()
          .resideInAnyPackage("dev.baatcheet.core.service..", "dev.baatcheet.core.port..");

  @ArchTest
  static final ArchRule packagesAreFreeOfCycles =
      slices().matching("dev.baatcheet.core.(*)..").should().beFreeOfCycles();

  @ArchTest
  static final ArchRule noStandardStreams =
      GeneralCodingRules.NO_CLASSES_SHOULD_ACCESS_STANDARD_STREAMS;

  @ArchTest
  static final ArchRule noJavaUtilLogging =
      GeneralCodingRules.NO_CLASSES_SHOULD_USE_JAVA_UTIL_LOGGING;

  @ArchTest
  static final ArchRule noGenericExceptions =
      GeneralCodingRules.NO_CLASSES_SHOULD_THROW_GENERIC_EXCEPTIONS;
}
