package dev.baatcheet.cli;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** T1.01: proves the module compiles and tests run on the expected JDK. */
class BuildSmokeTest {

  @Test
  @DisplayName("T1.01: tests run on JDK 25 or newer (ADR-001)")
  void runsOnJava25OrNewer() {
    assertThat(Runtime.version().feature()).isGreaterThanOrEqualTo(25);
  }
}
