package com.uber.nullaway.generics;

import static com.google.common.truth.Truth.assertThat;
import static com.google.common.truth.Truth.assertWithMessage;
import static com.google.errorprone.BugPattern.SeverityLevel.SUGGESTION;
import static com.google.errorprone.matchers.Description.NO_MATCH;
import static org.junit.jupiter.api.Assertions.assertThrows;

import com.google.errorprone.BugPattern;
import com.google.errorprone.CompilationTestHelper;
import com.google.errorprone.ErrorProneFlags;
import com.google.errorprone.VisitorState;
import com.google.errorprone.bugpatterns.BugChecker;
import com.google.errorprone.matchers.Description;
import com.google.errorprone.util.ASTHelpers;
import com.sun.source.tree.MethodTree;
import com.sun.tools.javac.code.Symbol;
import com.sun.tools.javac.code.Type;
import com.sun.tools.javac.code.TypeTag;
import com.uber.nullaway.NullAway;
import com.uber.nullaway.NullAwayTestsBase;
import com.uber.nullaway.Nullness;
import com.uber.nullaway.generics.ConstraintSolver.InferenceVariable;
import com.uber.nullaway.generics.ConstraintSolver.Solution;
import java.lang.reflect.InvocationTargetException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;
import javax.lang.model.element.Element;
import org.junit.Test;

/**
 * Checks root nullness facts and fallback, graph updates, cycles, immutable snapshots, and
 * certified proper substitutions.
 */
public class ConstraintSolverSolveTests extends NullAwayTestsBase {
  @Test
  public void knownQualifiersMatchInferredTypes() {
    CompilationTestHelper.newInstance(SolveChecker.class, getClass())
        .addSourceLines(
            "Test.java",
            """
            import org.jspecify.annotations.Nullable;
            class Test {
              <T extends @Nullable Object> void qualifiers(@Nullable String nullable, String nonNull) {}
            }
            """)
        .doTest();
  }

  @Test
  public void assertionFailuresBecomeDiagnosticsAndDoNotStopLaterFixtures() {
    CompilationTestHelper.newInstance(SolveChecker.class, getClass())
        .addSourceLines(
            "Test.java",
            """
            import org.jspecify.annotations.Nullable;
            class Test {
              // BUG: Diagnostic contains: assertionFailureFirst: expected fixture assertion
              <T> void assertionFailureFirst() {}
              <T extends @Nullable Object> void qualifiers(@Nullable String nullable, String nonNull) {}
              // BUG: Diagnostic contains: assertionFailureSecond: expected fixture assertion
              <T> void assertionFailureSecond() {}
            }
            """)
        .doTest();
  }

  @Test
  public void ownedInferenceVariablesAndDeferredFailures() {
    CompilationTestHelper.newInstance(SolveChecker.class, getClass())
        .addSourceLines(
            "Test.java",
            """
            import java.util.List;
            import org.jspecify.annotations.Nullable;
            class Test {
              <T extends @Nullable Object, U extends List<T>>
                  void ownedVariables(List<T> nested, U bounded, T[] array) {}
              <T extends @Nullable Object, U extends @Nullable Object>
                  void deferredFailure(@Nullable String nullable, String nonNull) {}
            }
            """)
        .doTest();
  }

  @Test
  public void nestedLowerChainsHaveBoundedWork() {
    checkPerformanceFixtures("chain", 12, 24);
  }

  @Test
  public void sharedLowerSlotsHaveLinearPreparationWork() {
    checkPerformanceFixtures("sharedLowers", 48, 96);
  }

  @Test
  public void materializedLowerValidationHasLinearWork() {
    checkPerformanceFixtures("materializedLowers", 48, 96);
  }

