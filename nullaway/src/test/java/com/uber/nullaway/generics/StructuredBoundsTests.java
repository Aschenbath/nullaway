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
import com.sun.tools.javac.code.BoundKind;
import com.sun.tools.javac.code.Symbol;
import com.sun.tools.javac.code.Type;
import com.uber.nullaway.NullAway;
import com.uber.nullaway.generics.ConstraintSolver.InferenceVariable;
import java.lang.reflect.InvocationTargetException;
import java.util.IdentityHashMap;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;
import javax.lang.model.element.Element;
import org.junit.Test;

/** Checks typed candidates and independent certification using compiler-attributed types. */
public class StructuredBoundsTests {

  @Test
  public void typedSubstitutionsAndCertification() {
    CompilationTestHelper.newInstance(BoundsChecker.class, getClass())
        .addSourceLines(
            "Test.java",
            """
            import java.util.List;
            import java.util.ArrayList;
            import java.io.Serializable;
            import java.lang.annotation.ElementType;
            import java.lang.annotation.Target;
            import org.jspecify.annotations.NonNull;
            import org.jspecify.annotations.Nullable;
            class Test {
              @Target(ElementType.TYPE_USE) @interface Marker {}
              static class Outer<V extends @Nullable Object> { class Inner {} }
              static class Strings extends ArrayList<@Nullable String> {}
              static <T extends @Nullable Object, U extends @Nullable Object>
                  void annotatedLower(List<@Nullable String> evidence) {}
              static <T extends @Nullable Object, U extends @Nullable Object>
                  void upperOnly(List<@Nullable String> evidence) {}
              static <T extends @Nullable Object, U extends @Nullable Object>
                  void variableEdges(List<@Nullable String> evidence) {}
              static <T extends @Nullable Object, U extends @Nullable Object>
                  void missingShape(List<@Nullable String> evidence) {}
              static <T extends @Nullable Object, U extends @Nullable Object>
                  void noEvidence(List<@Nullable String> evidence) {}
              static <T extends @Nullable Object, U extends @Nullable Object>
                  void wildcardShape(List<?> evidence) {}
              static <T extends @Nullable Object, U extends @Nullable Object>
                  void capturedShape(List<?> evidence) {}
              static <T extends @Nullable Object, U extends @Nullable Object>
                  void conflictingInvariantBounds(List<@Nullable String> evidence) {}
              static <T extends @Nullable Object, U extends @Nullable Object>
                  void incorporatesNestedVariable(List<@Nullable String> evidence) {}
              static <T extends @Nullable Object, U extends @Nullable Object>
                  void nestedDependency(List<@Nullable String> evidence) {}
              static <T extends @Nullable Object, U extends @Nullable Object>
                  void structuredCycle(List<String> evidence) {}
              static <T extends @Nullable Object, U extends @Nullable Object>
                  void conflictingUpper(List<@Nullable String> evidence, List<String> upper) {}
              static <T extends List<String>, U extends @Nullable Object>
                  void declarationBoundMismatch(List<@Nullable String> evidence) {}
              static <T extends @Nullable Object, U extends @Nullable Object>
                  void incompatibleArrayUpper(@Nullable String[] evidence, String[] upper) {}
              static <T extends @Nullable Object, U extends @Nullable Object>
                  void compatibleArrayUpper(String[] evidence, @Nullable String[] upper) {}
              static <T extends @Nullable Object, U extends @Nullable Object>
                  void upperArrayMeet(@Nullable String[] evidence, String[] upper) {}
              static <T extends @Nullable Object, U extends @Nullable Object>
                  void invariantArrays(List<String[]> evidence, List<@Nullable String[]> other) {}
              static <T extends @Nullable Object, U extends @Nullable Object>
                  void enclosingMismatch(Outer<@Nullable String>.Inner evidence, Outer<String>.Inner upper) {}
              static <T extends @Nullable Object, U extends @Nullable Object>
                  void unresolvedArray(String[] evidence) {}
              static <T extends @Nullable Object, U extends @Nullable Object>
                  void unresolvedEnclosing(Outer<String>.Inner evidence) {}
              static <T extends @Nullable Object, U extends @Nullable Object>
                  void upperArrayMeetReversed(String[] evidence, @Nullable String[] upper) {}
              static <T extends @Nullable Object, U extends @Nullable Object>
                  void upperArrayBothNullable(@Nullable String[] evidence, @Nullable String[] upper) {}
              static <T extends @Nullable Object, U extends @Nullable Object>
                  void annotatedMetadata(@NonNull @Marker List<@Nullable String> evidence) {}
              static <T extends @Nullable Object, U extends @Nullable Object>
                  void nominalProjection(Strings evidence, List<@Nullable String> upper) {}
              static <T extends @Nullable Object, U extends @Nullable Object>
                  void conflictingNominalBounds(Strings evidence, List<String> upper) {}
              static <T extends @Nullable Object, U extends @Nullable Object>
                  void structuredCycleWithoutShape(List<String> evidence) {}
              static <T extends @Nullable Object,
                  U extends @Marker List<@Nullable String> & @Marker Serializable>
                  void intersectionMetadata(U evidence) {}
              static <T extends @Nullable Object, U extends @Nullable Object>
                  void primitiveArray(int[] evidence) {}
              static <T extends @Nullable Object, U extends @Nullable Object>
                  void primitiveMatrix(int[][] evidence) {}
              static <T extends @Nullable Object, U extends @Nullable Object>
                  void invariantNominal(List<ArrayList<String>> evidence, List<List<String>> upper) {}
              static <T extends @Nullable Object, U extends @Nullable Object>
                  void invalidArrayClassUpper(String[] evidence, String upper) {}
              static <T extends @Nullable Object, U extends @Nullable Object>
                  void invalidClassArrayUpper(String evidence, String[] upper) {}
              static <T extends @Nullable Object, U extends @Nullable Object>
                  void invalidPrimitiveArrayUpper(long[] evidence, int[] upper) {}
              static <T extends @Nullable Object, U extends @Nullable Object>
                  void projectionArrayComponent(String[] evidence, Integer[] shape) {}
              static <T extends @Nullable Object, U extends @Nullable Object>
                  void projectionArrayComponentReversed(Integer[] evidence, String[] shape) {}
              static <T extends @Nullable Object, U extends @Nullable Object>
                  void projectionArgument(List<String> evidence, List<Integer> shape) {}
              static <T extends @Nullable Object, U extends @Nullable Object>
                  void projectionArgumentReversed(List<Integer> evidence, List<String> shape) {}
              static <T extends @Nullable Object, U extends @Nullable Object>
                  void projectionEnclosing(Outer<String>.Inner evidence, Outer<Integer>.Inner shape) {}
              static <T extends @Nullable Object, U extends @Nullable Object>
                  void projectionEnclosingReversed(Outer<Integer>.Inner evidence, Outer<String>.Inner shape) {}
              static <T extends @Nullable Object, U extends @Nullable Object>
                  void enclosingLowerConflict(Outer<@Nullable String>.Inner evidence, Outer<String>.Inner other) {}
              static <T extends @Nullable Object, U extends @Nullable Object>
                  void enclosingLowerConflictReversed(Outer<String>.Inner evidence, Outer<@Nullable String>.Inner other) {}
              static <T extends @Nullable Object, U extends @Nullable Object>
                  void provisionalAnnotations(List<String> evidence, List<@Nullable String> shape) {}
              static <T extends @Nullable Object, U extends @Nullable Object>
                  void erroneousShape(List<@Nullable String> evidence) {}
              static <T extends @Nullable Object, U extends @Nullable Object>
                  void wildcardArrayShape(List<?>[] evidence) {}
              static <T extends @Nullable Object, U extends @Nullable Object>
                  void wildcardEnclosingShape(Outer<?>.Inner evidence) {}
              static <T extends @Nullable Object, U extends @Nullable Object>
                  void knownNullableWildcardRoot(
                      @Nullable List<? extends String> evidence,
                      @Nullable List<? extends @Nullable String> provisional) {}
            }
            """)
        .doTest();
  }

