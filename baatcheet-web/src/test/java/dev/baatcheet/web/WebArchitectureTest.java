package dev.baatcheet.web;

import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;

import com.tngtech.archunit.core.importer.ImportOption;
import com.tngtech.archunit.junit.AnalyzeClasses;
import com.tngtech.archunit.junit.ArchTest;
import com.tngtech.archunit.lang.ArchRule;
import com.tngtech.archunit.library.GeneralCodingRules;

/**
 * Module rules for the web app (docs/specs/02-architecture.md §2). More rules (e.g. controllers
 * never use repositories) arrive with the code they guard (T2.14).
 */
@AnalyzeClasses(
    packages = "dev.baatcheet.web",
    importOptions = ImportOption.DoNotIncludeTests.class)
class WebArchitectureTest {

  @ArchTest
  static final ArchRule noDependencyOnOtherTransports =
      noClasses()
          .should()
          .dependOnClassesThat()
          .resideInAnyPackage(
              "dev.baatcheet.tcp..", "dev.baatcheet.cli..", "dev.baatcheet.protocol..");

  @ArchTest
  static final ArchRule logsThroughSlf4jOnly =
      noClasses().should().dependOnClassesThat().resideInAPackage("ch.qos.logback..");

  @ArchTest
  static final ArchRule noStandardStreams =
      GeneralCodingRules.NO_CLASSES_SHOULD_ACCESS_STANDARD_STREAMS;

  /**
   * Controllers are thin: they call services, never repositories or entities (06-security §3.6).
   */
  @ArchTest
  static final ArchRule controllersDoNotTouchPersistence =
      noClasses()
          .that()
          .areAnnotatedWith(org.springframework.web.bind.annotation.RestController.class)
          .should()
          .dependOnClassesThat()
          .resideInAPackage("dev.baatcheet.web.persistence..");

  /** Constructor injection only (coding conventions §3.8). Empty is fine until fields exist. */
  @ArchTest
  static final ArchRule noFieldInjection =
      GeneralCodingRules.NO_CLASSES_SHOULD_USE_FIELD_INJECTION.allowEmptyShould(true);
}
