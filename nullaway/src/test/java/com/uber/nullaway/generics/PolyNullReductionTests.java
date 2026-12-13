package com.uber.nullaway.generics;

import static com.google.common.truth.Truth.assertWithMessage;
import static com.google.errorprone.BugPattern.SeverityLevel.SUGGESTION;
import static com.google.errorprone.matchers.Description.NO_MATCH;

import com.google.common.collect.ImmutableList;
import com.google.common.collect.ImmutableSet;
import com.google.errorprone.BugPattern;
import com.google.errorprone.CompilationTestHelper;
import com.google.errorprone.ErrorProneFlags;
import com.google.errorprone.VisitorState;
import com.google.errorprone.bugpatterns.BugChecker;
import com.google.errorprone.matchers.Description;
import com.google.errorprone.util.ASTHelpers;
import com.sun.source.tree.ExpressionStatementTree;
import com.sun.source.tree.MethodInvocationTree;
import com.sun.source.tree.MethodTree;
import com.sun.tools.javac.code.Symbol;
import com.sun.tools.javac.code.Type;
import com.uber.nullaway.LibraryModels.PolyNullLocation;
import com.uber.nullaway.NullAway;
import com.uber.nullaway.Nullness;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import javax.lang.model.element.Element;
import org.junit.Test;

/** Exercises shared structural reduction independently of nominal PolyNull projections. */
public class PolyNullReductionTests {

  @Test
  public void sharedReductionEstablishesPolyNullQualifierFacts() {
    CompilationTestHelper.newInstance(QualifierEvidenceChecker.class, getClass())
        .addSourceLines(
            "Test.java",
            """
            import java.util.List;
            import org.jspecify.annotations.Nullable;
            class Test {
              static Object carrier(Object value) { return value; }
              static class Outer<A> { class Inner {} }
              static <Q extends @Nullable Object> void extendsNullable(
                  List<? extends @Nullable String> lower, List<? extends Q> upper) { carrier(null); }
              static <Q extends @Nullable Object> void extendsNonNull(
                  List<? extends Q> lower, List<? extends String> upper) { carrier(null); }
              static <Q extends @Nullable Object> void extendsConcreteNullable(
                  List<@Nullable String> lower, List<? extends Q> upper) { carrier(null); }
              static <Q extends @Nullable Object> void superNullable(
                  List<? super Q> lower, List<? super @Nullable String> upper) { carrier(null); }
              static <Q extends @Nullable Object> void superNonNull(
                  List<? super String> lower, List<? super Q> upper) { carrier(null); }
              static <Q extends @Nullable Object> void superConcreteNonNull(
                  List<String> lower, List<? super Q> upper) { carrier(null); }
              static <Q extends @Nullable Object> void wrapperOwnQualifierNullable(
                  List<? extends @Nullable String> lower, List<? extends Q> upper) { carrier(null); }
              static <Q extends @Nullable Object> void arrayLocalNullable(
                  @Nullable String @Nullable [] lower, Q[] upper) { carrier(null); }
              static <Q extends @Nullable Object> void arrayLocalNonNull(
                  Q @Nullable [] lower, String[] upper) { carrier(null); }
              static <Q extends @Nullable Object> void localRootIgnored(
                  @Nullable String lower, Q upper) { carrier(null); }
              static <Q extends @Nullable Object> void enclosingNullable(
                  Outer<@Nullable String>.Inner lower, Outer<Q>.Inner upper) { carrier(null); }
              static <Q extends @Nullable Object> void enclosingNonNull(
                  Outer<String>.Inner lower, Outer<Q>.Inner upper) { carrier(null); }
              static <Q extends @Nullable Object, F extends List<@Nullable String>> void fixedBoundNullable(
                  F lower, List<? extends Q> upper) { carrier(null); }
              static <Q extends @Nullable Object, F extends List<@Nullable String>> void externalBoundNullable(
                  F lower, List<? extends Q> upper) { carrier(null); }
              static <Q extends @Nullable Object, F extends List<String>> void externalBoundNonNull(
                  F lower, List<Q> upper) { carrier(null); }
            }
            """)
        .doTest();
  }