  @Test
  public void fixedVariableRootAnnotationsAreNotDefaulted() {
    CompilationTestHelper.newInstance(BoundsChecker.class, getClass())
        .addSourceLines(
            "Test.java",
            """
            import org.jspecify.annotations.NonNull;
            import org.jspecify.annotations.Nullable;
            class Test<F extends @Nullable Object> {
              <T extends @Nullable Object> void fixedExplicitNonNull(@NonNull F lower, F shape) {}
              <T extends @Nullable Object> void fixedPlain(F lower, F shape) {}
              <T extends @Nullable Object> void fixedUpperPlain(F upper, F shape) {}
              <T extends @Nullable Object> void fixedNullableProjection(@Nullable F lower, F shape) {}
              <T extends @Nullable Object> void fixedMixedNonNullFirst(@NonNull F lower, F other, F shape) {}
              <T extends @Nullable Object> void fixedMixedPlainFirst(F lower, @NonNull F other, F shape) {}
            }
            """)
        .doTest();
  }

  @Test
  public void independentInstantiationsAndBounds() {
    CompilationTestHelper.newInstance(BoundsChecker.class, getClass())
        .addSourceLines(
            "Test.java",
            """
            import java.util.List;
            import java.util.ArrayList;
            import org.jspecify.annotations.Nullable;
            class Test {
              static class Outer<V extends @Nullable Object> { class Inner {} }
              static class StringArrays extends ArrayList<String[]> {}
              static class WildcardLists extends ArrayList<List<?>> {}
              static <T extends @Nullable Object, U extends @Nullable Object>
                  void sharedWildcardLowerShape(List<List<?>> instantiation, WildcardLists lower) {}
              static <T extends @Nullable Object, U extends @Nullable Object>
                  void conflictingLowersBeforeAgreeingLower(
                      List<@Nullable String> instantiation_lower,
                      List<String> lower_conflicting,
                      List<@Nullable String> lower_agreeing) {}
              static <T extends @Nullable Object, U extends @Nullable Object>
                  void invariantNestedSubclassLower(
                      List<List<String>> instantiation, List<ArrayList<String>> lower) {}
              static <T extends @Nullable Object, U extends @Nullable Object>
                  void supportedArrayArgument(List<String[]> instantiation_lower_nonNullArgument) {}
              static <T extends @Nullable Object, U extends @Nullable Object>
                  void subclassArrayArgumentProjection(StringArrays lower_nonNullArgument, List<String[]> instantiation) {}
              static <T extends @Nullable Object, U extends @Nullable Object>
                  void wildcardInstantiationWithProperBound(List<?> instantiation, List<String> lower) {}
              static <T extends @Nullable Object, U extends @Nullable Object>
                  void capturedInstantiationWithProperBound(List<?> capture_instantiation, List<String> lower) {}
              static <T extends @Nullable Object, U extends @Nullable Object>
                  void rawInstantiationWithProperBound(List instantiation, List<String> lower) {}
              static <T extends @Nullable Object, U extends @Nullable Object>
                  void erroneousInstantiationWithProperBound(List<String> erroneous_instantiation, List<String> lower) {}
              static <T extends @Nullable Object, U extends @Nullable Object>
                  void wildcardArrayInstantiationWithProperBound(List<?>[] instantiation, List<String>[] lower) {}
              static <T extends @Nullable Object, U extends @Nullable Object>
                  void wildcardEnclosingInstantiationWithProperBound(Outer<?>.Inner instantiation, Outer<String>.Inner lower) {}
              static <T extends @Nullable Object, U extends @Nullable Object>
                  void properInstantiationWithWildcardLower(List<String> instantiation, List<?> lower) {}
              static <T extends @Nullable Object, U extends @Nullable Object>
                  void properInstantiationWithCapturedLower(List<String> instantiation, List<?> capture_lower) {}
              static <T extends @Nullable Object, U extends @Nullable Object>
                  void properInstantiationWithRawLower(List<String> instantiation, List lower) {}
              static <T extends @Nullable Object, U extends @Nullable Object>
                  void properInstantiationWithErroneousLower(List<String> instantiation, List<String> erroneous_lower) {}
              static <T extends @Nullable Object, U extends @Nullable Object>
                  void properInstantiationWithProjectedWildcardLower(List<List<String>> instantiation, WildcardLists lower) {}
              static <T extends @Nullable Object, U extends @Nullable Object>
                  void properInstantiationWithWildcardArrayLower(List<String>[] instantiation, List<?>[] lower) {}
              static <T extends @Nullable Object, U extends @Nullable Object>
                  void properInstantiationWithWildcardEnclosingLower(Outer<String>.Inner instantiation, Outer<?>.Inner lower) {}
              static <T extends @Nullable Object, U extends @Nullable Object>
                  void properInstantiationWithWildcardUpper(List<String> instantiation_lower, List<?> upper) {}
              static <T extends @Nullable Object, U extends @Nullable Object>
                  void properInstantiationWithErroneousUpper(List<String> instantiation_lower, List<String> erroneous_upper) {}
              static <T extends @Nullable Object, U extends @Nullable Object>
                  void properInstantiationWithWildcardEnclosingUpper(Outer<String>.Inner instantiation_lower, Outer<?>.Inner upper) {}
            }
            """)
        .doTest();
  }

  @Test
  public void validationChecksEachBoundIndependentlyOfCandidateConstruction() {
    CompilationTestHelper.newInstance(BoundsChecker.class, getClass())
        .addSourceLines(
            "Test.java",
            """
            import java.util.List;
            import org.jspecify.annotations.Nullable;
            class Test {
              <T> void validationLowerSatisfied(List<String> candidate, List<String> lower) {}
              <T> void validationLowerViolated(List<String> candidate, List<@Nullable String> lower) {}
              <T> void validationLowerUnknown(List<String> candidate, List<?> lower) {}
              <T> void validationUpperSatisfied(List<String> candidate, List<String> upper) {}
              <T> void validationUpperViolated(List<String> candidate, List<@Nullable String> upper) {}
              <T> void validationUpperUnknown(List<String> candidate, List upper) {}
              <T extends List<String>> void validationDeclaredSatisfied(List<String> candidate) {}
              <T extends List<String>> void validationDeclaredViolated(List<@Nullable String> candidate) {}
              <T extends List<?>> void validationDeclaredUnknown(List candidate) {}
              <T> void validationLowerUpperConflict(List candidate,
                  List<String> lower, List<@Nullable String> upper) {}
              <T> void validationPairwiseLaterConflict(List<String> candidate,
                  List<?> lower_opaque, List<String> lower, List<@Nullable String> lower_conflict) {}
              <T> void validationPairwiseSatisfied(List<String> candidate,
                  List<String> lower, List<String> lower_other) {}
            }
            """)
        .doTest();
  }

  @Test
  public void multipleLowersMergeAtTheAttributedShapeAndPreserveRootNullness() {
    CompilationTestHelper.newInstance(BoundsChecker.class, getClass())
        .addSourceLines(
            "Test.java",
            """
            import java.util.ArrayList;
            import java.util.List;
            import org.jspecify.annotations.Nullable;
            class Test {
              <T extends @Nullable Object, U extends @Nullable Object>
                  void mergeArrayNullableRoot(String[] instantiation,
                  String[] lower, @Nullable String @Nullable [] lower_other) {}
              <T extends @Nullable Object, U extends @Nullable Object>
                  void mergeArrayNonNullRoot(String[] instantiation,
                  String[] lower, @Nullable String[] lower_other) {}
              <T extends @Nullable Object, U extends @Nullable Object>
                  void mergeArrayNullableRootReversed(String[] instantiation,
                  @Nullable String @Nullable [] lower, String[] lower_other) {}
              <T extends @Nullable Object, U extends @Nullable Object>
                  void mergeNominalNullableRoot(List<String> instantiation,
                  List<String> lower, @Nullable ArrayList<String> lower_other) {}
              <T extends @Nullable Object, U extends @Nullable Object>
                  void mergeNominalNonNullRoot(List<String> instantiation,
                  ArrayList<String> lower, List<String> lower_other) {}
              <T extends @Nullable Object, U extends @Nullable Object>
                  void mergeInvariantConflictNullableRoot(List<String> instantiation,
                  List<String> lower, @Nullable ArrayList<@Nullable String> lower_other) {}
              <T extends @Nullable Object, U extends @Nullable Object>
                  void mergeInvariantConflictNonNullRoot(List<String> instantiation,
                  ArrayList<@Nullable String> lower, List<String> lower_other) {}
            }
            """)
        .doTest();
  }

