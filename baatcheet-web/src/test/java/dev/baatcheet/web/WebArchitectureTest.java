package dev.baatcheet.web;

import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;
import static com.tngtech.archunit.library.dependencies.SlicesRuleDefinition.slices;

import com.tngtech.archunit.core.importer.ImportOption;
import com.tngtech.archunit.junit.AnalyzeClasses;
import com.tngtech.archunit.junit.ArchTest;
import com.tngtech.archunit.lang.ArchRule;
import com.tngtech.archunit.library.GeneralCodingRules;
import org.springframework.stereotype.Controller;
import org.springframework.web.bind.annotation.RestController;

/**
 * Module rules for the web app (docs/specs/02-architecture.md §2, T2.14). Package dependencies
 * point one way: {@code realtime → message → dm → room → persistence}; {@code config} wires
 * everything.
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
   * Controllers — REST and STOMP — are thin: they call services, never repositories or entities
   * (06-security §3.6: entities are never serialized).
   */
  @ArchTest
  static final ArchRule controllersDoNotTouchPersistence =
      noClasses()
          .that()
          .areAnnotatedWith(RestController.class)
          .or()
          .areAnnotatedWith(Controller.class)
          .should()
          .dependOnClassesThat()
          .resideInAPackage("dev.baatcheet.web.persistence..");

  /** No dependency cycles between the feature packages. */
  @ArchTest
  static final ArchRule featurePackagesAreFreeOfCycles =
      slices().matching("dev.baatcheet.web.(*)..").should().beFreeOfCycles();

  /**
   * Services publish domain events and never call STOMP code (02-architecture §5.2), so Phase 3 can
   * replace the delivery without touching them.
   */
  @ArchTest
  static final ArchRule servicesDoNotKnowRealtimeDelivery =
      noClasses()
          .that()
          .resideInAnyPackage(
              "dev.baatcheet.web.room..",
              "dev.baatcheet.web.message..",
              "dev.baatcheet.web.dm..",
              "dev.baatcheet.web.user..",
              "dev.baatcheet.web.presence..",
              "dev.baatcheet.web.auth..")
          .should()
          .dependOnClassesThat()
          .resideInAnyPackage("dev.baatcheet.web.realtime..", "org.springframework.messaging..");

  /** Persistence is the bottom layer: it may only use shared helpers. */
  @ArchTest
  static final ArchRule persistenceDependsOnNothingAbove =
      noClasses()
          .that()
          .resideInAPackage("dev.baatcheet.web.persistence..")
          .should()
          .dependOnClassesThat()
          .resideInAnyPackage(
              "dev.baatcheet.web.auth..",
              "dev.baatcheet.web.config..",
              "dev.baatcheet.web.dm..",
              "dev.baatcheet.web.message..",
              "dev.baatcheet.web.ratelimit..",
              "dev.baatcheet.web.realtime..",
              "dev.baatcheet.web.room..",
              "dev.baatcheet.web.user..");

  /**
   * 06-security §3.6: SQL is written in one place. Plain JDBC and JPA query APIs are only used in
   * {@code persistence}, where every statement is a constant with named parameters (reviewed in
   * T2.14).
   */
  @ArchTest
  static final ArchRule sqlOnlyInPersistence =
      noClasses()
          .that()
          .resideOutsideOfPackage("dev.baatcheet.web.persistence..")
          .should()
          .dependOnClassesThat()
          .resideInAnyPackage("org.springframework.jdbc..", "jakarta.persistence..")
          .orShould()
          .dependOnClassesThat()
          .haveFullyQualifiedName("org.springframework.data.jpa.repository.Query");

  /** Constructor injection only (coding conventions §3.8). Empty is fine until fields exist. */
  @ArchTest
  static final ArchRule noFieldInjection =
      GeneralCodingRules.NO_CLASSES_SHOULD_USE_FIELD_INJECTION.allowEmptyShould(true);
}
