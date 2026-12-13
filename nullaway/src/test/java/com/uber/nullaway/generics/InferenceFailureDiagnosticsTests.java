package com.uber.nullaway.generics;

import static com.google.common.truth.Truth.assertThat;

import com.google.errorprone.FileObjects;
import com.uber.nullaway.NullAwayTestsBase;
import java.util.List;
import org.junit.Test;

/** Checks diagnostics for failed problems without suppressing independent nested inference. */
public class InferenceFailureDiagnosticsTests extends NullAwayTestsBase {

  @Test
  public void deferredRootFailureDoesNotHideIndependentNullableReceiver() {
    makeTestHelperWithArgs(
            JSpecifyJavacConfig.withJSpecifyModeArgs(
                List.of(
                    "-XepOpt:NullAway:OnlyNullMarked=true",
                    "-XepOpt:NullAway:WarnOnGenericInferenceFailure=true")))
        .addSourceLines(
            "Test.java",
            """
            import org.jspecify.annotations.NullMarked;
            import org.jspecify.annotations.Nullable;
            @NullMarked class Test {
              static <T> T first(T first, T second) { return first; }
              static <T extends @Nullable Object> T id(T value) { return value; }
              void failureBeforeIndependentCall(@Nullable String value) {
                // BUG: Diagnostic contains: inference failure
                first(null,
                    // BUG: Diagnostic contains: dereferenced expression
                    id(value).length());
              }
              void nonNullControl(String value) {
                first(1, id(value).length());
              }
            }
            """)
        .doTest();
  }

  @Test
  public void rootFailureDoesNotContextualizeUntouchedCallsOrHideFixedAndScalarErrors() {
    String source =
        """
        import java.util.List;
        import org.jspecify.annotations.NullMarked;
        import org.jspecify.annotations.Nullable;
        @NullMarked class Test {
          static class Box<T extends @Nullable Object> {}
          static <U extends @Nullable Object> Box<U> box(U value) { return new Box<>(); }
          static <T, S> void takeBox(Box<T> first, Box<S> second,
              List<String> fixed, String scalar) {}
          void independentErrors(Box<@Nullable String> first,
              List<@Nullable String> independent, @Nullable String scalar) {
            takeBox(
                first,
                box(
                    box(null)),
                independent,
                scalar);
          }
          void nonNullControl(Box<String> first, List<String> fixed, String scalar) {
            takeBox(first, box(box(new Object())), fixed, scalar);
          }
        }
        """;
    List<String> diagnostics = diagnostics(source, false);
    assertThat(diagnostics).hasSize(3);
    assertThat(
            diagnostics.stream()
                .filter(text -> text.startsWith(locationOf(source, "first,")))
                .toList())
        .hasSize(1);
    assertThat(
            diagnostics.stream()
                .filter(text -> text.startsWith(locationOf(source, "independent,")))
                .toList())
        .hasSize(1);
    assertThat(
            diagnostics.stream()
                .filter(text -> text.contains("passing @Nullable parameter"))
                .toList())
        .hasSize(1);
    assertThat(diagnostics.stream().anyMatch(text -> text.startsWith(locationOf(source, "box("))))
        .isFalse();
  }