  @Test
  public void noShapeLowerMergesRetainDiagnosticQualifiersWithoutCertification() {
    CompilationTestHelper.newInstance(BoundsChecker.class, getClass())
        .addSourceLines(
            "Test.java",
            """
            import java.util.ArrayList;
            import java.util.List;
            import org.jspecify.annotations.Nullable;
            class Test {
              <T extends @Nullable Object> void fallbackArrayNullableRoot(
                  String[] lower, @Nullable String @Nullable [] other) {}
              <T extends @Nullable Object> void fallbackArrayNullableRootReversed(
                  @Nullable String @Nullable [] lower, String[] other) {}
              <T extends @Nullable Object> void fallbackArrayNonNullRoot(
                  String[] lower, @Nullable String[] other) {}
              <T extends @Nullable Object> void fallbackNominalNullableRoot(
                  List<@Nullable String> lower, @Nullable ArrayList<@Nullable String> other) {}
              <T extends @Nullable Object> void fallbackNominalNullableRootReversed(
                  @Nullable ArrayList<@Nullable String> lower, List<@Nullable String> other) {}
              <T extends @Nullable Object> void fallbackNominalNonNullRoot(
                  ArrayList<String> lower, List<String> other) {}
              <T extends @Nullable Object> void fallbackInvariantConflictNullableRoot(
                  List<String> lower, @Nullable ArrayList<@Nullable String> other) {}
              <T extends @Nullable Object> void fallbackInvariantConflictNonNullRoot(
                  ArrayList<@Nullable String> lower, List<String> other) {}
            }
            """)
        .doTest();
  }

  @Test
  public void recursiveMergeSharedSlotsAndFingerprintReachTheirOwnGuards() {
    CompilationTestHelper.newInstance(BoundsChecker.class, getClass())
        .addSourceLines(
            "Test.java",
            """
            class Test {
              <T> void guardOverlaidMergeReentry(String[] array) {}
              <T> void guardSharedLowerSlotsReentry(String[] array) {}
              <T> void guardStructuredKeyReentry(String[] array) {}
            }
            """)
        .doTest();
  }

  @Test
  public void recursiveStructuralObjectsReachComparisonGuards() {
    CompilationTestHelper.newInstance(BoundsChecker.class, getClass())
        .addSourceLines(
            "Test.java",
            """
            class Test {
              static class Node<N extends Node<?>> {}
              <T> void guardWildcardConstraints(Node<?> lower, Node<?> upper) {}
              <T> void guardSubtype(String[] array) {}
              <T> void guardInvariant(String[] array) {}
              <T> void guardOverlay(String[] array) {}
              <T> void guardLowerAtShape(String[] array) {}
              <T> void guardCertifiedShape(String[] array) {}
              <T> void guardContainment(String[] array) {}
            }
            """)
        .doTest();
  }

  @Test
  public void substitutionReusesUnchangedTypes() {
    CompilationTestHelper.newInstance(BoundsChecker.class, getClass())
        .addSourceLines(
            "Test.java",
            """
            import java.lang.annotation.ElementType;
            import java.lang.annotation.Target;
            import java.util.List;
            import org.jspecify.annotations.Nullable;
            class Test {
              @Target(ElementType.TYPE_USE) @interface Marker {}
              static class Outer<A> { class Inner<B> {} }
              <T> void reuseUnchangedArray(List<@Nullable String> @Marker [] @Marker [] unchanged) {}
              <T> void reuseUnchangedClass(Outer<@Nullable String>.@Marker Inner<Integer> unchanged) {}
              <T> void reuseChangedArray(T[] changedArray) {}
              <T> void reuseChangedEnclosing(Outer<T>.@Marker Inner<@Nullable Integer> changedEnclosing) {}
            }
            """)
        .doTest();
  }

  @Test
  public void dependentDeclarationBoundsParticipateInTypedInference() {
    CompilationTestHelper.newInstance(BoundsChecker.class, getClass())
        .addSourceLines(
            "Test.java",
            """
            import org.jspecify.annotations.NullMarked;
            import org.jspecify.annotations.Nullable;
            @NullMarked
            class Test {
              static <T extends @Nullable Object, U extends T, V extends @Nullable Object>
                  void dependentNullable(String nonNull, @Nullable String nullable) {}
              static <T extends @Nullable Object, U extends T, V extends @Nullable Object>
                  void dependentNonNull(String nonNull, String other) {}
              static <T extends @Nullable Object, U extends T, V extends @Nullable Object>
                  void dependentThroughEdge(String nonNull, @Nullable String nullable) {}
            }
            """)
        .doTest();
  }

  @Test
  public void assertionFailureDoesNotStopLaterFixtures() {
    CompilationTestHelper.newInstance(BoundsChecker.class, getClass())
        .addSourceLines(
            "Test.java",
            """
            import java.util.List;
            import org.jspecify.annotations.Nullable;
            class Test {
              // Substituting T changes the array, deliberately failing the identity assertion.
              // BUG: Diagnostic contains: reuseAssertionFailure:
              static <T> void reuseAssertionFailure(T[] unchanged) {}
              static <T extends @Nullable Object, U extends @Nullable Object>
                  void afterAssertionFailure(List<@Nullable String> instantiation_lower) {}
              // BUG: Diagnostic contains: reuseAssertionFailureAgain:
              static <T> void reuseAssertionFailureAgain(T[] unchanged) {}
            }
            """)
        .doTest();
  }

  /** Checks candidate annotations and the status preventing unsafe full-type publication. */
  @BugPattern(summary = "Checks full-type bounds and scalar fallback", severity = SUGGESTION)
  public static final class BoundsChecker extends BugChecker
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