  @Test
  public void opaqueLowerSlotsDoNotHideLaterConflicts() {
    CompilationTestHelper.newInstance(SolveChecker.class, getClass())
        .addSourceLines(
            "Test.java",
            """
            import org.jspecify.annotations.*;
            @NullMarked class Test {
              static class Box<X extends @Nullable Object> {}
              static class Pair<X extends @Nullable Object, Y extends @Nullable Object> {}
              static class Outer<X extends @Nullable Object> { class Inner {} }
              <T> void lowerEvidenceNestedConflict(Box<Pair<String, String>> shape,
                  Box raw, Box<Pair<?, ?>> opaque, Box<Pair<String, ?>> first,
                  Box<Pair<?, String>> second, Box<Pair<@Nullable String, String>> conflict) {}
              <T> void lowerEvidenceNestedConsistent(Box<Pair<String, String>> shape,
                  Box raw, Box<Pair<?, ?>> opaque, Box<Pair<String, ?>> first,
                  Box<Pair<?, String>> second, Box<Pair<String, String>> consistent) {}
              <T, U extends @Nullable Object> void lowerEvidenceFixedConflict(
                  Box<Pair<String, String>> shape, Box<Pair<U, String>> opaque,
                  Box<Pair<String, String>> first, Box<Pair<@Nullable String, String>> conflict) {}
              <T, U extends @Nullable Object> void lowerEvidenceFixedRootConflict(
                  Box<Pair<String, String>> shape, Box<Pair<?, String>> opaque,
                  Box<Pair<@Nullable U, String>> root, Box<Pair<String, String>> first) {}
              <T> void lowerEvidenceArrayCovariance(Box<String>[] shape,
                  Box<?>[] opaque, Box<String>[] first, @Nullable Box<String>[] second) {}
              <T> void lowerEvidenceInvariantArrayConflict(Box<String[]> shape,
                  Box<?> opaque, Box<String[]> first, Box<@Nullable String[]> conflict) {}
              <T> void lowerEvidenceWildcardConflict(Box<? extends Pair<String, String>> shape,
                  Box<? extends Pair<?, ?>> opaque, Box<? extends Pair<String, ?>> first,
                  Box<? extends Pair<@Nullable String, String>> conflict) {}
              <T> void lowerEvidenceWildcardCovariance(Box<? extends Pair<String, String>> shape,
                  Box<? extends Pair<?, ?>> opaque, Box<? extends Pair<String, String>> first,
                  Box<? extends @Nullable Pair<String, String>> second) {}
              <T> void lowerEvidenceEnclosingConflict(Box<Outer<String>.Inner> shape,
                  Box<Outer<?>.Inner> opaque, Box<Outer<String>.Inner> first,
                  Box<Outer<@Nullable String>.Inner> conflict) {}
            }
            """)
        .doTest();
  }

  @Test
  public void structuredBoundsReuseSnapshotsAndInvalidateAfterUpdates() {
    checkPerformanceFixtures("boundSnapshots", 2);
  }

  @Test
  public void symbolMembershipScansSharedAndRecursiveBoundsOnce() {
    CompilationTestHelper.newInstance(SolveChecker.class, getClass())
        .addSourceLines(
            "Test.java",
            """
            class Test {
              <T extends Comparable<T>, U> void symbolScan(T value, U other) {}
            }
            """)
        .doTest();
  }

  /** Creates real javac declarations at two sizes for deterministic work-count regressions. */
  private void checkPerformanceFixtures(String prefix, int... depths) {
    StringBuilder source =
        new StringBuilder(
            "import org.jspecify.annotations.*; @NullMarked class Test { "
                + "static class Box<T extends @Nullable Object> {} ");
    for (int depth : depths) {
      List<String> declarations = new ArrayList<>();
      for (int index = 0; index < depth; index++) {
        declarations.add("T" + index + " extends @Nullable Object");
      }
      source
          .append("<")
          .append(String.join(",", declarations))
          .append("> void ")
          .append(prefix)
          .append(depth)
          .append("(Box<String> box, String word) {}");
    }
    source.append("}");
    CompilationTestHelper.newInstance(SolveChecker.class, getClass())
        .addSourceLines("Test.java", source.toString())
        .doTest();
  }

  @Test
  public void rootFactsExcludeCandidateDefaultsAndNonQualifierStates() {
    CompilationTestHelper.newInstance(SolveChecker.class, getClass())
        .addSourceLines(
            "Test.java",
            """
            import java.util.List;
            import org.jspecify.annotations.Nullable;
            class Test {
              <T extends @Nullable Object> void rootFacts(List<?> value) {}
            }
            """)
        .doTest();
  }

  @Test
  public void cyclesAndLaterBoundsDoNotPoisonOtherResolutions() {
    CompilationTestHelper.newInstance(SolveChecker.class, getClass())
        .addSourceLines(
            "Test.java",
            """
            import org.jspecify.annotations.NullMarked;
            import org.jspecify.annotations.Nullable;
            @NullMarked class Test {
              static class Box<X extends @Nullable Object> {}
              <T extends @Nullable Object, U extends @Nullable Object, V extends @Nullable Object>
                  void cycleForward(Box<String> box, String word) {}
              <T extends @Nullable Object, U extends @Nullable Object, V extends @Nullable Object>
                  void cycleReverse(Box<String> box, String word) {}
              <T extends @Nullable Object, U extends @Nullable Object, V extends @Nullable Object>
                  void concreteLowerBeforeCycle(Box<String> box, String word) {}
              <T extends Comparable<T>, U extends @Nullable Object, V extends @Nullable Object>
                  void fBoundWithConcreteLower(Box<String> box, String word) {}
              <T extends @Nullable Object, U extends @Nullable Object, V extends @Nullable Object>
                  void graphUpdate(Box<String> box, String word) {}
            }
            """)
        .doTest();
  }

  @Test
  public void knownNullnessFallbackRetainsNullableWildcardResult() {
    makeTestHelperWithArgs(
            JSpecifyJavacConfig.withJSpecifyModeArgs(
                List.of("-XepOpt:NullAway:OnlyNullMarked=true")))
        .addSourceLines(
            "Test.java",
            """
            import java.util.List;
            import org.jspecify.annotations.NullMarked;
            import org.jspecify.annotations.Nullable;
            @NullMarked class Test {
              static <T extends @Nullable Object> T identity(T value) {
                return value;
              }
              static void nullableWildcard(@Nullable List<?> input) {
                // BUG: Diagnostic contains: dereferenced expression
                identity(input).size();
              }
              static void nonNullWildcard(List<?> input) {
                identity(input).size();
              }
            }
            """)
        .doTest();
  }

