package dev.baatcheet.protocol;

import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;

import com.tngtech.archunit.core.importer.ImportOption;
import com.tngtech.archunit.junit.AnalyzeClasses;
import com.tngtech.archunit.junit.ArchTest;
import com.tngtech.archunit.lang.ArchRule;
import com.tngtech.archunit.library.GeneralCodingRules;

/** NFR-06: the protocol module is a pure codec with no I/O, logging or framework dependencies. */
@AnalyzeClasses(
    packages = "dev.baatcheet.protocol",
    importOptions = ImportOption.DoNotIncludeTests.class)
class ProtocolArchitectureTest {

  @ArchTest
  static final ArchRule protocolHasNoIoOrFrameworkDependencies =
      noClasses()
          .that()
          .resideInAPackage("dev.baatcheet.protocol..")
          .should()
          .dependOnClassesThat()
          .resideInAnyPackage(
              "java.net..",
              "java.io..",
              "org.springframework..",
              "jakarta..",
              "org.slf4j..",
              "ch.qos.logback..",
              "dev.baatcheet.core..",
              "dev.baatcheet.tcp..",
              "dev.baatcheet.cli..")
          .allowEmptyShould(true);

  /** Command types are plain data; the parser depends on them, never the other way round. */
  @ArchTest
  static final ArchRule commandTypesDoNotDependOnParserOrCodec =
      noClasses()
          .that()
          .resideInAPackage("dev.baatcheet.protocol.command..")
          .should()
          .dependOnClassesThat()
          .resideInAPackage("dev.baatcheet.protocol");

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