    /** Runs one scenario against fresh inference variables without changing compiler types. */
    private Description checkMethod(MethodTree tree, VisitorState state) {
      Symbol.MethodSymbol method = ASTHelpers.getSymbol(tree);
      if (method == null || method.getTypeParameters().isEmpty()) {
        return NO_MATCH;
      }
      NullAway analysis =
          new NullAway(
              ErrorProneFlags.fromMap(
                  Map.of(
                      "NullAway:OnlyNullMarked", "true",
                      "NullAway:JSpecifyMode", "true",
                      "NullAway:HandleWildcardGenerics", "true")));
      ConstraintSolver solver = new ConstraintSolverImpl(analysis.getConfig(), state, analysis);
      String rule = tree.getName().toString();
      if (rule.startsWith("fallback")) {
        checkUnshapedLowerMerge(tree, method, solver, state, analysis);
        return NO_MATCH;
      }
      if (rule.startsWith("validation")) {
        checkIndependentValidation(tree, method, solver);
        return NO_MATCH;
      }
      if (rule.startsWith("guard")) {
        checkRecursiveGuard(rule, method, solver, state);
        return NO_MATCH;
      }
      if (rule.startsWith("reuse")) {
        checkSubstitutionReuse(method, state, analysis);
        return NO_MATCH;
      }
      if (rule.startsWith("fixed")) {
        checkFixedVariableProjection(tree, method, solver, state, analysis);
        return NO_MATCH;
      }
      if (rule.startsWith("dependent")) {
        checkDependentDeclaration(tree, method, solver, analysis);
        return NO_MATCH;
      }

      if (method.getParameters().stream()
          .anyMatch(parameter -> hasRole(parameter, "instantiation"))) {
        checkIndependentBounds(tree, method, solver, state, analysis);
        return NO_MATCH;
      }
      Type evidence = method.getParameters().head.type;
      Element t = method.getTypeParameters().get(0);
      Element u = method.getTypeParameters().get(1);
      String name = tree.getName().toString();
      if (name.equals("intersectionMetadata")) {
        evidence = ((Type.TypeVar) evidence).getUpperBound();
      }
      Type shape = name.equals("capturedShape") ? state.getTypes().capture(evidence) : evidence;
      if (name.equals("nestedDependency")) {
        shape = parameterizedLike(evidence, evidence);
      } else if (name.equals("nominalProjection")
          || name.equals("conflictingNominalBounds")
          || name.startsWith("projection")
          || name.equals("provisionalAnnotations")
          || name.equals("knownNullableWildcardRoot")) {
        shape = method.getParameters().get(1).type;
      } else if (name.equals("erroneousShape")) {
        shape = state.getSymtab().errType;
      }
      Map<Element, Type.TypeVar> fresh =
          solver.registerInferenceVariables(
              tree,
              method.getTypeParameters(),
              Map.of(),
              Set.copyOf(method.getTypeParameters()),
              name.equals("missingShape")
                  ? Map.of()
                  : name.equals("structuredCycleWithoutShape")
                      ? Map.of(u, evidence)
                      : name.startsWith("unresolved")
                          ? Map.of(t, shape)
                          : Map.of(
                              t,
                              shape,
                              u,
                              name.equals("incorporatesNestedVariable")
                                  ? evidence.getTypeArguments().head
                                  : evidence));
      Type.TypeVar alpha = fresh.get(t);
      Type.TypeVar beta = fresh.get(u);
      Type lower = evidence;
      if (name.equals("nestedDependency")) {
        lower = parameterizedLike(evidence, beta);
        solver.addSubtypeConstraint(evidence, beta, false);
      } else if (name.startsWith("structuredCycle")) {
        lower = parameterizedLike(evidence, alpha);
      } else if (name.equals("unresolvedArray")) {
        lower =
            TypeMetadataBuilder.TYPE_METADATA_BUILDER.createArrayType(
                (Type.ArrayType) evidence, beta);
      } else if (name.equals("unresolvedEnclosing")) {
        Type enclosing = parameterizedLike(evidence.getEnclosingType(), beta);
        lower =
            TypeMetadataBuilder.TYPE_METADATA_BUILDER.createClassType(
                evidence, enclosing, evidence.getTypeArguments());
      }
      if (name.equals("upperOnly") || name.startsWith("upperArray")) {
        solver.addSubtypeConstraint(alpha, evidence, false);
      } else if (!name.equals("noEvidence")) {
        solver.addSubtypeConstraint(lower, alpha, false);
      }
      if (method.getParameters().size() == 2
          && !name.equals("provisionalAnnotations")
          && !name.equals("knownNullableWildcardRoot")) {
        Type other = method.getParameters().get(1).type;
        if (name.equals("invariantArrays")
            || name.equals("conflictingNominalBounds")
            || name.startsWith("enclosingLowerConflict")) {
          solver.addSubtypeConstraint(other, alpha, false);
        } else {
          solver.addSubtypeConstraint(alpha, other, false);
        }
      }
      if (name.equals("variableEdges")) {
        solver.addSubtypeConstraint(alpha, beta, false);
        solver.addSubtypeConstraint(beta, alpha, false);
      } else if (name.equals("conflictingInvariantBounds")) {
        Type nonNullEvidence =
            TypeMetadataBuilder.TYPE_METADATA_BUILDER.createClassType(
                evidence,
                evidence.getEnclosingType(),
                com.sun.tools.javac.util.List.of(state.getSymtab().stringType));
        solver.addSubtypeConstraint(nonNullEvidence, alpha, false);
      } else if (name.equals("incorporatesNestedVariable")) {
        // Incorporation derives @Nullable String <: beta from both structured bounds.
        Type upper =
            TypeMetadataBuilder.TYPE_METADATA_BUILDER.createClassType(
                evidence, evidence.getEnclosingType(), com.sun.tools.javac.util.List.of(beta));
        solver.addSubtypeConstraint(alpha, upper, false);
      }
      ConstraintSolver.Solution solution = solver.solve();
      Map<InferenceVariable, Type> fullTypes = solution.inferredTypes();
      InferenceVariable target = new InferenceVariable(t, tree);
      assertThat(fullTypes).containsKey(target);
      assertThat(fullTypes).containsKey(new InferenceVariable(u, tree));
      if (name.equals("knownNullableWildcardRoot")) {
        Type candidate = fullTypes.get(target);
        assertThat(solver.knownNullness(target)).isEqualTo(com.uber.nullaway.Nullness.NULLABLE);
        assertThat(GenericsUtils.isAnnotatedAsNullable(candidate, analysis.getConfig())).isTrue();
        Type targetType =
            TypeSubstitutionUtils.removeNullableAnnotation(evidence, analysis.getConfig());
        Type.WildcardType nested = (Type.WildcardType) targetType.getTypeArguments().head;
        Type rootOnly =
            TypeSubstitutionUtils.typeWithAnnot(
                ((Symbol) t).type, GenericsChecks.getSyntheticNullableAnnotType(state));
        Type updated =
            TypeSubstitutionUtils.updateTypeWithInferredTypes(
                targetType,
                ((Symbol) t).type,
                Map.of(t, rootOnly),
                Map.of(),
                state,
                analysis.getConfig());
        assertThat(GenericsUtils.isAnnotatedAsNullable(updated, analysis.getConfig())).isTrue();
        assertThat(updated.getTypeArguments().head).isSameInstanceAs(nested);
        Type omitted =
            TypeSubstitutionUtils.updateTypeWithInferredTypes(
                targetType, ((Symbol) t).type, Map.of(), Map.of(), state, analysis.getConfig());
        assertThat(GenericsUtils.isAnnotatedAsNullable(omitted, analysis.getConfig())).isFalse();
        if (!solution.incompleteVariables().contains(target)
            && !solution.inconsistentVariables().contains(target)) {
          Type.WildcardType checked = (Type.WildcardType) candidate.getTypeArguments().head;
          assertThat(GenericsUtils.isAnnotatedAsNullable(checked.type, analysis.getConfig()))
              .isFalse();
        }
        Type unchecked =
            TypeSubstitutionUtils.updateTypeWithInferredTypes(
                targetType,
                ((Symbol) t).type,
                Map.of(t, rootOnly),
                Map.of(t, shape),
                state,
                analysis.getConfig());
        assertThat(
                GenericsUtils.isAnnotatedAsNullable(
                    ((Type.WildcardType) unchecked.getTypeArguments().head).type,
                    analysis.getConfig()))
            .isTrue();
        assertThat(GenericsUtils.isAnnotatedAsNullable(nested.type, analysis.getConfig()))
            .isFalse();
        return NO_MATCH;
      }
      if (name.equals("intersectionMetadata")) {
        Type inferred = fullTypes.get(target);
        assertThat(inferred).isInstanceOf(Type.IntersectionClassType.class);
        assertThat(solution.isComplete()).isTrue();
        for (Type component : ((Type.IntersectionClassType) inferred).getExplicitComponents()) {
          assertThat(
                  component.getAnnotationMirrors().stream()
                      .map(annotation -> annotation.type.toString()))
              .contains("Test.Marker");
          assertThat(GenericsUtils.isAnnotatedAsNonNull(component, analysis.getConfig())).isTrue();
          if (!component.getTypeArguments().isEmpty()) {
            assertThat(
                    GenericsUtils.isAnnotatedAsNullable(
                        component.getTypeArguments().head, analysis.getConfig()))
                .isTrue();
          }
        }
      } else if (name.equals("annotatedLower")
          || name.equals("upperOnly")
          || name.equals("variableEdges")
          || name.equals("nestedDependency")
          || name.equals("compatibleArrayUpper")
          || name.startsWith("upperArray")
          || name.equals("annotatedMetadata")
          || name.equals("nominalProjection")
          || name.equals("incorporatesNestedVariable")
          || name.equals("primitiveArray")
          || name.equals("primitiveMatrix")
          || name.equals("provisionalAnnotations")) {
        Type inferred = fullTypes.get(new InferenceVariable(t, tree));
        assertThat(inferred).isNotNull();
        assertWithMessage("Inferred type %s must match shape %s", inferred, shape)
            .that(state.getTypes().isSameType(inferred, shape))
            .isTrue();
        assertThat(solution.incompleteVariables()).doesNotContain(target);
        assertThat(solution.inconsistentVariables()).doesNotContain(target);
        assertThat(inferred.getAnnotationMirrors())
            .hasSize(name.equals("annotatedMetadata") ? 2 : 1);
        if (name.equals("annotatedMetadata")) {
          assertThat(
                  inferred.getAnnotationMirrors().stream()
                      .map(annotation -> annotation.type.toString()))
              .contains("Test.Marker");
          assertThat(evidence.getAnnotationMirrors()).hasSize(2);
        }
        if (inferred instanceof Type.ArrayType array) {
          assertThat(GenericsUtils.isAnnotatedAsNullable(array.elemtype, analysis.getConfig()))
              .isEqualTo(name.equals("upperArrayBothNullable"));
          assertThat(array.elemtype.getAnnotationMirrors())
              .hasSize(array.elemtype.isPrimitive() ? 0 : 1);
        } else {
          Type argument = inferred.getTypeArguments().head;
          if (name.equals("nestedDependency")) {
            argument = argument.getTypeArguments().head;
            assertThat(fullTypes).containsKey(new InferenceVariable(u, tree));
          }
          assertThat(GenericsUtils.isAnnotatedAsNullable(argument, analysis.getConfig()))
              .isEqualTo(!name.equals("provisionalAnnotations"));
          assertThat(argument.getAnnotationMirrors()).hasSize(1);
        }
        if (name.equals("variableEdges")) {
          assertThat(fullTypes).containsKey(new InferenceVariable(u, tree));
        }
        if (name.equals("provisionalAnnotations")) {
          assertThat(
                  GenericsUtils.isAnnotatedAsNullable(
                      shape.getTypeArguments().head, analysis.getConfig()))
              .isTrue();
          Type published =
              TypeSubstitutionUtils.updateTypeWithInferredNullability(
                  shape, ((Symbol) t).type, Map.of(t, inferred), state, analysis.getConfig());
          assertWithMessage("Published type %s must match shape %s", published, shape)
              .that(state.getTypes().isSameType(published, shape))
              .isTrue();
          assertThat(
                  GenericsUtils.isAnnotatedAsNullable(
                      published.getTypeArguments().head, analysis.getConfig()))
              .isFalse();
          assertThat(
                  GenericsUtils.isAnnotatedAsNullable(
                      shape.getTypeArguments().head, analysis.getConfig()))
              .isTrue();
        }
      } else if (name.equals("missingShape")
          || name.equals("capturedShape")
          || name.equals("erroneousShape")
          || name.equals("structuredCycleWithoutShape")
          || name.startsWith("unresolved")) {
        assertThat(solution.incompleteVariables()).contains(target);
      } else if (name.equals("noEvidence")
          || name.equals("wildcardShape")
          || name.equals("wildcardArrayShape")
          || name.equals("wildcardEnclosingShape")) {
        assertThat(solution.inconsistentVariables()).doesNotContain(target);
        Type inferred = fullTypes.get(target);
        assertWithMessage("Inferred type %s must match shape %s", inferred, shape)
            .that(state.getTypes().isSameType(inferred, shape))
            .isTrue();
      } else if (name.startsWith("projection")
          || name.startsWith("invalid")
          || name.equals("invariantNominal")) {
        assertThat(solution.incompleteVariables()).doesNotContain(target);
        assertThat(solution.inconsistentVariables()).contains(target);
      } else {
        assertThat(solution.inconsistentVariables()).contains(target);
      }
      return NO_MATCH;
    }