  @Test
  public void callbackConsumesOnlyReducedLeavesAndCanDeclineThem() {
    CompilationTestHelper.newInstance(CallbackContractChecker.class, getClass())
        .addSourceLines(
            "Test.java",
            """
            import java.util.List;
            import org.jspecify.annotations.Nullable;
            class Test {
              static class Outer<A> { class Inner {} }
              static <T extends @Nullable Object> void callbackExtends(
                  List<? extends @Nullable String> lower, List<? extends T> upper) {}
              static <T extends @Nullable Object> void callbackSuper(
                  List<? super T> lower, List<? super @Nullable String> upper) {}
              static <T extends @Nullable Object> void callbackArrayLocal(
                  @Nullable String @Nullable [] lower, T[] upper) {}
              static <T extends @Nullable Object> void callbackEnclosing(
                  Outer<@Nullable String>.Inner lower, Outer<T>.Inner upper) {}
              static <T extends @Nullable Object> void consumingLeaf(
                  @Nullable Integer lower, T upper) {}
              static <T extends @Nullable Object> void decliningLeaf(
                  @Nullable String lower, T upper) {}
              static <T extends @Nullable Object> void wrapperComposesHandlers(
                  List<? extends @Nullable String> lower, List<? extends T> upper) {}
            }
            """)
        .doTest();
  }

  @Test
  public void assertionDiagnosticsAllowLaterCasesToRun() {
    CompilationTestHelper.newInstance(CallbackContractChecker.class, getClass())
        .addSourceLines(
            "Test.java",
            """
            import org.jspecify.annotations.Nullable;
            class Test {
              // BUG: Diagnostic contains: assertionFirst: expected a reduced variable leaf
              static <T extends @Nullable Object> void assertionFirst(String lower, Integer upper) {}
              static <T extends @Nullable Object> void decliningLeaf(@Nullable String lower, T upper) {}
              // BUG: Diagnostic contains: assertionSecond: expected a reduced variable leaf
              static <T extends @Nullable Object> void assertionSecond(Integer lower, String upper) {}
            }
            """)
        .doTest();
  }