  @Test
  public void failedOuterInferenceStillChecksFixedResultsWithoutReinferringTheirInputs() {
    String source =
        """
        import java.util.function.Function;
        import java.util.function.Supplier;
        import org.jspecify.annotations.NullMarked;
        import org.jspecify.annotations.Nullable;
        @NullMarked class Test {
          static class Box<T extends @Nullable Object> {}
          static <U extends @Nullable Object> Box<U> box(U value) { return new Box<>(); }
          static @Nullable String nullableValue() { return null; }
          static <T, S> void boxLast(Supplier<T> supplier, Box<S> box) {}
          static <S> Box<@Nullable String> makeBox(Function<@Nullable String, Box<S>> function) {
            return new Box<>();
          }
          void fixedResultAfterRootFailure() {
            boxLast(Test::nullableValue,
                makeBox(
                    Test::box));
          }
          void unrelatedInputInferenceStillReportsItsOwnFailure() {
            makeBox(Test::box);
          }
          void nonNullControl() {
            boxLast(() -> "value", new Box<String>());
          }
        }
        """;
    List<String> diagnostics = diagnostics(source, true);
    assertThat(diagnostics).hasSize(3);
    List<String> fixedResult =
        diagnostics.stream()
            .filter(text -> text.startsWith(locationOf(source, "makeBox(")))
            .toList();
    assertThat(fixedResult).hasSize(1);
    assertThat(fixedResult.get(0))
        .contains("incompatible types: Box<@Nullable String> cannot be converted to Box<String>");
    List<String> independentInput =
        diagnostics.stream()
            .filter(text -> text.startsWith(locationOf(source, "makeBox(Test::box);")))
            .toList();
    assertThat(independentInput).hasSize(1);
    assertThat(independentInput.get(0)).contains("inference failure: type variable S");
    assertThat(diagnostics.stream().filter(text -> text.contains("type variable T")).count())
        .isEqualTo(1);
  }

  @Test
  public void nestedBoundViolationNamesTheDeclarationAndReportsAtTheLowerArgument() {
    makeTestHelperWithArgs(
            JSpecifyJavacConfig.withJSpecifyModeArgs(
                List.of(
                    "-XepOpt:NullAway:OnlyNullMarked=true",
                    "-XepOpt:NullAway:WarnOnGenericInferenceFailure=true")))
        .addSourceLines(
            "Test.java",
            """
            import java.util.ArrayList;
            import java.util.List;
            import org.jspecify.annotations.NullMarked;
            import org.jspecify.annotations.Nullable;
            @NullMarked class Test {
              static class NullableStrings extends ArrayList<@Nullable String> {}
              static class CleanStrings extends ArrayList<String> {}
              static <T extends @Nullable Object> T id(T value) { return value; }
              static <T extends List<String>> T requireClean(T value) { return value; }
              void nestedViolation(NullableStrings value) {
                id(requireClean(id(
                    // BUG: Diagnostic contains: violates upper bound List<String>
                    value)));
              }
              void nestedNonNullControl(CleanStrings value) {
                id(requireClean(id(value)));
              }
            }
            """)
        .doTest();
  }

  @Test
  public void nestedPlainSubclassViolationReportsOnlyTheLowerArgument() {
    String source =
        """
        import java.util.ArrayList;
        import java.util.List;
        import org.jspecify.annotations.NullMarked;
        import org.jspecify.annotations.Nullable;
        @NullMarked class Test {
          static class NullableStrings extends ArrayList<@Nullable String> {}
          static class CleanStrings extends ArrayList<String> {}
          static <T extends List<String>> void requireClean(T value) {}
          static <T extends List<String>> T requireCleanRet(T value) { return value; }
          void nestedViolation() {
            requireClean(requireCleanRet(
                new NullableStrings()));
          }
          void nonNullControl() {
            requireClean(requireCleanRet(new CleanStrings()));
          }
        }
        """;
    for (boolean warn : List.of(true, false)) {
      List<String> diagnostics = diagnostics(source, warn);
      assertThat(diagnostics).hasSize(1);
      String diagnostic = diagnostics.get(0);
      assertThat(diagnostic).startsWith(locationOf(source, "new NullableStrings()"));
      assertThat(diagnostic).contains("incompatible types:");
      assertThat(diagnostic).contains("inferred type for T of method");
      assertThat(diagnostic).contains("violates upper bound List<String>");
    }
  }

  @Test
  public void nestedGenericArgumentHasOneCompatibilityDiagnostic() {
    String source =
        """
        import java.util.List;
        import org.jspecify.annotations.NullMarked;
        import org.jspecify.annotations.Nullable;
        @NullMarked class Test {
          static <T extends List<String>> void requireClean(T value) {}
          static <T extends List<String>> T requireCleanRet(T value) { return value; }
          void nestedViolation(List<@Nullable String> value) {
            requireClean(requireCleanRet(
                value));
          }
          void nonNullControl(List<String> value) {
            requireClean(requireCleanRet(value));
          }
        }
        """;
    for (boolean warn : List.of(true, false)) {
      List<String> diagnostics = diagnostics(source, warn);
      assertThat(diagnostics).hasSize(1);
      assertThat(diagnostics.get(0)).startsWith(locationOf(source, "value));"));
      assertThat(diagnostics.get(0)).contains("incompatible types:");
    }
  }