    /**
     * Supplies candidates directly so validation cannot pass merely because construction chose a
     * convenient annotation source. Pairwise fixtures call the lower checker without projection.
     */
    private static void checkIndependentValidation(
        MethodTree tree, Symbol.MethodSymbol method, ConstraintSolver solver) {
      Element declaration = method.getTypeParameters().head;
      Type candidate = method.getParameters().head.type;
      Type fresh =
          solver
              .registerInferenceVariables(
                  tree, method.getTypeParameters(), Map.of(declaration, candidate))
              .get(declaration);
      InferenceVariable target = new InferenceVariable(declaration, tree);
      Set<InferenceVariable> incomplete = new LinkedHashSet<>();
      Set<InferenceVariable> inconsistent = new LinkedHashSet<>();
      String name = tree.getName().toString();
      if (name.startsWith("validationPairwise")) {
        var lowers = new java.util.ArrayList<Type>();
        for (Symbol.VarSymbol parameter : method.getParameters().tail) {
          lowers.add(parameter.type);
        }
        invokeSolver(
            solver,
            "validateLowerAnnotationsAtShape",
            new Class<?>[] {InferenceVariable.class, java.util.List.class, Type.class, Set.class},
            target,
            lowers,
            candidate,
            inconsistent);
      } else {
        for (Symbol.VarSymbol parameter : method.getParameters().tail) {
          if (hasRole(parameter, "lower")) {
            solver.addSubtypeConstraint(parameter.type, fresh, false);
          }
          if (hasRole(parameter, "upper")) {
            solver.addSubtypeConstraint(fresh, parameter.type, false);
          }
        }
        invokeSolver(
            solver,
            "validateSolution",
            new Class<?>[] {Map.class, Set.class, Set.class},
            Map.of(target, candidate),
            incomplete,
            inconsistent);
      }
      boolean unknown = name.endsWith("Unknown") || name.equals("validationLowerUpperConflict");
      boolean violated = name.endsWith("Violated") || name.endsWith("Conflict");
      assertWithMessage("%s incomplete variables", name)
          .that(incomplete)
          .containsExactlyElementsIn(unknown ? Set.of(target) : Set.of());
      assertWithMessage("%s inconsistent variables", name)
          .that(inconsistent)
          .containsExactlyElementsIn(violated ? Set.of(target) : Set.of());
    }

