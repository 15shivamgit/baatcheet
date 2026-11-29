package dev.baatcheet.cli;

import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;

import com.tngtech.archunit.core.importer.ImportOption;
import com.tngtech.archunit.junit.AnalyzeClasses;
import com.tngtech.archunit.junit.ArchTest;
import com.tngtech.archunit.lang.ArchRule;
import com.tngtech.archunit.library.GeneralCodingRules;

/**
 * T1.13 — the CLI client talks to the server only through the protocol module
 * (docs/specs/02-architecture.md §2): it must work against any server that speaks the protocol.
 */
@AnalyzeClasses(
    packages = "dev.baatcheet.cli",
    importOptions = ImportOption.DoNotIncludeTests.class)
class CliArchitectureTest {

  @ArchTest
  static final ArchRule usesOnlyTheProtocolModule =
      noClasses()
          .should()
          .dependOnClassesThat()
          .resideInAnyPackage(
              "dev.baatcheet.core..",
              "dev.baatcheet.tcp..",
              "dev.baatcheet.web..",
              "org.slf4j..",
              "ch.qos.logback..");

  /** Keyboard and screen are injected into CliClient; only Main touches the real terminal. */
  @ArchTest
  static final ArchRule onlyMainUsesStandardStreams =
      noClasses()
          .that()
          .doNotHaveSimpleName("Main")
          .should(GeneralCodingRules.ACCESS_STANDARD_STREAMS);

  @ArchTest
  static final ArchRule noJavaUtilLogging =
      GeneralCodingRules.NO_CLASSES_SHOULD_USE_JAVA_UTIL_LOGGING;

  @ArchTest
  static final ArchRule noGenericExceptions =
      GeneralCodingRules.NO_CLASSES_SHOULD_THROW_GENERIC_EXCEPTIONS;
}
