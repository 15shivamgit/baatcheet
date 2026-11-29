package dev.baatcheet.core;

import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;

import com.tngtech.archunit.core.importer.ImportOption;
import com.tngtech.archunit.junit.AnalyzeClasses;
import com.tngtech.archunit.junit.ArchTest;
import com.tngtech.archunit.lang.ArchRule;

/** NFR-06 / ADR-006: the core stays independent of transports and frameworks. */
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
              "dev.baatcheet.protocol..",
              "dev.baatcheet.tcp..",
              "dev.baatcheet.cli..",
              "dev.baatcheet.web..")
          .allowEmptyShould(true);
}