    /**
     * Makes structural back-edges, not merely F-bounded symbolic leaves. Invoking the comparisons
     * directly avoids registration/fingerprinting traversals masking which guard terminates them.
     */
    private static void checkRecursiveGuard(
        String name, Symbol.MethodSymbol method, ConstraintSolver solver, VisitorState state) {
      if (name.equals("guardWildcardConstraints")) {
        // Node's unbounded argument resolves back to Node<?> through its formal upper bound.
        solver.addSubtypeConstraint(
            method.getParameters().get(0).type, method.getParameters().get(1).type, false);
        assertThat(solver.solve().isComplete()).isTrue();
        return;
      }
      Type.ArrayType template = (Type.ArrayType) method.getParameters().head.type;
      if (name.endsWith("Reentry")) {
        checkRecursiveReentry(name, template, solver, state);
        return;
      }
      Type.ArrayType first = recursiveArray(template);
      Type.ArrayType second = recursiveArray(template);
      Class<?>[] pair = {Type.class, Type.class, boolean.class};
      switch (name) {
        case "guardSubtype" -> {
          assertThat(
                  invokeSolver(solver, "nullabilitySubtype", pair, first, second, false).toString())
              .isEqualTo("UNKNOWN");
          // Reusing the same identity pair must remain conservative on a later comparison.
          assertThat(
                  invokeSolver(solver, "nullabilitySubtype", pair, first, second, false).toString())
              .isEqualTo("UNKNOWN");
        }
        case "guardInvariant" ->
            assertThat(
                    invokeSolver(solver, "sameInvariantStructure", pair, first, second, true)
                        .toString())
                .isEqualTo("UNKNOWN");
        case "guardOverlay" ->
            assertThat(
                    invokeSolver(
                        solver,
                        "canOverlayBound",
                        new Class<?>[] {Type.class, Type.class},
                        first,
                        second))
                .isEqualTo(false);
        case "guardLowerAtShape" -> {
          Set<InferenceVariable> inconsistent = new LinkedHashSet<>();
          invokeSolver(
              solver,
              "validateLowerAnnotationsAtShape",
              new Class<?>[] {
                InferenceVariable.class, Type.class, Type.class, Type.class, Set.class
              },
              new InferenceVariable(method.getTypeParameters().head, state.getPath().getLeaf()),
              first,
              second,
              first,
              inconsistent);
          assertThat(inconsistent).isEmpty();
        }
        case "guardCertifiedShape" ->
            assertThat(
                    invokeSolver(
                        solver,
                        "hasSupportedJavaStructure",
                        new Class<?>[] {Type.class, IdentityHashMap.class},
                        first,
                        new IdentityHashMap<Type, Boolean>()))
                .isEqualTo(false);
        case "guardContainment" -> {
          Type.WildcardType actual =
              new Type.WildcardType(
                  state.getSymtab().objectType, BoundKind.SUPER, state.getSymtab().boundClass);
          Type.WildcardType formal =
              new Type.WildcardType(
                  state.getSymtab().objectType, BoundKind.SUPER, state.getSymtab().boundClass);
          actual.type = actual;
          formal.type = formal;
          assertThat(
                  invokeSolver(
                          solver,
                          "typeArgumentContainment",
                          new Class<?>[] {Type.class, Type.class},
                          actual,
                          formal)
                      .toString())
              .isEqualTo("UNKNOWN");
        }
        default -> throw new AssertionError(name);
      }
    }

    /**
     * Exercises legacy lower merging without attributed shapes. A failed invariant merge supplies
     * only scalar diagnostic evidence; missing structure is not itself proof of inconsistency.
     */
    private static void checkUnshapedLowerMerge(
        MethodTree tree,
        Symbol.MethodSymbol method,
        ConstraintSolver solver,
        VisitorState state,
        NullAway analysis) {
      Element declaration = method.getTypeParameters().head;
      Type fresh =
          solver
              .registerInferenceVariables(
                  tree, method.getTypeParameters(), Map.of(), Set.of(declaration), Map.of())
              .get(declaration);
      for (Symbol.VarSymbol parameter : method.getParameters()) {
        solver.addSubtypeConstraint(parameter.type, fresh, false);
      }
      String name = tree.getName().toString();
      boolean conflict = name.startsWith("fallbackInvariantConflict");
      boolean nullableRoot = name.contains("NullableRoot");
      InferenceVariable target = new InferenceVariable(declaration, tree);
      Object merged =
          invokeSolver(solver, "structuredBound", new Class<?>[] {InferenceVariable.class}, target);
      if (conflict) {
        assertWithMessage("Conflicting invariant lowers in %s must not supply a merged type", name)
            .that(merged)
            .isNull();
      } else {
        assertWithMessage("Legacy lower merge in %s must retain structured evidence", name)
            .that(merged)
            .isInstanceOf(Type.class);
      }
      ConstraintSolver.Solution solution = solver.solve();
      assertThat(solution.incompleteVariables()).containsExactly(target);
      assertThat(solution.inconsistentVariables()).isEmpty();
      assertThat(solution.isComplete()).isFalse();
      assertThat(solution.isCompleteForSite(tree)).isFalse();
      Type candidate = solution.inferredTypes().get(target);
      assertThat(candidate).isNotNull();
      assertWithMessage("Nullable root of unshaped candidate %s in %s", candidate, name)
          .that(GenericsUtils.isAnnotatedAsNullable(candidate, analysis.getConfig()))
          .isEqualTo(nullableRoot);
      assertWithMessage("Non-null root of unshaped candidate %s in %s", candidate, name)
          .that(GenericsUtils.isAnnotatedAsNonNull(candidate, analysis.getConfig()))
          .isEqualTo(!nullableRoot);
      if (conflict) {
        assertThat(candidate).isInstanceOf(Type.TypeVar.class);
        assertThat(candidate.tsym).isSameInstanceAs(((Symbol) declaration).type.tsym);
      } else if (name.startsWith("fallbackArray")) {
        assertThat(candidate).isInstanceOf(Type.ArrayType.class);
        Type component = ((Type.ArrayType) candidate).elemtype;
        assertWithMessage("Merged array component %s in %s", component, name)
            .that(GenericsUtils.isAnnotatedAsNullable(component, analysis.getConfig()))
            .isTrue();
        assertWithMessage("Array candidate %s in %s", candidate, name)
            .that(state.getTypes().isSameType(candidate, method.getParameters().head.type))
            .isTrue();
      } else {
        assertThat(candidate.tsym.getQualifiedName().toString()).isEqualTo("java.util.List");
        Type argument = candidate.getTypeArguments().head;
        assertWithMessage("Merged invariant argument %s in %s", argument, name)
            .that(GenericsUtils.isAnnotatedAsNullable(argument, analysis.getConfig()))
            .isEqualTo(nullableRoot);
        assertThat(GenericsUtils.isAnnotatedAsNonNull(argument, analysis.getConfig()))
            .isEqualTo(!nullableRoot);
      }
    }

    /**
     * Counts live back-edge visits from empty identity collections. The merge's shape is cyclic,
     * but its evidence is finite so overlay checking cannot terminate before the merge reentry.
     */
    private static void checkRecursiveReentry(
        String name, Type.ArrayType template, ConstraintSolver solver, VisitorState state) {
      if (name.equals("guardStructuredKeyReentry")) {
        Type.ArrayType cycle = recursiveArray(template);
        int[] revisits = {0};
        IdentityHashMap<Type, Boolean> active =
            new IdentityHashMap<>() {
              @Override
              public Boolean put(Type node, Boolean value) {
                Boolean previous = super.put(node, value);
                if (previous != null) {
                  assertThat(node).isSameInstanceAs(cycle);
                  revisits[0]++;
                }
                return previous;
              }
            };
        @SuppressWarnings(
            "UnnecessaryStringBuilder") // Mutated by the reflected fingerprint method.
        StringBuilder key = new StringBuilder();
        assertThat(active).isEmpty();
        invokeSolver(
            solver,
            "appendStructuredTypeKey",
            new Class<?>[] {Type.class, StringBuilder.class, IdentityHashMap.class},
            cycle,
            key,
            active);
        assertThat(revisits[0]).isEqualTo(1);
        assertThat(key.toString()).contains("array(");
        assertThat(key.toString()).contains("cycle@");
        assertThat(active).isEmpty();
        return;
      }
      Class<?> varianceClass = nestedSolverType("LowerVariance");
      Object covariance =
          java.util.Arrays.stream(varianceClass.getEnumConstants())
              .filter(value -> ((Enum<?>) value).name().equals("COVARIANT"))
              .findFirst()
              .orElseThrow();
      if (name.equals("guardSharedLowerSlotsReentry")) {
        Type.ArrayType first = recursiveArray(template);
        Type.ArrayType second = recursiveArray(template);
        int[] hits = observePairGuard(solver, "shared-lower-slots-COVARIANT", first, first);
        invokeSolver(
            solver,
            "constrainSharedLowerSlots",
            new Class<?>[] {java.util.List.class, Type.class, varianceClass},
            java.util.List.of(first, second),
            first,
            covariance);
        assertThat(hits[0]).isEqualTo(1);
        return;
      }
      Type.ArrayType first = new Type.ArrayType(template.elemtype, template.tsym);
      Type.ArrayType second = new Type.ArrayType(template.elemtype, template.tsym);
      Type.IntersectionClassType shape =
          state
              .getTypes()
              .makeIntersectionType(
                  com.sun.tools.javac.util.List.of(
                      state.getSymtab().objectType, state.getSymtab().serializableType));
      shape.supertype_field = shape;
      shape.interfaces_field = com.sun.tools.javac.util.List.nil();
      assertThat(shape.getComponents().head).isSameInstanceAs(shape);
      assertThat(
              invokeSolver(
                  solver,
                  "canOverlayBound",
                  new Class<?>[] {Type.class, Type.class},
                  first,
                  second))
          .isEqualTo(true);
      Class<?> slotClass = nestedSolverType("LowerSlot");
      Object slot;
      try {
        var constructor =
            slotClass.getDeclaredConstructor(
                Type.class, Type.class, Type.class, varianceClass, boolean.class);
        constructor.setAccessible(true);
        slot = constructor.newInstance(first, second, shape, covariance, false);
      } catch (ReflectiveOperationException failure) {
        throw new LinkageError("Cannot construct recursive lower slot", failure);
      }
      int[] hits = observePairGuard(solver, "overlaid-merge-COVARIANT", first, second);
      assertThat(invokeSolver(solver, "mergeOverlaidSlot", new Class<?>[] {slotClass}, slot))
          .isNull();
      assertThat(hits[0]).isEqualTo(1);
    }

