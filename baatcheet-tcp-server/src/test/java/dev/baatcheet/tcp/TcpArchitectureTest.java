package dev.baatcheet.tcp;

import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;

import com.tngtech.archunit.core.importer.ImportOption;
import com.tngtech.archunit.junit.AnalyzeClasses;
import com.tngtech.archunit.junit.ArchTest;
import com.tngtech.archunit.lang.ArchRule;
import com.tngtech.archunit.library.GeneralCodingRules;

/**
 * T1.13 — rules for the TCP transport adapter (docs/specs/02-architecture.md §2–3,
 * docs/guides/coding-conventions.md).
 */
@AnalyzeClasses(
    packages = "dev.baatcheet.tcp",
    importOptions = ImportOption.DoNotIncludeTests.class)
class TcpArchitectureTest {

  /** Modules depend downwards only: nothing may depend on another transport or app. */
  @ArchTest
  static final ArchRule noDependencyOnOtherApps =
      noClasses()
          .should()
          .dependOnClassesThat()
          .resideInAnyPackage("dev.baatcheet.cli..", "dev.baatcheet.web..");

  /** Code logs through the SLF4J API; Logback is only the runtime backend (ADR-014). */
  @ArchTest
  static final ArchRule logsThroughSlf4jOnly =
      noClasses().should().dependOnClassesThat().resideInAPackage("ch.qos.logback..");

  /** Only the entry point may print to the terminal; everything else logs. */
  @ArchTest
  static final ArchRule onlyMainUsesStandardStreams =
      noClasses()
          .that()
          .doNotHaveSimpleName("Main")
          .should(GeneralCodingRules.ACCESS_STANDARD_STREAMS)
          .because("server code must log via SLF4J instead of printing");

  @ArchTest
  static final ArchRule noJavaUtilLogging =
      GeneralCodingRules.NO_CLASSES_SHOULD_USE_JAVA_UTIL_LOGGING;

  @ArchTest
  static final ArchRule noGenericExceptions =
      GeneralCodingRules.NO_CLASSES_SHOULD_THROW_GENERIC_EXCEPTIONS;
}