  /** Checks established facts, rather than default annotations on javac's attributed types. */
  @BugPattern(summary = "Checks shared PolyNull qualifier reduction", severity = SUGGESTION)
  public static final class QualifierEvidenceChecker extends BugChecker
      implements BugChecker.MethodTreeMatcher {

    /** Keeps an assertion in one fixture from hiding failures in subsequent methods. */
    @Override
    public Description matchMethod(MethodTree tree, VisitorState state) {
      try {
        checkMethod(tree, state);
        return NO_MATCH;
      } catch (AssertionError failed) {
        return buildDescription(tree)
            .setMessage(tree.getName() + ": " + failed.getMessage())
            .build();
      }
    }

    /** Replaces the fixture's Q with a freshly registered qualifier carrier. */
    @SuppressWarnings("MemoizeConstantVisitorStateLookups") // Per-compilation test fixture.
    private void checkMethod(MethodTree tree, VisitorState state) {
      Symbol.MethodSymbol method = ASTHelpers.getSymbol(tree);
      if (method == null || method.getTypeParameters().isEmpty()) {
        return;
      }
      String scenario = tree.getName().toString();
      NullAway analysis = analysis();
      ConstraintSolver solver = wrappedSolver(analysis, state);
      MethodInvocationTree invocation =
          (MethodInvocationTree)
              ((ExpressionStatementTree) tree.getBody().getStatements().get(0)).getExpression();
      Symbol.MethodSymbol carrier = ASTHelpers.getSymbol(invocation);
      var context =
          PolyNullInference.createContext(
              carrier,
              invocation,
              carrier.type.asMethodType(),
              ImmutableSet.of(
                  new PolyNullLocation(new PolyNullLocation.Return(), ImmutableList.of())),
              GenericsChecks.getSyntheticNullableAnnotType(state),
              state);
      Type.TypeVar poly = context.inferenceVariable();
      Element p = poly.asElement();
      Type.TypeVar fresh =
          solver
              .registerInferenceVariables(
                  invocation,
                  java.util.List.of(p),
                  Map.of(p, poly.getUpperBound()),
                  Set.of(p),
                  Map.of())
              .get(p);
      Map<Element, Type.TypeVar> substitutions = new LinkedHashMap<>();
      substitutions.put(method.getTypeParameters().head, fresh);
      if (scenario.startsWith("externalBound")) {
        Element f = method.getTypeParameters().get(1);
        Type bound = ((Type.TypeVar) f.asType()).getUpperBound();
        ConstraintSolver external = new ConstraintSolverImpl(analysis.getConfig(), state, analysis);
        substitutions.put(
            f,
            external
                .registerInferenceVariables(
                    tree, java.util.List.of(f), Map.of(f, bound), Set.of(f), Map.of(f, bound))
                .get(f));
      }
      Type lower = substitute(method.getParameters().get(0).type, substitutions, state, analysis);
      Type upper = substitute(method.getParameters().get(1).type, substitutions, state, analysis);
      var key = new ConstraintSolver.InferenceVariable(p, invocation);
      assertWithMessage("%s: qualifier must start unknown for %s <: %s", scenario, lower, upper)
          .that(solver.knownNullness(key))
          .isNull();
      boolean local = scenario.startsWith("arrayLocal") || scenario.equals("localRootIgnored");
      if (scenario.equals("wrapperOwnQualifierNullable")) {
        solver.addSubtypeConstraint(
            lower,
            upper,
            local,
            (subtype, supertype, localRoot) -> {
              throw new AssertionError(
                  "Own PolyNull handler must consume " + subtype + " <: " + supertype);
            });
      } else {
        solver.addSubtypeConstraint(lower, upper, local);
      }
      ConstraintSolver.Solution solution = solver.solve();
      Nullness expected =
          scenario.equals("localRootIgnored")
              ? null
              : scenario.endsWith("NonNull") ? Nullness.NONNULL : Nullness.NULLABLE;
      String evidence =
          scenario + ": " + lower + " <: " + upper + "; inferred=" + solution.inferredTypes();
      assertWithMessage(evidence).that(solver.knownNullness(key)).isEqualTo(expected);
      assertWithMessage(evidence).that(solution.isComplete()).isTrue();
      assertWithMessage(evidence).that(solution.inconsistentVariables()).isEmpty();
      Type inferred = solution.inferredTypes().get(key);
      assertWithMessage(evidence).that(inferred).isNotNull();
      if (expected != null) {
        assertWithMessage(evidence)
            .that(GenericsUtils.isAnnotatedAsNullable(inferred, analysis.getConfig()))
            .isEqualTo(expected == Nullness.NULLABLE);
      }
    }
  }