    /** Finds a private solver record or enum without changing production visibility. */
    private static Class<?> nestedSolverType(String name) {
      return java.util.Arrays.stream(ConstraintSolverImpl.class.getDeclaredClasses())
          .filter(type -> type.getSimpleName().equals(name))
          .findFirst()
          .orElseThrow(() -> new LinkageError("Missing solver type " + name));
    }

    /** Installs an empty identity set that counts rejection of the actual recursive pair. */
    private static int[] observePairGuard(
        ConstraintSolver solver, String mode, Type first, Type second) {
      int[] hits = {0};
      IdentityHashMap<Type, Boolean> members =
          new IdentityHashMap<>() {
            @Override
            public Boolean put(Type node, Boolean value) {
              assertThat(node).isSameInstanceAs(second);
              Boolean previous = super.put(node, value);
              if (previous != null) {
                hits[0]++;
              }
              return previous;
            }
          };
      Set<Type> seconds = java.util.Collections.newSetFromMap(members);
      assertThat(seconds).isEmpty();
      IdentityHashMap<Type, Set<Type>> pairs = new IdentityHashMap<>();
      pairs.put(first, seconds);
      try {
        var field = ConstraintSolverImpl.class.getDeclaredField("activeBoundComparisons");
        field.setAccessible(true);
        @SuppressWarnings("unchecked")
        Map<String, IdentityHashMap<Type, Set<Type>>> modes =
            (Map<String, IdentityHashMap<Type, Set<Type>>>) field.get(solver);
        assertThat(modes).doesNotContainKey(mode);
        modes.put(mode, pairs);
      } catch (ReflectiveOperationException failure) {
        throw new LinkageError("Cannot observe recursive comparison " + mode, failure);
      }
      return hits;
    }

    /** Keeps javac's error precheck finite while leaving the solver's structural cycle intact. */
    private static Type.ArrayType recursiveArray(Type.ArrayType template) {
      Type.ArrayType array =
          new Type.ArrayType(template.elemtype, template.tsym) {
            @Override
            public boolean isErroneous() {
              return false;
            }
          };
      array.elemtype = array;
      return array;
    }

    /** Invokes an internal proof step without changing production visibility just for tests. */
    private static Object invokeSolver(
        ConstraintSolver solver, String name, Class<?>[] parameters, Object... arguments) {
      try {
        var method = ConstraintSolverImpl.class.getDeclaredMethod(name, parameters);
        method.setAccessible(true);
        Object result = method.invoke(solver, arguments);
        var activeComparisons =
            ConstraintSolverImpl.class.getDeclaredField("activeBoundComparisons");
        activeComparisons.setAccessible(true);
        assertWithMessage("Active comparisons after %s", name)
            .that((Map<?, ?>) activeComparisons.get(solver))
            .isEmpty();
        return result;
      } catch (InvocationTargetException failure) {
        if (failure.getCause() instanceof Error error) {
          throw error;
        }
        throw new AssertionError("Solver step " + name + " failed", failure.getCause());
      } catch (ReflectiveOperationException failure) {
        throw new LinkageError("Cannot invoke solver step " + name, failure);
      }
    }

    /** Checks substitution reuse, rebuilding, and metadata for arrays and enclosing types. */
    private static void checkSubstitutionReuse(
        Symbol.MethodSymbol method, VisitorState state, NullAway analysis) {
      Element declaration = method.getTypeParameters().get(0);
      Type replacement = state.getSymtab().stringType;
      Symbol.VarSymbol parameter = method.getParameters().head;
      Type original = parameter.type;
      Type resolved =
          TypeSubstitutionUtils.substituteTypeVariables(
              original, Map.of(declaration, replacement), state.getTypes(), analysis.getConfig());
      assertThat(resolved).isNotNull();
      if (parameter.getSimpleName().contentEquals("unchanged")) {
        assertThat(resolved).isSameInstanceAs(original);
      } else {
        assertThat(resolved).isNotSameInstanceAs(original);
        if (resolved instanceof Type.ArrayType array) {
          assertThat(array.elemtype).isSameInstanceAs(replacement);
        } else {
          assertThat(resolved.getEnclosingType()).isNotSameInstanceAs(original.getEnclosingType());
          assertThat(resolved.getEnclosingType().getTypeArguments().head)
              .isSameInstanceAs(replacement);
          assertThat(resolved.getTypeArguments().head)
              .isSameInstanceAs(original.getTypeArguments().head);
        }
      }
      assertThat(resolved.getAnnotationMirrors())
          .containsExactlyElementsIn(original.getAnnotationMirrors());
    }

    /**
     * Checks that fixed lower evidence retains explicit qualifiers without narrowing plain uses.
     */
    private static void checkFixedVariableProjection(
        MethodTree tree,
        Symbol.MethodSymbol method,
        ConstraintSolver solver,
        VisitorState state,
        NullAway analysis) {
      Element variable = method.getTypeParameters().get(0);
      Type shape = method.getParameters().last().type;
      Map<Element, Type.TypeVar> fresh =
          solver.registerInferenceVariables(
              tree, method.getTypeParameters(), Map.of(variable, shape));
      for (int index = 0; index < method.getParameters().size() - 1; index++) {
        Type bound = method.getParameters().get(index).type;
        Type target = fresh.get(variable);
        if (tree.getName().contentEquals("fixedNullableProjection")) {
          target =
              TypeSubstitutionUtils.typeWithAnnot(
                  target, GenericsChecks.getSyntheticNullableAnnotType(state));
        }
        if (tree.getName().contentEquals("fixedUpperPlain")) {
          solver.addSubtypeConstraint(target, bound, false);
        } else {
          solver.addSubtypeConstraint(bound, target, false);
        }
      }
      ConstraintSolver.Solution solution = solver.solve();
      InferenceVariable target = new InferenceVariable(variable, tree);
      Type inferred = solution.inferredTypes().get(target);
      assertThat(inferred).isNotNull();
      assertThat(inferred.tsym).isSameInstanceAs(shape.tsym);
      assertThat(GenericsUtils.isAnnotatedAsNonNull(inferred, analysis.getConfig()))
          .isEqualTo(tree.getName().contentEquals("fixedExplicitNonNull"));
      assertThat(GenericsUtils.isAnnotatedAsNullable(inferred, analysis.getConfig())).isFalse();
      assertThat(solution.isCompleteForSite(tree)).isTrue();
      assertThat(solver.knownNullness(target)).isNull();
    }

