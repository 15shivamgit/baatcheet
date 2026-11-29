/**
 * Baatcheet core: the framework-free domain model, validation rules, {@code ChatService} and ports
 * shared by every transport (ADR-006).
 *
 * <p>This module must not depend on networking, Spring, Jakarta or Redis classes. The rule is
 * enforced by {@code CoreArchitectureTest}.
 */
package dev.baatcheet.core;