  /** Checks the public callback boundary directly, including the PolyNull wrapper's forwarding. */
  @BugPattern(summary = "Checks subtype qualifier callback contract", severity = SUGGESTION)
  public static final class CallbackContractChecker extends BugChecker
      implements BugChecker.MethodTreeMatcher {

    /** Reports all failing fixture methods in a compilation, including the reduced type pair. */
    @Override
    public Description matchMethod(MethodTree tree, VisitorState state) {
      try {
        checkMethod(tree, state);
        return NO_MATCH;
      } catch (AssertionError failed) {
        return buildDescription(tree)
            .setMessage(tree.getName() + ": " + failed.getMessage())
            .build();
      }
    }

    /** Consumes or declines leaves after the main visitor performs structural decomposition. */
    private void checkMethod(MethodTree tree, VisitorState state) {
      Symbol.MethodSymbol method = ASTHelpers.getSymbol(tree);
      if (method == null || method.getTypeParameters().isEmpty()) {
        return;
      }
      String scenario = tree.getName().toString();
      NullAway analysis = analysis();
      ConstraintSolver solver =
          scenario.equals("wrapperComposesHandlers")
              ? wrappedSolver(analysis, state)
              : new ConstraintSolverImpl(analysis.getConfig(), state, analysis);
      Element t = method.getTypeParameters().head;
      Type.TypeVar fresh =
          solver
              .registerInferenceVariables(
                  tree,
                  java.util.List.of(t),
                  Map.of(t, ((Type.TypeVar) t.asType()).getUpperBound()),
                  Set.of(t),
                  Map.of(t, state.getSymtab().stringType))
              .get(t);
      Map<Element, Type.TypeVar> substitutions = Map.of(t, fresh);
      Type lower = substitute(method.getParameters().get(0).type, substitutions, state, analysis);
      Type upper = substitute(method.getParameters().get(1).type, substitutions, state, analysis);
      if (scenario.startsWith("assertion")) {
        assertWithMessage("expected a reduced variable leaf, got %s <: %s", lower, upper)
            .that(lower instanceof Type.TypeVar || upper instanceof Type.TypeVar)
            .isTrue();
        return;
      }
      var key = new ConstraintSolver.InferenceVariable(t, tree);
      int[] calls = {0};
      boolean decline = scenario.equals("decliningLeaf");
      ConstraintSolver.QualifierConstraintHandler handler =
          (subtype, supertype, local) -> {
            calls[0]++;
            String pair = scenario + ": callback " + subtype + " <: " + supertype;
            boolean lowerVariable =
                subtype instanceof Type.TypeVar && subtype.asElement().equals(fresh.asElement());
            boolean upperVariable =
                supertype instanceof Type.TypeVar
                    && supertype.asElement().equals(fresh.asElement());
            assertWithMessage(pair).that(lowerVariable || upperVariable).isTrue();
            Type fixed = lowerVariable ? supertype : subtype;
            assertWithMessage(pair)
                .that(
                    state
                        .getTypes()
                        .isSameType(
                            fixed,
                            scenario.equals("consumingLeaf")
                                ? state.getTypes().boxedClass(state.getSymtab().intType).type
                                : state.getSymtab().stringType))
                .isTrue();
            assertWithMessage(pair).that(local).isFalse();
            if (!scenario.equals("callbackEnclosing")) {
              assertWithMessage(pair).that(upperVariable).isTrue();
            }
            return !decline;
          };
      solver.addSubtypeConstraint(lower, upper, scenario.equals("callbackArrayLocal"), handler);
      assertWithMessage("%s: reduction of %s <: %s", scenario, lower, upper)
          .that(calls[0])
          .isEqualTo(scenario.equals("callbackEnclosing") ? 2 : 1);
      assertWithMessage("%s: consumed leaf must not establish nominal nullness", scenario)
          .that(solver.knownNullness(key))
          .isEqualTo(decline ? Nullness.NULLABLE : null);
      if (!decline) {
        // This contradicts every nullable input if the consumed leaf reached nominal processing.
        solver.addSubtypeConstraint(fresh, state.getSymtab().stringType, false);
      }
      ConstraintSolver.Solution solution = solver.solve();
      String result = scenario + ": " + lower + " <: " + upper + "; " + solution;
      assertWithMessage(result).that(solution.isComplete()).isTrue();
      assertWithMessage(result)
          .that(solver.knownNullness(key))
          .isEqualTo(decline ? Nullness.NULLABLE : Nullness.NONNULL);
      Type inferred = solution.inferredTypes().get(key);
      assertWithMessage(result).that(inferred).isNotNull();
      assertWithMessage(result)
          .that(state.getTypes().isSameType(inferred, state.getSymtab().stringType))
          .isTrue();
      assertWithMessage(result)
          .that(GenericsUtils.isAnnotatedAsNullable(inferred, analysis.getConfig()))
          .isEqualTo(decline);
    }
  }

  /** Creates the same wildcard-enabled configuration as the projection fixtures. */
  private static NullAway analysis() {
    return new NullAway(
        ErrorProneFlags.fromMap(
            Map.of(
                "NullAway:OnlyNullMarked", "true",
                "NullAway:JSpecifyMode", "true",
                "NullAway:HandleWildcardGenerics", "true")));
  }

  /** Wraps the nominal solver without sharing any per-fixture state. */
  private static ConstraintSolver wrappedSolver(NullAway analysis, VisitorState state) {
    return new PolyNullInference.Solver(
        new ConstraintSolverImpl(analysis.getConfig(), state, analysis),
        state,
        analysis.getConfig(),
        analysis.getHandler());
  }

  /** Substitutes fresh symbols while preserving the compiler-attributed structural fixture. */
  private static Type substitute(
      Type type, Map<Element, Type.TypeVar> substitutions, VisitorState state, NullAway analysis) {
    return TypeSubstitutionUtils.substituteTypeVariables(
        type, substitutions, state.getTypes(), analysis.getConfig());
  }
}