  @Test
  public void compilerWrapChainPreservesNestedNullness() {
    int depth = 18;
    String nullableType = "@Nullable String";
    String nonNullType = "String";
    String expression = "value";
    for (int index = 0; index < depth; index++) {
      nullableType = "Box<" + nullableType + ">";
      nonNullType = "Box<" + nonNullType + ">";
      expression = "wrap(" + expression + ")";
    }
    makeTestHelperWithArgs(
            JSpecifyJavacConfig.withJSpecifyModeArgs(
                List.of("-XepOpt:NullAway:OnlyNullMarked=true")))
        .addSourceLines(
            "Test.java",
            """
            import org.jspecify.annotations.NullMarked;
            import org.jspecify.annotations.Nullable;
            @NullMarked class Test {
              static class Box<T extends @Nullable Object> {}
              static <T extends @Nullable Object> Box<T> wrap(T value) {
                throw new UnsupportedOperationException();
              }
              static void acceptsNullable(%s value) {}
              static void acceptsNonNull(%s value) {}
              static void nullableLeaf(@Nullable String value) {
                var result = %s;
                acceptsNullable(result);
                // BUG: Diagnostic contains: incompatible types
                acceptsNonNull(result);
              }
              static void nonNullLeaf(String value) {
                var result = %s;
                acceptsNonNull(result);
                // BUG: Diagnostic contains: incompatible types
                acceptsNullable(result);
              }
            }
            """
                .formatted(nullableType, nonNullType, expression, expression))
        .doTest();
  }