  @Test
  public void uniqueOffendingLowerIsNotConfusedWithAnEarlierCleanArgument() {
    String source =
        """
        import java.util.ArrayList;
        import java.util.List;
        import org.jspecify.annotations.NullMarked;
        import org.jspecify.annotations.Nullable;
        @NullMarked class Test {
          static class NullableStrings extends ArrayList<@Nullable String> {}
          static class CleanStrings extends ArrayList<String> {}
          static <T extends List<String>> void requireClean(T first, T second) {}
          void secondArgument(NullableStrings bad, CleanStrings clean) {
            requireClean(clean,
                bad);
          }
          void nonNullControl(CleanStrings clean) {
            requireClean(clean, clean);
          }
        }
        """;
    List<String> diagnostics = diagnostics(source, true);
    assertThat(diagnostics).hasSize(1);
    assertThat(diagnostics.get(0)).startsWith(locationOf(source, "bad);"));
    assertThat(diagnostics.get(0)).contains("violates upper bound List<String>");
  }

  @Test
  public void failedBoundInferenceStillChecksIndependentFixedFormals() {
    String source =
        """
        import java.util.ArrayList;
        import java.util.List;
        import org.jspecify.annotations.NullMarked;
        import org.jspecify.annotations.Nullable;
        @NullMarked class Test {
          static class NullableStrings extends ArrayList<@Nullable String> {}
          static class CleanStrings extends ArrayList<String> {}
          static <T extends List<String>> void requireClean(T first, T second, List<String> fixed) {}
          void independentMismatch(NullableStrings bad, CleanStrings clean,
              List<@Nullable String> independent) {
            requireClean(clean,
                bad,
                independent);
          }
          void independentNonNullControl(NullableStrings bad, CleanStrings clean,
              List<String> fixed) {
            requireClean(clean,
                bad, fixed);
          }
        }
        """;
    for (boolean warn : List.of(true, false)) {
      List<String> diagnostics = diagnostics(source, warn);
      assertThat(diagnostics).hasSize(3);
      assertThat(diagnostics.stream().filter(text -> text.contains("violates upper bound")).count())
          .isEqualTo(2);
      List<String> independent =
          diagnostics.stream().filter(text -> !text.contains("violates upper bound")).toList();
      assertThat(independent).hasSize(1);
      assertThat(independent.get(0)).startsWith(locationOf(source, "independent);"));
      assertThat(independent.get(0)).contains("incompatible types:");
    }
  }

  @Test
  public void failedBoundInferenceStillChecksFixedNestedSlotsInMixedFormals() {
    String source =
        """
        import java.util.ArrayList;
        import java.util.List;
        import java.util.Map;
        import org.jspecify.annotations.NullMarked;
        import org.jspecify.annotations.Nullable;
        @NullMarked class Test {
          static class NullableStrings extends ArrayList<@Nullable String> {}
          static class CleanStrings extends ArrayList<String> {}
          static <T extends List<String>, U extends @Nullable Object>
              void check(T bad, Map<U, List<String>> other) {}
          void boundAndFixedNestedMismatch(Map<String, List<@Nullable String>> mixed) {
            check(
                new NullableStrings(),
                mixed);
          }
          void inferredKeyMayBeNullable(Map<@Nullable String, List<String>> good) {
            check(new NullableStrings(), good);
          }
          void nonNullControl(Map<@Nullable String, List<String>> good) {
            check(new CleanStrings(), good);
          }
        }
        """;
    for (boolean warn : List.of(true, false)) {
      List<String> diagnostics = diagnostics(source, warn);
      assertThat(diagnostics).hasSize(3);
      assertThat(diagnostics.stream().filter(text -> text.contains("violates upper bound")).count())
          .isEqualTo(2);
      List<String> fixedNested =
          diagnostics.stream().filter(text -> !text.contains("violates upper bound")).toList();
      assertThat(fixedNested).hasSize(1);
      assertThat(fixedNested.get(0)).startsWith(locationOf(source, "mixed);"));
      assertThat(fixedNested.get(0)).contains("incompatible types:");
      assertThat(fixedNested.get(0)).contains("List<@Nullable String>");
      assertThat(fixedNested.get(0)).contains("List<String>");
    }
  }

