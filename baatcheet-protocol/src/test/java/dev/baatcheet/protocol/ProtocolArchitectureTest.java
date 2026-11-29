package dev.baatcheet.protocol;

import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;

import com.tngtech.archunit.core.importer.ImportOption;
import com.tngtech.archunit.junit.AnalyzeClasses;
import com.tngtech.archunit.junit.ArchTest;
import com.tngtech.archunit.lang.ArchRule;

/** NFR-06: the protocol module is a pure codec with no I/O or framework dependencies. */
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
              "org.springframework..",
              "jakarta..",
              "org.slf4j..",
              "dev.baatcheet.core..",
              "dev.baatcheet.tcp..",
              "dev.baatcheet.cli..")
          .allowEmptyShould(true);
}