  /** Uses real compiler symbols and checks certification separately from diagnostic candidates. */
  @BugPattern(summary = "Checks constraint solver solve contracts", severity = SUGGESTION)
  public static final class SolveChecker extends BugChecker
      implements BugChecker.MethodTreeMatcher {
    /** Reports assertion failures as diagnostics so later fixtures are still checked. */
    @Override
    public Description matchMethod(MethodTree tree, VisitorState state) {
      try {
        return checkMethod(tree, state);
      } catch (AssertionError failed) {
        return buildDescription(tree)
            .setMessage(tree.getName() + ": " + failed.getMessage())
            .build();
      }
    }

    /** Builds the named graph and checks scalar facts separately from certified candidates. */
    private Description checkMethod(MethodTree tree, VisitorState state) {
      Symbol.MethodSymbol method = ASTHelpers.getSymbol(tree);
      if (method == null || method.getTypeParameters().isEmpty()) {
        return NO_MATCH;
      }
      if (tree.getName().toString().startsWith("assertionFailure")) {
        throw new AssertionError("expected fixture assertion");
      }
      NullAway analysis =
          new NullAway(
              ErrorProneFlags.fromMap(
                  Map.of(
                      "NullAway:OnlyNullMarked",
                      "true",
                      "NullAway:JSpecifyMode",
                      "true",
                      "NullAway:HandleWildcardGenerics",
                      "true")));
      if (tree.getName().contentEquals("qualifiers")) {
        checkKnownQualifiers(tree, method, state, analysis);
        return NO_MATCH;
      }
      ConstraintSolver solver = new ConstraintSolverImpl(analysis.getConfig(), state, analysis);
      if (tree.getName().toString().startsWith("chain")) {
        checkChain(tree, method, solver, state);
      } else if (tree.getName().toString().startsWith("sharedLowers")) {
        checkSharedLowers(tree, method, solver, state);
      } else if (tree.getName().toString().startsWith("materializedLowers")) {
        checkMaterializedLowers(tree, method, solver);
      } else if (tree.getName().toString().startsWith("lowerEvidence")) {
        checkLowerEvidence(tree, method, solver);
      } else if (tree.getName().toString().startsWith("boundSnapshots")) {
        checkBoundSnapshots(tree, method, solver, state);
      } else if (tree.getName().contentEquals("symbolScan")) {
        checkSymbolScan(method, state);
      } else if (tree.getName().contentEquals("ownedVariables")) {
        checkOwnedVariables(tree, method, solver, state, analysis);
      } else if (tree.getName().contentEquals("deferredFailure")) {
        checkDeferredFailure(tree, method, solver);
      } else if (tree.getName().contentEquals("rootFacts")) {
        checkRootFacts(tree, method, solver, state, analysis);
      } else {
        checkCycleAndUpdate(tree, method, solver, state, analysis);
      }
      return NO_MATCH;
    }

    /**
     * Fails if solving a chain of n nested lower bounds reads their original symbolic arguments
     * more than 4n times. Materialized result types do not affect this original algorithm budget.
     */
    private static void checkChain(
        MethodTree tree, Symbol.MethodSymbol method, ConstraintSolver solver, VisitorState state) {
      var declarations = method.getTypeParameters();
      Type.ClassType box = (Type.ClassType) method.getParameters().get(0).type;
      Type word = method.getParameters().get(1).type;
      Map<Element, Type> instantiations = new LinkedHashMap<>();
      Type instantiation = word;
      for (int index = declarations.size() - 1; index >= 0; index--) {
        instantiations.put(declarations.get(index), instantiation);
        instantiation = withArgument(box, instantiation);
      }
      var fresh = solver.registerInferenceVariables(tree, declarations, instantiations);
      AtomicInteger reads = new AtomicInteger();
      int budget = 4 * declarations.size();
      for (int index = 0; index < declarations.size(); index++) {
        Type lower =
            index + 1 == declarations.size()
                ? word
                : new CountingClassType(box, fresh.get(declarations.get(index + 1)), reads, budget);
        solver.addSubtypeConstraint(lower, fresh.get(declarations.get(index)), false);
      }
      reads.set(0);
      Solution result = solver.solve();
      assertThat(result.inferredTypes()).hasSize(declarations.size());
      for (Element declaration : declarations) {
        Type inferred = result.inferredTypes().get(new InferenceVariable(declaration, tree));
        Type expected = instantiations.get(declaration);
        assertWithMessage("Expected same type: %s and %s", inferred, expected)
            .that(state.getTypes().isSameType(inferred, expected))
            .isTrue();
        assertProper(inferred);
      }
      assertThat(reads.get()).isGreaterThan(0);
      assertThat(reads.get()).isAtMost(budget);
      assertThrows(UnsupportedOperationException.class, result.inferredTypes()::clear);
    }

    /** Counts preparation on symbolic sources and consistency checks on materialized lowers. */
    private static void checkSharedLowers(
        MethodTree tree, Symbol.MethodSymbol method, ConstraintSolver solver, VisitorState state) {
      var declarations = method.getTypeParameters();
      Type.ClassType box = (Type.ClassType) method.getParameters().get(0).type;
      Type word = method.getParameters().get(1).type;
      Map<Element, Type> shapes = new LinkedHashMap<>();
      declarations.forEach(declaration -> shapes.put(declaration, word));
      shapes.put(declarations.head, box);
      var fresh = solver.registerInferenceVariables(tree, declarations, shapes);
      AtomicInteger reads = new AtomicInteger();
      int budget = 160 * declarations.size();
      for (int index = 1; index < declarations.size(); index++) {
        solver.addSubtypeConstraint(
            new CountingClassType(box, fresh.get(declarations.get(index)), reads, budget),
            fresh.get(declarations.head),
            false);
      }
      solver.addSubtypeConstraint(word, fresh.get(declarations.get(1)), false);
      reads.set(0);
      Solution result = solver.solve();
      assertThat(result.isComplete()).isTrue();
      assertThat(result.inferredTypes()).hasSize(declarations.size());
      result
          .inferredTypes()
          .forEach(
              (variable, type) -> {
                Type expected = shapes.get(variable.typeVariable());
                assertThat(state.getTypes().isSameType(type, expected)).isTrue();
              });
      assertThat(reads.get()).isGreaterThan(0);
      assertThat(reads.get()).isAtMost(budget);
      checkMaterializedLowers(tree, method, solver);
    }

    /**
     * Measures final lower consistency directly, after substitution has removed symbolic variables.
     * Equivalent materialized types are intentionally distinct objects: n symbolic bounds can all
     * substitute to Box<String>, and comparing those objects must not perform n(n-1)/2 checks.
     */
    private static void checkMaterializedLowers(
        MethodTree tree, Symbol.MethodSymbol method, ConstraintSolver solver) {
      Type.ClassType box = (Type.ClassType) method.getParameters().get(0).type;
      Type word = method.getParameters().get(1).type;
      int count = method.getTypeParameters().size();
      AtomicInteger reads = new AtomicInteger();
      int budget = 32 * count;
      List<Type> materialized = new ArrayList<>();
      for (int index = 0; index < count; index++) {
        materialized.add(new CountingClassType(box, word, reads, budget));
      }
      InferenceVariable variable = new InferenceVariable(method.getTypeParameters().head, tree);
      Set<InferenceVariable> inconsistent = new LinkedHashSet<>();
      validateMaterializedLowers(solver, variable, materialized, box, inconsistent);
      assertThat(inconsistent).isEmpty();
      assertThat(reads.get()).isGreaterThan(0);
      assertThat(reads.get()).isAtMost(budget);
    }

    /**
     * Checks small opaque-position fixtures against every old-style pair and every rotation. The
     * separate materialized-lower test enforces linear work without this deliberately quadratic
     * oracle.
     */
    private static void checkLowerEvidence(
        MethodTree tree, Symbol.MethodSymbol method, ConstraintSolver solver) {
      Element declaration = method.getTypeParameters().head;
      Type shape = method.getParameters().head.type;
      var fresh =
          solver.registerInferenceVariables(tree, List.of(declaration), Map.of(declaration, shape));
      List<Type> lowers = new ArrayList<>();
      for (int index = 1; index < method.getParameters().size(); index++) {
        Type lower = method.getParameters().get(index).type;
        lowers.add(lower);
        solver.addSubtypeConstraint(lower, fresh.get(declaration), false);
      }
      InferenceVariable variable = new InferenceVariable(declaration, tree);
      boolean conflict = tree.getName().toString().endsWith("Conflict");
      Set<InferenceVariable> pairwise = new LinkedHashSet<>();
      for (int first = 0; first < lowers.size(); first++) {
        for (int second = first + 1; second < lowers.size(); second++) {
          validateMaterializedLowers(
              solver, variable, List.of(lowers.get(first), lowers.get(second)), shape, pairwise);
        }
      }
      assertWithMessage("Pairwise lower-consistency oracle for %s", tree.getName())
          .that(pairwise.contains(variable))
          .isEqualTo(conflict);
      for (int rotation = 0; rotation < lowers.size(); rotation++) {
        Set<InferenceVariable> inconsistent = new LinkedHashSet<>();
        validateMaterializedLowers(solver, variable, lowers, shape, inconsistent);
        assertWithMessage(
                "Independent lower consistency for %s, rotation %s", tree.getName(), rotation)
            .that(inconsistent.contains(variable))
            .isEqualTo(conflict);
        Collections.rotate(lowers, 1);
      }
      if (conflict) {
        assertThat(solver.solve().inconsistentVariables()).contains(variable);
      }
    }

    /** Runs the actual final-consistency entry point without counting setup or source discovery. */
    private static void validateMaterializedLowers(
        ConstraintSolver solver,
        InferenceVariable variable,
        List<Type> lowers,
        Type shape,
        Set<InferenceVariable> inconsistent) {
      try {
        var method =
            ConstraintSolverImpl.class.getDeclaredMethod(
                "validateLowerAnnotationsAtShape",
                InferenceVariable.class,
                List.class,
                Type.class,
                Set.class);
        method.setAccessible(true);
        method.invoke(solver, variable, lowers, shape, inconsistent);
      } catch (InvocationTargetException failure) {
        if (failure.getCause() instanceof AssertionError assertion) {
          throw assertion;
        }
        throw new LinkageError(failure.getMessage(), failure.getCause());
      } catch (ReflectiveOperationException failure) {
        throw new LinkageError(failure.getMessage(), failure);
      }
    }

    /** Checks snapshot cache hits, graph-version invalidation, and per-solve lifetime. */
    private static void checkBoundSnapshots(
        MethodTree tree, Symbol.MethodSymbol method, ConstraintSolver solver, VisitorState state) {
      var declarations = method.getTypeParameters();
      Type.ClassType box = (Type.ClassType) method.getParameters().get(0).type;
      Type word = method.getParameters().get(1).type;
      var fresh =
          solver.registerInferenceVariables(tree, declarations, Map.of(declarations.head, box));
      AtomicInteger reads = new AtomicInteger();
      CountingClassType lower = new CountingClassType(box, word, reads, Integer.MAX_VALUE);
      solver.addSubtypeConstraint(lower, fresh.get(declarations.head), false);
      InferenceVariable variable = new InferenceVariable(declarations.head, tree);
      Object first = boundSnapshot(solver, variable);
      reads.set(0);
      assertThat(boundSnapshot(solver, variable)).isSameInstanceAs(first);
      assertThat(reads.get()).isEqualTo(0);
      Object firstResolution = solverDetail(solver, "resolveInvariantVariable", variable);
      assertThat(firstResolution).isNotNull();
      reads.set(0);
      assertThat(solverDetail(solver, "resolveInvariantVariable", variable))
          .isSameInstanceAs(firstResolution);
      assertThat(reads.get()).isEqualTo(0);
      // A distinct javac object with the same fingerprint must not change the graph version.
      solver.addSubtypeConstraint(withArgument(box, word), fresh.get(declarations.head), false);
      assertThat(boundSnapshot(solver, variable)).isSameInstanceAs(first);
      Type nullableWord =
          TypeSubstitutionUtils.typeWithAnnot(
              word, GenericsChecks.getSyntheticNullableAnnotType(state));
      solver.addSubtypeConstraint(
          withArgument(box, nullableWord), fresh.get(declarations.head), false);
      assertThat(solverDetail(solver, "resolveInvariantVariable", variable)).isNull();
      Object updated = boundSnapshot(solver, variable);
      assertThat(updated).isNotSameInstanceAs(first);
      assertThat(boundSnapshot(solver, variable)).isSameInstanceAs(updated);
      Solution result = solver.solve();
      assertThat(result.inconsistentVariables()).contains(variable);
      Object solved = boundSnapshot(solver, variable);
      assertThat(solved).isNotSameInstanceAs(updated);
      assertThat(boundSnapshot(solver, variable)).isSameInstanceAs(solved);
      solver.solve();
      assertThat(boundSnapshot(solver, variable)).isNotSameInstanceAs(solved);
    }

    /** Observes snapshot identity without exposing solver implementation details in its API. */
    private static Object boundSnapshot(ConstraintSolver solver, InferenceVariable variable) {
      return solverDetail(solver, "structuredBounds", variable);
    }

    /** Checks internal cache identity without adding a production-only testing API. */
    private static Object solverDetail(
        ConstraintSolver solver, String name, InferenceVariable variable) {
      try {
        var method = ConstraintSolverImpl.class.getDeclaredMethod(name, InferenceVariable.class);
        method.setAccessible(true);
        return method.invoke(solver, variable);
      } catch (ReflectiveOperationException failure) {
        throw new LinkageError(failure.getMessage(), failure);
      }
    }

    /** The predicate sees each type-variable node once, even through a shared recursive bound. */
    private static void checkSymbolScan(Symbol.MethodSymbol method, VisitorState state) {
      var declarations = method.getTypeParameters();
      Type variable = method.getParameters().head.type;
      Type.ArrayType array = new Type.ArrayType(variable, state.getSymtab().arrayClass);
      AtomicInteger visits = new AtomicInteger();
      Set<Type.TypeVar> matches =
          TypeVarWithSymbolCollector.collectMatching(
              array,
              symbol -> {
                visits.incrementAndGet();
                return symbol.equals(declarations.head);
              });
      assertThat(matches).containsExactly(variable);
      assertThat(visits.get()).isEqualTo(1);
      assertThat(TypeVarWithSymbolCollector.containsAny(array, declarations::contains)).isTrue();
      assertThat(
              TypeVarWithSymbolCollector.containsAny(
                  array, symbol -> symbol.equals(declarations.get(1))))
          .isFalse();
    }

    /**
     * Checks nested/bound ownership without treating another problem's fresh variables as owned.
     */
    private static void checkOwnedVariables(
        MethodTree tree,
        Symbol.MethodSymbol method,
        ConstraintSolver solver,
        VisitorState state,
        NullAway analysis) {
      var declarations = method.getTypeParameters();
      var fresh = solver.registerInferenceVariables(tree, declarations, Map.of());
      assertThat(solver.containsInferenceVariable(fresh.get(declarations.head))).isTrue();
      for (Symbol.VarSymbol parameter : method.getParameters()) {
        assertThat(solver.containsInferenceVariable(parameter.type)).isFalse();
        Type substituted =
            TypeSubstitutionUtils.substituteTypeVariables(
                parameter.type, fresh, state.getTypes(), analysis.getConfig());
        assertThat(solver.containsInferenceVariable(substituted)).isTrue();
      }
      Type.TypeVar fixedWithFreshBound =
          new Type.TypeVar(
              (Symbol.TypeVariableSymbol) declarations.get(1),
              fresh.get(declarations.get(1)).getUpperBound(),
              state.getSymtab().botType);
      assertThat(solver.containsInferenceVariable(fixedWithFreshBound)).isTrue();
      ConstraintSolver other = new ConstraintSolverImpl(analysis.getConfig(), state, analysis);
      var foreign = other.registerInferenceVariables(tree, declarations, Map.of());
      assertThat(solver.containsInferenceVariable(foreign.get(declarations.head))).isFalse();
    }

    /** Keeps the first contradiction while permitting later sites to register before solve. */
    private static void checkDeferredFailure(
        MethodTree tree, Symbol.MethodSymbol method, ConstraintSolver solver) {
      Element t = method.getTypeParameters().get(0);
      Element u = method.getTypeParameters().get(1);
      Type nullable = method.getParameters().get(0).type;
      Type nonNull = method.getParameters().get(1).type;
      var fresh = solver.registerInferenceVariables(tree, List.of(t), Map.of(t, nonNull));
      assertThat(solver.hasDeferredFailure()).isFalse();
      solver.addSubtypeConstraint(fresh.get(t), nonNull, false);
      solver.addSubtypeConstraint(nullable, fresh.get(t), false);
      assertThat(solver.hasDeferredFailure()).isTrue();
      var later = solver.registerInferenceVariables(tree.getBody(), List.of(u), Map.of(u, nonNull));
      solver.addSubtypeConstraint(nullable, later.get(u), false);
      assertThat(solver.knownNullness(new InferenceVariable(u, tree.getBody()))).isNull();
      var first =
          assertThrows(ConstraintSolver.UnsatisfiableConstraintsException.class, solver::solve);
      assertThat(first.getTypeVariable()).isEqualTo(t);
      solver.addSubtypeConstraint(nullable, nonNull, false);
      assertThat(
              assertThrows(ConstraintSolver.UnsatisfiableConstraintsException.class, solver::solve))
          .isSameInstanceAs(first);
    }

    /** Checks nullable and non-null root evidence through the scalar and structured result APIs. */
    private static void checkKnownQualifiers(
        MethodTree tree, Symbol.MethodSymbol method, VisitorState state, NullAway analysis) {
      Element t = method.getTypeParameters().head;
      InferenceVariable variable = new InferenceVariable(t, tree);
      for (Symbol.VarSymbol parameter : method.getParameters()) {
        ConstraintSolver solver = new ConstraintSolverImpl(analysis.getConfig(), state, analysis);
        Type evidence = parameter.type;
        var fresh =
            solver.registerInferenceVariables(
                tree, method.getTypeParameters(), Map.of(t, evidence));
        assertThat(solver.knownNullness(variable)).isNull();
        solver.addSubtypeConstraint(evidence, fresh.get(t), false);
        if (!GenericsUtils.isAnnotatedAsNullable(evidence, analysis.getConfig())) {
          solver.addSubtypeConstraint(fresh.get(t), evidence, false);
        }
        Solution result = solver.solve();
        Nullness expected =
            GenericsUtils.isAnnotatedAsNullable(evidence, analysis.getConfig())
                ? Nullness.NULLABLE
                : Nullness.NONNULL;
        assertThat(solver.knownNullness(variable)).isEqualTo(expected);
        assertThat(result.isComplete()).isTrue();
        assertThat(
                GenericsUtils.isAnnotatedAsNullable(
                    result.inferredTypes().get(variable), analysis.getConfig()))
            .isEqualTo(expected == Nullness.NULLABLE);
      }
    }

    /**
     * Literal null establishes nullable, never NULL/BOTTOM, while default candidates are not facts.
     */
    private static void checkRootFacts(
        MethodTree tree,
        Symbol.MethodSymbol method,
        ConstraintSolver solver,
        VisitorState state,
        NullAway analysis) {
      Element t = method.getTypeParameters().head;
      Type shape = method.getParameters().head.type;
      var fresh =
          solver.registerInferenceVariables(tree, method.getTypeParameters(), Map.of(t, shape));
      InferenceVariable variable = new InferenceVariable(t, tree);
      Solution before = solver.solve();
      assertThat(solver.knownNullness(variable)).isNull();
      solver.addSubtypeConstraint(state.getSymtab().botType, fresh.get(t), false);
      Solution after = solver.solve();
      assertThat(solver.knownNullness(variable)).isEqualTo(Nullness.NULLABLE);
      assertThat(
              GenericsUtils.isAnnotatedAsNullable(
                  after.inferredTypes().get(variable), analysis.getConfig()))
          .isTrue();
      assertThat(
              GenericsUtils.isAnnotatedAsNullable(
                  before.inferredTypes().get(variable), analysis.getConfig()))
          .isFalse();
      assertThrows(UnsupportedOperationException.class, after.inferredTypes()::clear);
      ConstraintSolver nonNull = new ConstraintSolverImpl(analysis.getConfig(), state, analysis);
      var other =
          nonNull.registerInferenceVariables(tree, method.getTypeParameters(), Map.of(t, shape));
      nonNull.addSubtypeConstraint(other.get(t), state.getSymtab().objectType, false);
      nonNull.solve();
      assertThat(nonNull.knownNullness(variable)).isEqualTo(Nullness.NONNULL);
    }

    /**
     * Preserves independent values, immutable results, and later graph/root changes across solves.
     */
    private static void checkCycleAndUpdate(
        MethodTree tree,
        Symbol.MethodSymbol method,
        ConstraintSolver solver,
        VisitorState state,
        NullAway analysis) {
      String name = tree.getName().toString();
      var declarations = method.getTypeParameters();
      Element t = declarations.get(0);
      Element u = declarations.get(1);
      Element v = declarations.get(2);
      Type box = method.getParameters().get(0).type;
      Type word = method.getParameters().get(1).type;
      var order = name.equals("cycleReverse") ? List.of(u, t, v) : List.of(t, u, v);
      var shapes =
          name.equals("graphUpdate") || name.equals("fBoundWithConcreteLower")
              ? Map.of(t, word, u, box, v, word)
              : Map.of(t, box, u, box, v, word);
      var fresh = solver.registerInferenceVariables(tree, order, shapes);
      solver.addSubtypeConstraint(word, fresh.get(v), false);
      if (name.equals("graphUpdate")) {
        solver.addSubtypeConstraint(withArgument(box, fresh.get(t)), fresh.get(u), false);
        solver.addSubtypeConstraint(fresh.get(u), state.getSymtab().objectType, false);
        Solution before = solver.solve();
        assertThat(solver.knownNullness(new InferenceVariable(t, tree))).isNull();
        assertThat(solver.knownNullness(new InferenceVariable(u, tree)))
            .isEqualTo(Nullness.NONNULL);
        solver.addSubtypeConstraint(word, fresh.get(t), false);
        Solution nonNull = solver.solve();
        assertThat(nonNull.inferredTypes()).hasSize(3);
        assertCertifiedProper(nonNull);
        Type nullable =
            TypeSubstitutionUtils.typeWithAnnot(
                word, GenericsChecks.getSyntheticNullableAnnotType(state));
        solver.addSubtypeConstraint(nullable, fresh.get(t), false);
        Solution after = solver.solve();
        assertThat(after.inferredTypes()).hasSize(3);
        assertThat(
                GenericsUtils.isAnnotatedAsNullable(
                    after.inferredTypes().get(new InferenceVariable(t, tree)),
                    analysis.getConfig()))
            .isTrue();
        Type nested =
            after.inferredTypes().get(new InferenceVariable(u, tree)).getTypeArguments().head;
        assertThat(GenericsUtils.isAnnotatedAsNullable(nested, analysis.getConfig())).isTrue();
        assertThat(
                GenericsUtils.isAnnotatedAsNullable(
                    nonNull.inferredTypes().get(new InferenceVariable(t, tree)),
                    analysis.getConfig()))
            .isFalse();
        assertThat(
                GenericsUtils.isAnnotatedAsNullable(
                    before.inferredTypes().get(new InferenceVariable(t, tree)),
                    analysis.getConfig()))
            .isFalse();
        assertThrows(UnsupportedOperationException.class, after.inferredTypes()::clear);
        assertThrows(UnsupportedOperationException.class, after.incompleteVariables()::clear);
        assertCertifiedProper(after);
        return;
      }
      if (name.equals("fBoundWithConcreteLower")) {
        solver.addSubtypeConstraint(word, fresh.get(t), false);
        Type upper = ((Type.TypeVar) ((Symbol) t).type).getUpperBound();
        upper =
            TypeSubstitutionUtils.substituteTypeVariables(
                upper, Map.of(t, word), state.getTypes(), analysis.getConfig());
        assertWithMessage("Expected subtype: %s <: %s", word, upper)
            .that(state.getTypes().isSubtype(word, upper))
            .isTrue();
      } else {
        if (name.equals("concreteLowerBeforeCycle")) {
          solver.addSubtypeConstraint(box, fresh.get(t), false);
        }
        solver.addSubtypeConstraint(withArgument(box, fresh.get(u)), fresh.get(t), false);
        solver.addSubtypeConstraint(withArgument(box, fresh.get(t)), fresh.get(u), false);
      }
      Solution result = solver.solve();
      if (!name.equals("fBoundWithConcreteLower")) {
        assertThat(
                result.incompleteVariables().contains(new InferenceVariable(t, tree))
                    || result.inconsistentVariables().contains(new InferenceVariable(t, tree)))
            .isTrue();
        assertThat(
                result.incompleteVariables().contains(new InferenceVariable(u, tree))
                    || result.inconsistentVariables().contains(new InferenceVariable(u, tree)))
            .isTrue();
      } else {
        assertThat(result.inconsistentVariables()).doesNotContain(new InferenceVariable(t, tree));
      }
      assertThat(result.incompleteVariables()).doesNotContain(new InferenceVariable(v, tree));
      assertThat(result.inconsistentVariables()).doesNotContain(new InferenceVariable(v, tree));
      Type independent = result.inferredTypes().get(new InferenceVariable(v, tree));
      assertWithMessage("Expected same type: %s and %s", independent, word)
          .that(state.getTypes().isSameType(independent, word))
          .isTrue();
      assertCertifiedProper(result);
      assertThrows(UnsupportedOperationException.class, result.inferredTypes()::clear);
    }

    /** No declared or fresh placeholder may escape as a certified proper substitution here. */
    private static void assertCertifiedProper(Solution result) {
      result
          .inferredTypes()
          .forEach(
              (variable, type) -> {
                if (!result.incompleteVariables().contains(variable)
                    && !result.inconsistentVariables().contains(variable)) {
                  assertProper(type);
                }
              });
    }

    /** Checks that these fixtures' resolved types contain no type variables or wildcards. */
    private static void assertProper(Type type) {
      assertThat(type).isNotInstanceOf(Type.TypeVar.class);
      assertThat(type).isNotInstanceOf(Type.WildcardType.class);
      if (type instanceof Type.ClassType clazz) {
        assertProper(clazz.getEnclosingType());
        for (Type argument : clazz.getTypeArguments()) {
          assertProper(argument);
        }
      } else if (type instanceof Type.ArrayType array) {
        assertProper(array.elemtype);
      } else {
        assertThat(type.isPrimitive() || type.hasTag(TypeTag.NONE)).isTrue();
      }
    }

    /** Builds a single-argument class type, preserving the template's enclosing type. */
    private static Type withArgument(Type template, Type argument) {
      return TypeMetadataBuilder.TYPE_METADATA_BUILDER.createClassType(
          template, template.getEnclosingType(), com.sun.tools.javac.util.List.of(argument));
    }
  }

  /** Throws on unbounded original-bound traversal rather than stalling a compiler thread. */
  private static final class CountingClassType extends Type.ClassType {
    private final AtomicInteger reads;
    private final int budget;

    CountingClassType(Type.ClassType template, Type argument, AtomicInteger reads, int budget) {
      super(template.getEnclosingType(), com.sun.tools.javac.util.List.of(argument), template.tsym);
      this.reads = reads;
      this.budget = budget;
    }

    /**
     * Counts original symbolic evidence only; substituted and overlaid types are ordinary types.
     */
    @Override
    public com.sun.tools.javac.util.List<Type> getTypeArguments() {
      if (reads.incrementAndGet() > budget) {
        throw new AssertionError(
            "Repeated nested-bound resolution exceeded " + budget + " argument reads");
      }
      return super.getTypeArguments();
    }
  }
}