  @Test
  public void repeatedInvariantVariableDisagreementsRetainCompatibilityDiagnostics() {
    String source =
        """
        import java.util.ArrayList;
        import java.util.List;
        import java.util.Map;
        import org.jspecify.annotations.NullMarked;
        import org.jspecify.annotations.Nullable;
        @NullMarked class Test {
          static class NullableStrings extends ArrayList<@Nullable String> {}
          static <T extends List<String>, U extends @Nullable Object>
              void check(T bad, Map<U, Map<U, List<String>>> other) {}
          void onlyQualifierContradiction(Map<String, Map<@Nullable String, List<String>>> differentKeys) {
            check(new NullableStrings(), differentKeys);
          }
          void qualifierContradictionAndFixedNestedMismatch(
              Map<String, Map<@Nullable String, List<@Nullable String>>> mixed) {
            check(
                new NullableStrings(),
                mixed);
          }
        }
        """;
    List<String> diagnostics = diagnostics(source, true);
    assertThat(diagnostics).hasSize(4);
    assertThat(
            diagnostics.stream()
                .filter(
                    text ->
                        text.contains("inference failure: type variable U constrained to be both"))
                .toList())
        .hasSize(2);
    // U's invariant occurrences genuinely disagree, before T's nested bound is validated.
    assertThat(diagnostics.stream().anyMatch(text -> text.contains("violates upper bound")))
        .isFalse();
    List<String> compatibility =
        diagnostics.stream().filter(text -> text.contains("incompatible types:")).toList();
    assertThat(compatibility).hasSize(2);
    assertThat(
            compatibility.stream()
                .filter(
                    text ->
                        text.startsWith(
                            locationOf(source, "check(new NullableStrings(), differentKeys);")))
                .toList())
        .hasSize(1);
    List<String> mixed =
        compatibility.stream()
            .filter(text -> text.startsWith(locationOf(source, "mixed);")))
            .toList();
    assertThat(mixed).hasSize(1);
    assertThat(mixed.get(0)).contains("List<@Nullable String>");
    assertThat(mixed.get(0)).contains("List<String>");

    List<String> withoutWarnings = diagnostics(source, false);
    assertThat(withoutWarnings).hasSize(2);
    assertThat(withoutWarnings.stream().allMatch(text -> text.contains("incompatible types:")))
        .isTrue();
  }

  @Test
  public void reportedContradictionsDoNotMaskAllocationCompatibilityContracts() {
    String source =
        """
        import org.jspecify.annotations.NullMarked;
        import org.jspecify.annotations.Nullable;
        @NullMarked class Test {
          interface Foo<T extends @Nullable Object> {}
          static class Bar<T extends @Nullable Object> {
            Bar(Foo<T> value) {}
          }
          static class Baz<T extends @Nullable Object> {
            Baz(Bar<T> value) {}
          }
          static Foo<@Nullable String> nullableFoo() { throw new UnsupportedOperationException(); }
          static <U extends @Nullable Object> Foo<U> id(Foo<U> value) { return value; }
          static <U extends @Nullable Object> Bar<U> idBar(Bar<U> value) { return value; }
          Bar<String> allocationOwnsContradiction() {
            return new Bar<>(nullableFoo());
          }
          Baz<String> nestedAllocationOwnsContradiction() {
            return new Baz<>(new Bar<>(nullableFoo()));
          }
          Bar<String> allocationRootWithMethodOwnedContradiction() {
            return new Bar<>(id(nullableFoo()));
          }
          Bar<String> methodRootWithAllocationOwnedContradiction() {
            return idBar(new Bar<>(nullableFoo()));
          }
          Bar<@Nullable String> nullableAllocationControl() {
            return new Bar<>(id(nullableFoo()));
          }
          Bar<@Nullable String> nullableMethodRootControl() {
            return idBar(new Bar<>(nullableFoo()));
          }
        }
        """;
    List<String> diagnostics = diagnostics(source, true);
    List<String> compatibility =
        diagnostics.stream().filter(text -> text.contains("incompatible types:")).toList();
    assertThat(compatibility).hasSize(4);
    for (String diagnostic : compatibility) {
      assertThat(diagnostic)
          .contains("incompatible types: Foo<@Nullable String> cannot be converted to Foo<String>");
    }
    assertThat(diagnostics.stream().filter(text -> text.contains("inference failure:")).toList())
        .hasSize(4);
    assertThat(diagnostics).hasSize(8);
  }