    /**
     * Checks that {@code U extends T} rejects nullable evidence when {@code T} is non-null,
     * including evidence propagated through another inference variable.
     */
    private static void checkDependentDeclaration(
        MethodTree tree, Symbol.MethodSymbol method, ConstraintSolver solver, NullAway analysis) {
      var declarations = method.getTypeParameters();
      Element t = declarations.get(0);
      Element u = declarations.get(1);
      Element v = declarations.get(2);
      Type nonNull = method.getParameters().get(0).type;
      Type other = method.getParameters().get(1).type;
      Map<Element, Type.TypeVar> fresh =
          solver.registerInferenceVariables(
              tree,
              declarations,
              Map.of(),
              Set.copyOf(declarations),
              Map.of(t, nonNull, u, nonNull, v, nonNull));
      solver.addSubtypeConstraint(nonNull, fresh.get(t), false);
      solver.addSubtypeConstraint(fresh.get(t), nonNull, false);
      boolean throughEdge = tree.getName().contentEquals("dependentThroughEdge");
      solver.addSubtypeConstraint(other, fresh.get(throughEdge ? v : u), false);
      if (throughEdge) {
        solver.addSubtypeConstraint(fresh.get(v), fresh.get(u), false);
      } else if (tree.getName().contentEquals("dependentNonNull")) {
        solver.addSubtypeConstraint(fresh.get(u), nonNull, false);
      }
      if (!tree.getName().contentEquals("dependentNonNull")) {
        assertThrows(ConstraintSolver.UnsatisfiableConstraintsException.class, solver::solve);
      } else {
        ConstraintSolver.Solution result = solver.solve();
        assertThat(result.isComplete()).isTrue();
        assertThat(
                GenericsUtils.isAnnotatedAsNullable(
                    result.inferredTypes().get(new InferenceVariable(t, tree)),
                    analysis.getConfig()))
            .isFalse();
        assertThat(
                GenericsUtils.isAnnotatedAsNullable(
                    result.inferredTypes().get(new InferenceVariable(u, tree)),
                    analysis.getConfig()))
            .isFalse();
      }
    }

    /**
     * Checks independently supplied shapes and bounds using typed certification. Wildcards are
     * supported; captures, raw types, and errors cannot certify a shape, and an incompatible lower
     * bound cannot certify a proper instantiation.
     */
    private static void checkIndependentBounds(
        MethodTree tree,
        Symbol.MethodSymbol method,
        ConstraintSolver solver,
        VisitorState state,
        NullAway analysis) {
      Element t = method.getTypeParameters().get(0);
      Element u = method.getTypeParameters().get(1);
      Type shape = method.getParameters().head.type;
      for (Symbol.VarSymbol parameter : method.getParameters()) {
        if (hasRole(parameter, "instantiation")) {
          shape = parameterType(parameter, state);
        }
      }
      assertThat(shape).isNotNull();
      var fresh =
          solver.registerInferenceVariables(
              tree,
              method.getTypeParameters(),
              Map.of(t, shape, u, method.getParameters().head.type));
      for (Symbol.VarSymbol parameter : method.getParameters()) {
        if (hasRole(parameter, "lower")) {
          solver.addSubtypeConstraint(parameterType(parameter, state), fresh.get(t), false);
        }
        if (hasRole(parameter, "upper")) {
          solver.addSubtypeConstraint(fresh.get(t), parameterType(parameter, state), false);
        }
      }
      ConstraintSolver.Solution result = solver.solve();
      InferenceVariable target = new InferenceVariable(t, tree);
      Type inferred = result.inferredTypes().get(target);
      assertThat(inferred).isNotNull();
      String name = tree.getName().toString();
      if (name.startsWith("merge")) {
        boolean conflict = name.startsWith("mergeInvariantConflict");
        assertThat(result.incompleteVariables().contains(target)).isEqualTo(conflict);
        assertThat(result.inconsistentVariables().contains(target)).isEqualTo(conflict);
        assertWithMessage("Nullable root of merged type %s in %s", inferred, name)
            .that(GenericsUtils.isAnnotatedAsNullable(inferred, analysis.getConfig()))
            .isEqualTo(name.contains("NullableRoot"));
        assertWithMessage("Non-null root of merged type %s in %s", inferred, name)
            .that(GenericsUtils.isAnnotatedAsNonNull(inferred, analysis.getConfig()))
            .isEqualTo(!name.contains("NullableRoot"));
        assertWithMessage("Merged type %s must match attributed shape %s", inferred, shape)
            .that(state.getTypes().isSameType(inferred, shape))
            .isTrue();
        if (inferred instanceof Type.ArrayType array) {
          assertThat(GenericsUtils.isAnnotatedAsNullable(array.elemtype, analysis.getConfig()))
              .isTrue();
        } else if (!conflict) {
          assertThat(
                  GenericsUtils.isAnnotatedAsNullable(
                      inferred.getTypeArguments().head, analysis.getConfig()))
              .isFalse();
        }
      } else if (name.startsWith("capturedInstantiation")
          || name.startsWith("rawInstantiation")
          || name.startsWith("erroneousInstantiation")) {
        assertThat(result.incompleteVariables()).contains(target);
      } else if (name.equals("conflictingLowersBeforeAgreeingLower")
          || name.equals("invariantNestedSubclassLower")) {
        assertThat(result.inconsistentVariables()).contains(target);
      } else if (name.startsWith("properInstantiationWith")
          && !name.endsWith("WildcardUpper")
          && !name.endsWith("WildcardEnclosingUpper")) {
        boolean erroneous = name.contains("Erroneous");
        assertThat(result.incompleteVariables().contains(target)).isEqualTo(!erroneous);
        assertThat(result.inconsistentVariables().contains(target)).isEqualTo(erroneous);
      } else {
        assertThat(result.inconsistentVariables()).doesNotContain(target);
        assertWithMessage("Inferred type %s must match shape %s", inferred, shape)
            .that(state.getTypes().isSameType(inferred, shape))
            .isTrue();
        if (name.equals("sharedWildcardLowerShape")) {
          assertThat(result.incompleteVariables()).doesNotContain(target);
        }
        if (name.equals("supportedArrayArgument")
            || name.equals("subclassArrayArgumentProjection")) {
          assertThat(result.incompleteVariables()).doesNotContain(target);
          Type argument = inferred.getTypeArguments().head;
          assertThat(argument).isInstanceOf(Type.ArrayType.class);
          assertThat(GenericsUtils.isAnnotatedAsNullable(argument, analysis.getConfig())).isFalse();
          assertThat(argument.getAnnotationMirrors()).hasSize(1);
          Type element = ((Type.ArrayType) argument).elemtype;
          assertThat(GenericsUtils.isAnnotatedAsNullable(element, analysis.getConfig())).isFalse();
          assertThat(element.getAnnotationMirrors()).hasSize(1);
        }
      }
    }

    /** Checks a fixture parameter's underscore-separated solver-input roles. */
    private static boolean hasRole(Symbol.VarSymbol parameter, String role) {
      return ("_" + parameter.getSimpleName() + "_").contains("_" + role + "_");
    }

    /** Transforms only the fixture input marked as a capture or an erroneous type. */
    private static Type parameterType(Symbol.VarSymbol parameter, VisitorState state) {
      if (hasRole(parameter, "erroneous")) {
        return state.getSymtab().errType;
      }
      return hasRole(parameter, "capture")
          ? state.getTypes().capture(parameter.type)
          : parameter.type;
    }

    /** Reuses a real class type's nominal shape with one substituted type argument. */
    private static Type parameterizedLike(Type template, Type argument) {
      return TypeMetadataBuilder.TYPE_METADATA_BUILDER.createClassType(
          template, template.getEnclosingType(), com.sun.tools.javac.util.List.of(argument));
    }
  }
}