  @Test
  public void nonNullUpperBoundFailureStillHasCompatibilityDiagnosticsWithoutWarnings() {
    String source =
        """
        import org.jspecify.annotations.NullMarked;
        import org.jspecify.annotations.Nullable;
        @NullMarked class Test {
          static class Box<T extends @Nullable Object> {}
          static <T> void requireNonNull(Box<T> value) {}
          void nullableArgument(Box<@Nullable String> value) {
            requireNonNull(value);
          }
        }
        """;
    List<String> diagnostics = diagnostics(source, false);
    assertThat(diagnostics).hasSize(1);
    assertThat(diagnostics.get(0))
        .contains("incompatible types: Box<@Nullable String> cannot be converted to Box<String>");
  }

  @Test
  public void fixedNestedSlotsSurviveArrayAndWildcardMasking() {
    String source =
        """
        import java.util.ArrayList;
        import java.util.List;
        import java.util.Map;
        import org.jspecify.annotations.NullMarked;
        import org.jspecify.annotations.Nullable;
        @NullMarked class Test {
          static class NullableStrings extends ArrayList<@Nullable String> {}
          static <T extends List<String>, U extends @Nullable Object>
              void array(T bad, Map<U, List<String>>[] other) {}
          static <T extends List<String>, U extends @Nullable Object>
              void wildcard(T bad, Map<U, ? extends List<String>> other) {}
          void arrayMismatch(Map<String, List<@Nullable String>>[] arrayValues) {
            array(
                new NullableStrings(),
                arrayValues);
          }
          void wildcardMismatch(Map<String, ? extends List<@Nullable String>> wildcardValues) {
            wildcard(
                new NullableStrings(),
                wildcardValues);
          }
        }
        """;
    List<String> diagnostics = diagnostics(source, true);
    assertThat(diagnostics).hasSize(4);
    List<String> fixedNested =
        diagnostics.stream().filter(text -> !text.contains("violates upper bound")).toList();
    assertThat(fixedNested).hasSize(2);
    assertThat(
            fixedNested.stream()
                .filter(text -> text.startsWith(locationOf(source, "arrayValues);")))
                .toList())
        .hasSize(1);
    assertThat(
            fixedNested.stream()
                .filter(text -> text.startsWith(locationOf(source, "wildcardValues);")))
                .toList())
        .hasSize(1);
  }

  @Test
  public void ambiguousLowerArgumentsFallBackToTheCall() {
    String source =
        """
        import java.util.ArrayList;
        import java.util.List;
        import org.jspecify.annotations.NullMarked;
        import org.jspecify.annotations.Nullable;
        @NullMarked class Test {
          static class NullableStrings extends ArrayList<@Nullable String> {}
          static <T extends List<String>> void requireClean(T first, T second) {}
          void ambiguous(NullableStrings first, NullableStrings second) {
            requireClean(
                first,
                second);
          }
        }
        """;
    List<String> diagnostics = diagnostics(source, true);
    assertThat(diagnostics).hasSize(1);
    assertThat(diagnostics.get(0)).startsWith(locationOf(source, "requireClean("));
    assertThat(diagnostics.get(0)).contains("violates upper bound List<String>");
  }

  @Test
  public void nestedBoundViolationInsidePolyNullDoesNotCascade() {
    String source =
        """
        import com.uber.lib.unannotated.PolyNullMethods;
        import java.util.ArrayList;
        import java.util.List;
        import org.jspecify.annotations.NullMarked;
        import org.jspecify.annotations.Nullable;
        @NullMarked class Test {
          static class NullableStrings extends ArrayList<@Nullable String> {}
          static class CleanStrings extends ArrayList<String> {}
          static <T extends List<String>> T requireCleanRet(T value) { return value; }
          void nestedViolation() {
            PolyNullMethods.genericFirst(requireCleanRet(
                new NullableStrings()), () -> "fallback").hashCode();
          }
          void nonNullControl() {
            PolyNullMethods.genericFirst(requireCleanRet(new CleanStrings()), () -> "fallback")
                .hashCode();
          }
        }
        """;
    List<String> diagnostics = diagnostics(source, true);
    assertThat(diagnostics).hasSize(1);
    assertThat(diagnostics.get(0)).startsWith(locationOf(source, "new NullableStrings()"));
    assertThat(diagnostics.get(0)).contains("violates upper bound List<String>");
    assertThat(diagnostics.get(0)).doesNotContain("linked nullness");
  }

  @Test
  public void recursiveBoundRootContradictionsStillFollowTheWarningFlag() {
    String source =
        """
        import org.jspecify.annotations.NullMarked;
        import org.jspecify.annotations.Nullable;
        @NullMarked class Test {
          interface Cycle<T extends @Nullable Object> {}
          static class CleanCycle implements Cycle<CleanCycle> {}
          static class NullableCycle implements Cycle<@Nullable NullableCycle> {}
          static <T extends Cycle<T>> T checked(T value) { return value; }
          void recursiveViolation(NullableCycle value) {
            checked(value);
          }
          void nonNullControl(CleanCycle value) {
            checked(value);
          }
        }
        """;
    List<String> diagnostics = diagnostics(source, true);
    assertThat(diagnostics).hasSize(1);
    assertThat(diagnostics.get(0)).contains("inference failure:");
    assertThat(diagnostics(source, false)).isEmpty();
  }

  @Test
  public void zeroParameterLambdaDoesNotPublishProvisionalVarTypes() {
    makeTestHelperWithArgs(
            JSpecifyJavacConfig.withJSpecifyModeArgs(
                List.of("-XepOpt:NullAway:OnlyNullMarked=true")))
        .addSourceLines(
            "Test.java",
            """
            import java.util.function.Supplier;
            import org.jspecify.annotations.NullMarked;
            import org.jspecify.annotations.Nullable;
            @NullMarked class Test {
              static <T extends @Nullable Object> T id(T value) { return value; }
              static <T extends @Nullable Object> T from(Supplier<T> supplier) {
                return supplier.get();
              }
              void nullableCapture(@Nullable String value) {
                var computed = from(() -> {
                  var result = id(value);
                  return result;
                });
                // BUG: Diagnostic contains: dereferenced expression
                computed.length();
              }
              void nonNullCapture(String value) {
                var computed = from(() -> {
                  var result = id(value);
                  return result;
                });
                computed.length();
              }
            }
            """)
        .doTest();
  }

  /** Compiles a fixture and keeps every positioned diagnostic, including unwanted cascades. */
  private List<String> diagnostics(String source, boolean warnOnInferenceFailure) {
    return compileAndReportDiagnostics(
        List.of(FileObjects.forSourceLines("Test.java", source)),
        JSpecifyJavacConfig.withJSpecifyModeArgs(
            List.of(
                "-d",
                temporaryFolder.getRoot().getAbsolutePath(),
                "-Xep:NullAway:WARN",
                "-XepOpt:NullAway:OnlyNullMarked=true",
                "-XepOpt:NullAway:WarnOnGenericInferenceFailure=" + warnOnInferenceFailure)));
  }

  /** Returns the diagnostic prefix for the first source line starting with an expression. */
  private static String locationOf(String source, String expression) {
    assertThat(source.lines().anyMatch(line -> line.stripLeading().startsWith(expression)))
        .isTrue();
    long line =
        source.lines().takeWhile(text -> !text.stripLeading().startsWith(expression)).count() + 1;
    return "Test.java:" + line + ": [NullAway] ";
  }
}
