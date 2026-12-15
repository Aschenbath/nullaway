package com.uber.nullaway.generics;

import static com.google.common.truth.Truth.assertThat;
import static com.google.common.truth.Truth.assertWithMessage;
import static com.google.errorprone.BugPattern.SeverityLevel.SUGGESTION;
import static com.google.errorprone.matchers.Description.NO_MATCH;
import static com.uber.nullaway.libmodel.NestedAnnotationInfo.TypePathEntry.Kind.TYPE_ARGUMENT;
import static com.uber.nullaway.libmodel.NestedAnnotationInfo.TypePathEntry.Kind.WILDCARD_BOUND;

import com.google.common.collect.ImmutableList;
import com.google.errorprone.BugPattern;
import com.google.errorprone.CompilationTestHelper;
import com.google.errorprone.ErrorProneFlags;
import com.google.errorprone.VisitorState;
import com.google.errorprone.bugpatterns.BugChecker;
import com.google.errorprone.matchers.Description;
import com.google.errorprone.suppliers.Supplier;
import com.google.errorprone.util.ASTHelpers;
import com.sun.source.tree.ClassTree;
import com.sun.source.tree.MethodTree;
import com.sun.source.tree.VariableTree;
import com.sun.tools.javac.code.BoundKind;
import com.sun.tools.javac.code.Symbol;
import com.sun.tools.javac.code.Type;
import com.sun.tools.javac.util.List;
import com.sun.tools.javac.util.Name;
import com.uber.nullaway.Config;
import com.uber.nullaway.NullAway;
import com.uber.nullaway.handlers.Handler;
import com.uber.nullaway.libmodel.NestedAnnotationInfo.TypePathEntry;
import com.uber.nullaway.librarymodel.NestedTypePathUpdater;
import java.util.Map;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.junit.runners.JUnit4;

/**
 * Tests copying mutable javac types, restoring their nullability annotations, and marking
 * unspecified nullness in unmarked declarations.
 *
 * <p>Each test compiles a small source file with a checker that runs the assertions while javac's
 * types are available. The names in that source select what the checker exercises.
 */
@RunWith(JUnit4.class)
public class TypeSubstitutionUtilsTests {

  @Test
  public void repeatedUseOfUnmarkedMethodReusesMarkedDeclaration() {
    CompilationTestHelper.newInstance(UnspecifiedDeclarationChecker.class, getClass())
        .addSourceLines(
            "Test.java",
            """
            import java.util.List;
            interface Test {
              List<String> reused();
              @org.jspecify.annotations.NullMarked List<?> rootMarkedWildcard();
              String rootClass();
              String[] rootArray();
              <T> T rootGeneric();
            }
            """)
        .doTest();
  }

  @Test
  public void repeatedUseOfUnmarkedSupertypeReusesMarkedClause() {
    CompilationTestHelper.newInstance(UnspecifiedDeclarationChecker.class, getClass())
        .addSourceLines(
            "Clauses.java",
            """
            interface First<T> {}
            interface Second<T> {}
            interface Clauses extends First<String>, Second<Integer> {}
            """)
        .doTest();
  }

  @Test
  public void libraryModelReplacesUnspecifiedWildcardUpperBound() {
    CompilationTestHelper.newInstance(UnspecifiedDeclarationChecker.class, getClass())
        .addSourceLines(
            "Test.java",
            """
            import java.lang.annotation.ElementType;
            import java.lang.annotation.Target;
            import java.util.List;
            interface Test {
              @Target(ElementType.TYPE_USE) @interface Tag {}
              interface Box<T extends List<String>> {}
              Box<@Tag ?> modeled();
            }
            """)
        .doTest();
  }

  @Test
  public void overrideDeclarationsShareTypeVariableBoundProof() {
    CompilationTestHelper.newInstance(OverrideBoundChecker.class, getClass())
        .addSourceLines(
            "Test.java",
            """
            import java.util.List;
            import org.jspecify.annotations.NullMarked;
            @NullMarked
            interface Test<T> {
              List<T> first();
              List<T> second();
              @org.jspecify.annotations.NullUnmarked
              interface Legacy<U extends List<String>, V extends List<?> & Runnable> {}
            }
            """)
        .doTest();
  }

  @Test
  public void sharedGenericDiamondReusesEquivalentParameterizations() {
    StringBuilder source =
        new StringBuilder(
            """
            import java.util.List;
            interface Root<T> {}
            interface Left0<T> extends Root<List<T>> {}
            interface Right0<T> extends Root<List<T>> {}
            """);
    for (int level = 1; level <= 5; level++) {
      source.append(
          """
          interface Left%d<T> extends Left%d<T>, Right%d<T> {}
          interface Right%d<T> extends Left%d<T>, Right%d<T> {}
          """
              .formatted(level, level - 1, level - 1, level, level - 1, level - 1));
    }
    source.append(
        """
        interface Unrelated<T> {}
        interface Raw extends Root {}
        interface Test extends Left5<String>, Right5<String>, Unrelated<String> {}
        """);
    CompilationTestHelper.newInstance(OverrideSupertypeChecker.class, getClass())
        .addSourceLines("Test.java", source.toString())
        .doTest();
  }

  @Test
  public void inheritedViewsRetainDistinctCaptureAndIntersectionBounds() {
    CompilationTestHelper.newInstance(CompoundArgumentChecker.class, getClass())
        .addSourceLines(
            "Test.java",
            """
            interface Root<T> {}
            interface Left extends Root<Object> {}
            interface Right extends Root<Object> {}
            interface Test<T extends Runnable & AutoCloseable> extends Left, Right {
              Root<?> captured();
            }
            """)
        .doTest();
  }

  /** Supplies javac types that cannot be written directly in an extends clause. */
  @BugPattern(summary = "Checks inherited views with shared symbols", severity = SUGGESTION)
  public static final class CompoundArgumentChecker extends BugChecker
      implements BugChecker.MethodTreeMatcher {
    private final Config config =
        new NullAway(ErrorProneFlags.fromMap(Map.of("NullAway:OnlyNullMarked", "true")))
            .getConfig();

    @Override
    public Description matchMethod(MethodTree tree, VisitorState state) {
      var method = ASTHelpers.getSymbol(tree);
      var site = (Type.ClassType) method.owner.type;
      var root = (Symbol.ClassSymbol) method.getReturnType().tsym;
      Type nullable = GenericsChecks.getSyntheticNullableAnnotType(state);
      Type capturedRoot = state.getTypes().capture(method.getReturnType());
      var capture = (Type.CapturedType) capturedRoot.getTypeArguments().head;
      var copy = TypeSubstitutionUtils.replaceCapturedTypeWildcard(capture, capture.wildcard);
      copy.setUpperBound(TypeSubstitutionUtils.typeWithAnnot(capture.getUpperBound(), nullable));
      checkViews(site, root, state, capture, copy);

      var intersection = (Type.IntersectionClassType) site.getTypeArguments().head.getUpperBound();
      List<Type> components = intersection.getComponents();
      Type last = TypeSubstitutionUtils.typeWithAnnot(components.last(), nullable);
      var projected =
          TypeSubstitutionUtils.rebuildIntersection(
              intersection, components.take(components.size() - 1).append(last));
      checkViews(site, root, state, intersection, projected);
      return NO_MATCH;
    }

    /** Applies each argument to one inheritance path and checks that both views survive. */
    private void checkViews(
        Type.ClassType site,
        Symbol.ClassSymbol root,
        VisitorState state,
        Type original,
        Type projected) {
      var views =
          ClassDeclarationNullnessAnnotUtils.getDistinctAnnotatedSupertypes(
              site,
              root,
              state.getTypes(),
              config,
              (owner, clause) -> {
                if (!clause.tsym.equals(root)) {
                  return clause;
                }
                Type argument = owner.getSimpleName().contentEquals("Left") ? original : projected;
                return new Type.ClassType(clause.getEnclosingType(), List.of(argument), root);
              });
      assertWithMessage("views of %s and %s", original, projected).that(views).hasSize(2);
    }
  }

  @Test(timeout = 30_000)
  public void sharesRepeatedTypeArgumentsWithinOneParameterization() {
    CompilationTestHelper.newInstance(SharedArgumentChecker.class, getClass())
        .addSourceLines(
            "Test.java",
            """
            interface Pair<L, R> {}
            interface Root<T> {}
            class Test { Root<Pair<String, String>> site; }
            """)
        .doTest();
  }

  /** Counts reads of a class's arguments without modifying the type javac attributed. */
  private static final class CountingClassType extends Type.ClassType {
    private int reads;

    CountingClassType(Type original) {
      super(original.getEnclosingType(), original.getTypeArguments(), original.tsym);
    }

    @Override
    public List<Type> getTypeArguments() {
      reads++;
      return super.getTypeArguments();
    }
  }

  /** Builds a shared argument graph without making javac expand its source representation. */
  @BugPattern(summary = "Checks traversal of shared type arguments", severity = SUGGESTION)
  public static final class SharedArgumentChecker extends BugChecker
      implements BugChecker.VariableTreeMatcher {
    private final Config config =
        new NullAway(ErrorProneFlags.fromMap(Map.of("NullAway:OnlyNullMarked", "true")))
            .getConfig();

    @Override
    public Description matchVariable(VariableTree tree, VisitorState state) {
      Type site = ASTHelpers.getSymbol(tree).type;
      Type pair = site.getTypeArguments().head;
      // Each level doubles the number of paths to the same leaf.
      var leaf = new CountingClassType(pair);
      Type shared = leaf;
      for (int i = 0; i < 12; i++) {
        shared = new Type.ClassType(pair.getEnclosingType(), List.of(shared, shared), pair.tsym);
      }
      var root = new Type.ClassType(site.getEnclosingType(), List.of(shared), site.tsym);
      var views =
          ClassDeclarationNullnessAnnotUtils.getDistinctAnnotatedSupertypes(
              root,
              (Symbol.ClassSymbol) site.tsym,
              state.getTypes(),
              config,
              (owner, type) -> type);
      assertThat(views).containsExactly(root);
      assertThat(leaf.reads).isAtMost(2);
      return NO_MATCH;
    }
  }

  /** Counts inheritance-edge preparation independently of javac's own inheritance validation. */
  @BugPattern(summary = "Checks reuse of parameterized inheritance paths", severity = SUGGESTION)
  public static final class OverrideSupertypeChecker extends BugChecker
      implements BugChecker.ClassTreeMatcher {
    private static final Supplier<Symbol> ROOT =
        VisitorState.memoize(state -> state.getSymbolFromString("Root"));
    private final Config config =
        new NullAway(ErrorProneFlags.fromMap(Map.of("NullAway:OnlyNullMarked", "true")))
            .getConfig();

    @Override
    public Description matchClass(ClassTree tree, VisitorState state) {
      boolean raw = tree.getSimpleName().contentEquals("Raw");
      if (!raw && !tree.getSimpleName().contentEquals("Test")) {
        return NO_MATCH;
      }
      var root = (Symbol.ClassSymbol) ROOT.get(state);
      var site = (Type.ClassType) ASTHelpers.getSymbol(tree).type;
      int[] preparations = {0};
      var views =
          ClassDeclarationNullnessAnnotUtils.getDistinctAnnotatedSupertypes(
              site,
              root,
              state.getTypes(),
              config,
              (declaringClass, directSupertype) -> {
                assertThat(directSupertype.tsym.getSimpleName().toString())
                    .isNotEqualTo("Unrelated");
                preparations[0]++;
                return directSupertype;
              });
      assertThat(views).hasSize(raw ? 0 : 1);
      assertThat(preparations[0]).isLessThan(40);
      return NO_MATCH;
    }
  }

  /**
   * Observes bound model lookups while preparing distinct declarations that use the same formal.
   */
  @BugPattern(summary = "Checks reuse of an override bound proof", severity = SUGGESTION)
  public static final class OverrideBoundChecker extends BugChecker
      implements BugChecker.ClassTreeMatcher {
    private final Config config =
        new NullAway(ErrorProneFlags.fromMap(Map.of("NullAway:OnlyNullMarked", "true")))
            .getConfig();
    private int boundLookups;

    @Override
    public Description matchClass(ClassTree tree, VisitorState state) {
      if (tree.getSimpleName().contentEquals("Legacy")) {
        var formal = (Type.TypeVar) ASTHelpers.getSymbol(tree).type.getTypeArguments().head;
        var copy = new Type.TypeVar(formal.tsym, formal.getUpperBound(), formal.getLowerBound());
        Handler handler = new Handler() {};
        Type bound = UnspecifiedNullness.prepareUpperBound(formal, state, config, handler);
        assertWithMessage("Prepared bound of %s: %s", formal, bound)
            .that(UnspecifiedNullness.isUnspecified(bound.getTypeArguments().head))
            .isTrue();
        assertThat(UnspecifiedNullness.prepareUpperBound(copy, state, config, handler))
            .isSameInstanceAs(bound);
        var intersection = (Type.TypeVar) ASTHelpers.getSymbol(tree).type.getTypeArguments().last();
        // A fresh wildcard in each comparison would invalidate recursive containment checks.
        assertThat(UnspecifiedNullness.prepareUpperBound(intersection, state, config, handler))
            .isSameInstanceAs(intersection.getUpperBound());
        // Only a bound visible in the message should affect how the other arguments are printed.
        var bare = new Type.WildcardType(bound, BoundKind.UNBOUND, state.getSymtab().boundClass);
        assertWithMessage("hidden implicit bound %s of %s", bound, bare)
            .that(UnspecifiedNullness.hasUnspecifiedComponent(bare))
            .isFalse();
        for (BoundKind kind : List.of(BoundKind.EXTENDS, BoundKind.SUPER)) {
          var wildcard = new Type.WildcardType(bound, kind, state.getSymtab().boundClass);
          assertWithMessage("visible bound of %s", wildcard)
              .that(UnspecifiedNullness.hasUnspecifiedComponent(wildcard))
              .isTrue();
        }
        return NO_MATCH;
      }
      Handler handler =
          new Handler() {
            @Override
            public boolean onOverrideClassTypeVariableUpperBound(String className, int index) {
              boundLookups++;
              return true;
            }
          };
      for (var member : tree.getMembers()) {
        if (member instanceof MethodTree method) {
          Type prepared =
              UnspecifiedNullness.prepareMethodType(
                  ASTHelpers.getSymbol(method), state, config, handler);
          assertWithMessage("Prepared type of %s: %s", method.getName(), prepared)
              .that(
                  GenericsUtils.isAnnotatedAsNonNull(
                      prepared.getReturnType().getTypeArguments().head, config))
              .isFalse();
        }
      }
      assertThat(boundLookups).isEqualTo(1);
      return NO_MATCH;
    }
  }

  /**
   * Checks how declarations with unspecified nullness are prepared and reused. The class {@code
   * Clauses} checks marking and reuse of supertype clauses. Methods whose names start with {@code
   * root} check that the return type's root stays unmarked. The method {@code reused} checks reuse
   * of a prepared method signature.
   *
   * <p>Every other method exercises library models on a bare wildcard in an unmarked signature. Use
   * a return type like {@code Box<?>} with {@code Box<T extends List<String>>}. The first argument
   * must be a bare wildcard whose formal bound has exactly one type argument, so the checker can
   * test both a valid and an invalid path into that bound.
   */
  @BugPattern(summary = "Checks unspecified declaration nullness", severity = SUGGESTION)
  public static final class UnspecifiedDeclarationChecker extends BugChecker
      implements BugChecker.MethodTreeMatcher, BugChecker.ClassTreeMatcher {
    private final NullAway nullAway =
        new NullAway(ErrorProneFlags.fromMap(Map.of("NullAway:OnlyNullMarked", "true")));
    private final Config config = nullAway.getConfig();

    @Override
    public Description matchClass(ClassTree tree, VisitorState state) {
      if (tree.getSimpleName().contentEquals("Clauses")) {
        Symbol.ClassSymbol declaringClass = ASTHelpers.getSymbol(tree);
        for (Type clause : declaringClass.getInterfaces()) {
          Type marked =
              UnspecifiedNullness.prepareSupertype(
                  declaringClass, clause, state, config, nullAway.getHandler());
          Type copy =
              new Type.ClassType(clause.getEnclosingType(), clause.getTypeArguments(), clause.tsym);
          assertThat(marked.tsym).isSameInstanceAs(clause.tsym);
          assertThat(UnspecifiedNullness.isUnspecified(marked.getTypeArguments().head)).isTrue();
          assertThat(
                  UnspecifiedNullness.prepareSupertype(
                      declaringClass, copy, state, config, nullAway.getHandler()))
              .isSameInstanceAs(marked);
        }
      }
      return NO_MATCH;
    }

    @Override
    public Description matchMethod(MethodTree tree, VisitorState state) {
      Symbol.MethodSymbol method = ASTHelpers.getSymbol(tree);
      Type declaration = method.type;
      Type first =
          UnspecifiedNullness.prepareMethodType(method, state, config, nullAway.getHandler());
      Type returnType = first.getReturnType();
      if (tree.getName().toString().startsWith("root")) {
        assertWithMessage("nullness at the root of %s", tree.getName())
            .that(UnspecifiedNullness.isUnspecified(returnType))
            .isFalse();
        if (!(returnType instanceof Type.ArrayType)) {
          assertThat(first).isSameInstanceAs(declaration);
        }
        return NO_MATCH;
      }
      assertWithMessage(
              "marker on the first argument of %s returned by %s", returnType, tree.getName())
          .that(UnspecifiedNullness.isUnspecified(returnType.getTypeArguments().head))
          .isTrue();
      if (tree.getName().contentEquals("reused")) {
        assertThat(
                UnspecifiedNullness.prepareMethodType(method, state, config, nullAway.getHandler()))
            .isSameInstanceAs(first);
      } else {
        checkModeledWildcard(returnType, declaration.getReturnType(), state);
      }
      return NO_MATCH;
    }

    /**
     * Checks that a library model displaces the unspecified nullness marker only where it applies.
     */
    private void checkModeledWildcard(
        Type returnType, Type originalReturnType, VisitorState state) {
      TypePathEntry typeArgument = new TypePathEntry(TYPE_ARGUMENT, 0);
      TypePathEntry wildcardBound = new TypePathEntry(WILDCARD_BOUND, 0);
      Type nullable = GenericsChecks.getSyntheticNullableAnnotType(state);
      Type.WildcardType originalWildcard =
          (Type.WildcardType) originalReturnType.getTypeArguments().head;
      Type.WildcardType markedWildcard = (Type.WildcardType) returnType.getTypeArguments().head;
      Type.WildcardType copiedWildcard =
          TypeSubstitutionUtils.replaceImplicitWildcardUpperBound(
              markedWildcard, markedWildcard.bound, originalWildcard.bound.getUpperBound());
      assertWithMessage("marker after replacing the implicit upper bound of %s", markedWildcard)
          .that(UnspecifiedNullness.isUnspecified(copiedWildcard))
          .isTrue();
      Type.WildcardType explicitWildcard =
          new Type.WildcardType(
              originalWildcard.bound.getUpperBound(), BoundKind.EXTENDS, originalWildcard.tsym);
      Type.WildcardType restoredWildcard =
          (Type.WildcardType)
              TypeSubstitutionUtils.restoreExplicitNullabilityAnnotations(
                  markedWildcard, explicitWildcard, state.getTypes(), config);
      assertWithMessage("marker after restoring %s onto %s", markedWildcard, explicitWildcard)
          .that(UnspecifiedNullness.isUnspecified(restoredWildcard.getExtendsBound()))
          .isTrue();
      for (ImmutableList<TypePathEntry> path :
          ImmutableList.of(
              ImmutableList.of(typeArgument), ImmutableList.of(typeArgument, wildcardBound))) {
        Type modeled = NestedTypePathUpdater.addAnnotation(returnType, path, nullable);
        Type.WildcardType wildcard = (Type.WildcardType) modeled.getTypeArguments().head;
        assertWithMessage("marker on %s after applying a model at %s", wildcard, path)
            .that(UnspecifiedNullness.isUnspecified(wildcard))
            .isFalse();
        assertWithMessage("nullable upper bound of %s after applying a model at %s", wildcard, path)
            .that(GenericsUtils.isAnnotatedAsNullable(wildcard.bound.getUpperBound(), config))
            .isTrue();
        assertThat(wildcard.getAnnotationMirrors())
            .containsExactlyElementsIn(originalWildcard.getAnnotationMirrors());
      }
      Type unchanged =
          NestedTypePathUpdater.addAnnotation(
              returnType,
              ImmutableList.of(typeArgument, wildcardBound, new TypePathEntry(TYPE_ARGUMENT, 1)),
              nullable);
      assertThat(unchanged).isSameInstanceAs(returnType);
      Type modeledNested =
          NestedTypePathUpdater.addAnnotation(
              returnType, ImmutableList.of(typeArgument, wildcardBound, typeArgument), nullable);
      assertWithMessage("marker after modeling a nested type argument of %s", returnType)
          .that(UnspecifiedNullness.isUnspecified(modeledNested.getTypeArguments().head))
          .isTrue();
      Type captured = state.getTypes().capture(returnType);
      Type modeledCapture =
          NestedTypePathUpdater.addAnnotation(captured, ImmutableList.of(typeArgument), nullable);
      Type.CapturedType capture = (Type.CapturedType) modeledCapture.getTypeArguments().head;
      assertWithMessage("wildcard marker after modeling the capture in %s", captured)
          .that(UnspecifiedNullness.isUnspecified(capture.wildcard))
          .isFalse();
      assertWithMessage("nullable upper bound after modeling the capture in %s", captured)
          .that(GenericsUtils.isAnnotatedAsNullable(capture.getUpperBound(), config))
          .isTrue();
    }
  }

  @Test
  public void unchangedFormalBoundNeedsOnlyOneRestoration() {
    CompilationTestHelper.newInstance(BoundWorkChecker.class, getClass())
        .addSourceLines(
            "Test.java",
            """
            import java.util.List;
            import org.jspecify.annotations.NullMarked;
            @NullMarked
            interface Test<T extends List<String>> {
              Test<?> captured();
            }
            """)
        .doTest();
  }

  /** Compares the work to restore a plain bound in an override and an ordinary assignment. */
  @BugPattern(summary = "Checks repeated traversal of wildcard bounds", severity = SUGGESTION)
  public static final class BoundWorkChecker extends BugChecker
      implements BugChecker.MethodTreeMatcher {
    private final NullAway nullAway =
        new NullAway(ErrorProneFlags.fromMap(Map.of("NullAway:OnlyNullMarked", "true")));

    @Override
    public Description matchMethod(MethodTree tree, VisitorState state) {
      Type result = ASTHelpers.getSymbol(tree).getReturnType();
      var captured = (Type.ClassType) state.getTypes().capture(result);
      var argument = (Type.CapturedType) captured.getTypeArguments().head;
      var bound = new CountingClassType(argument.getUpperBound());
      argument.setUpperBound(bound);
      GenericsUtils.effectiveUpperBoundsForTypeArguments(
          captured, state, nullAway.getConfig(), nullAway.getHandler(), false);
      int ordinaryReads = bound.reads;
      bound.reads = 0;
      var bounds =
          GenericsUtils.effectiveUpperBoundsForTypeArguments(
              captured, state, nullAway.getConfig(), nullAway.getHandler(), true);
      assertThat(bounds).containsExactly(bound);
      assertThat(bound.reads).isAtMost(ordinaryReads);
      return NO_MATCH;
    }
  }

  @Test
  public void contextualBoundsRetainQualifiersAndFillMissingArguments() {
    CompilationTestHelper.newInstance(ContextualBoundChecker.class, getClass())
        .addSourceLines(
            "Test.java",
            """
            import org.jspecify.annotations.*;
            interface Tuple<A, B, C> {}
            @NullMarked
            interface Test<T extends @Nullable Tuple<@NonNull String, @Nullable String, @Nullable String>> {
              @NonNull Tuple<@Nullable String, @NonNull String, String> marked(Test<?> input);
              @NullUnmarked
              Tuple<@Nullable String, @NonNull String, String> unmarked();
            }
            """)
        .doTest();
  }

  /** Checks how concrete components of a formal bound combine with the captured type. */
  @BugPattern(summary = "Checks contextual upper bounds", severity = SUGGESTION)
  public static final class ContextualBoundChecker extends BugChecker
      implements BugChecker.MethodTreeMatcher {
    private final NullAway nullAway =
        new NullAway(ErrorProneFlags.fromMap(Map.of("NullAway:OnlyNullMarked", "true")));

    @Override
    public Description matchMethod(MethodTree tree, VisitorState state) {
      Config config = nullAway.getConfig();
      Symbol.MethodSymbol method = ASTHelpers.getSymbol(tree);
      Type declared = method.owner.type.getTypeArguments().head.getUpperBound();
      Type contextual =
          UnspecifiedNullness.prepareMethodType(method, state, config, nullAway.getHandler())
              .getReturnType();
      Type restored;
      if (tree.getName().contentEquals("unmarked")) {
        restored =
            TypeSubstitutionUtils.restoreBoundNullness(
                declared, contextual, state.getTypes(), config);
        assertThat(restored.getAnnotationMirrors()).isEmpty();
      } else {
        var captured = (Type.ClassType) state.getTypes().capture(method.getParameters().head.type);
        var argument = (Type.CapturedType) captured.getTypeArguments().head;
        // A fresh capture can have a more specific root than the declaration.
        argument.setUpperBound(contextual);
        restored =
            GenericsUtils.effectiveUpperBoundsForTypeArguments(
                    captured, state, config, nullAway.getHandler(), true)
                .get(0);
        assertWithMessage("contextual root of %s", restored)
            .that(GenericsUtils.isAnnotatedAsNonNull(restored, config))
            .isTrue();
        Type unqualified =
            new Type.ClassType(
                contextual.getEnclosingType(), contextual.getTypeArguments(), contextual.tsym);
        argument.setUpperBound(unqualified);
        Type ordinary =
            GenericsUtils.effectiveUpperBoundsForTypeArguments(
                    captured, state, config, nullAway.getHandler(), false)
                .get(0);
        assertWithMessage("nested declaration annotation in %s", ordinary)
            .that(GenericsUtils.isAnnotatedAsNullable(ordinary.getTypeArguments().last(), config))
            .isTrue();
      }
      var arguments = restored.getTypeArguments();
      assertWithMessage("nullable first argument of %s", restored)
          .that(GenericsUtils.isAnnotatedAsNullable(arguments.get(0), config))
          .isTrue();
      assertWithMessage("non-null second argument of %s", restored)
          .that(GenericsUtils.isAnnotatedAsNonNull(arguments.get(1), config))
          .isTrue();
      if (tree.getName().contentEquals("unmarked")) {
        assertWithMessage("unspecified last argument of %s", restored)
            .that(UnspecifiedNullness.isUnspecified(arguments.get(2)))
            .isTrue();
      } else {
        assertWithMessage("declared last argument of %s", restored)
            .that(GenericsUtils.isAnnotatedAsNullable(arguments.get(2), config))
            .isTrue();
      }
      return NO_MATCH;
    }
  }

  @Test
  public void replaceImplicitWildcardUpperBoundDoesNotMutateFormalTypeVariable() {
    CompilationTestHelper.newInstance(TypeCopyIsolationChecker.class, getClass())
        .addSourceLines(
            "Test.java",
            """
            class Test<T> {
              Test<?> typeVarField;
            }
            """)
        .doTest();
  }

  @Test
  public void replaceCapturedTypeWildcardReturnsDetachedCapture() {
    CompilationTestHelper.newInstance(TypeCopyIsolationChecker.class, getClass())
        .addSourceLines(
            "Test.java",
            """
            class Test<T> {
              Test<?> capturedTypeField;
            }
            """)
        .doTest();
  }

  @Test
  public void annotateCapturedWildcardPreservesBoundsAndDoesNotMutateOriginalTypes() {
    CompilationTestHelper.newInstance(TypeCopyIsolationChecker.class, getClass())
        .addSourceLines(
            "Test.java",
            """
            class Test<T> {
              Test<?> capturedWildcardAnnotationField;
            }
            """)
        .doTest();
  }

  @Test
  public void cloneTypeWithMetadataReturnsDetachedMutableTypes() {
    CompilationTestHelper.newInstance(TypeCopyIsolationChecker.class, getClass())
        .addSourceLines(
            "Test.java",
            """
            class Test<T> {
              Test<?> typeVarMetadataField;
              Test<?> capturedTypeMetadataField;
            }
            """)
        .doTest();
  }

  @Test
  public void restoreWildcardAnnotationsFromImplicitUpperBound() {
    CompilationTestHelper.newInstance(TypeCopyIsolationChecker.class, getClass())
        .addSourceLines(
            "Test.java",
            """
            class Test<T extends Test<T>> {
              Test<?> wildcardAnnotationField;
            }
            """)
        .doTest();
  }

  @Test
  public void restoreWildcardAnnotationsWithoutFormalLeavesWildcardUnchanged() {
    CompilationTestHelper.newInstance(TypeCopyIsolationChecker.class, getClass())
        .addSourceLines(
            "Test.java",
            """
            class Test<T extends Test<T>> {
              Test<?> wildcardWithoutFormalField;
            }
            """)
        .doTest();
  }

  @Test
  public void restoreClassArgumentsUsesAnnotatedSupertypeOnlyWhenAvailable() {
    CompilationTestHelper.newInstance(ClassTypeRestorationChecker.class, getClass())
        .addSourceLines(
            "Test.java",
            """
            import java.util.List;
            import org.jspecify.annotations.NonNull;
            import org.jspecify.annotations.Nullable;

            interface Parent<X, Y> {}
            interface Middle<X> extends Parent<List<@Nullable X>, @NonNull String> {}
            interface Child<X> extends Middle<X> {}
            interface Swapped<X, Y> extends Parent<List<Y>, X> {}
            interface Unrelated<X, Y> {}
            interface RawChild<X> extends Parent {}

            class Inherited {
              Child<String> source;
              // BUG: Diagnostic contains: Inherited: nestedNullable=true, secondNonNull=true, inputsPreserved=true
              Parent<List<String>, String> target;
            }

            class Substituted {
              Swapped<@NonNull String, @Nullable String> source;
              // BUG: Diagnostic contains: Substituted: nestedNullable=true, secondNonNull=true, inputsPreserved=true
              Parent<List<String>, String> target;
            }

            class NoSupertype {
              Child<String> source;
              // BUG: Diagnostic contains: NoSupertype: nestedNullable=false, secondNonNull=false, inputsPreserved=true
              Unrelated<List<String>, String> target;
            }

            class RawSupertype {
              RawChild<String> source;
              // BUG: Diagnostic contains: RawSupertype: nestedNullable=false, secondNonNull=false, inputsPreserved=true
              Parent<List<String>, String> target;
            }
            """)
        .doTest();
  }

  /** Reports restored nested nullability using the fixture's source and target fields. */
  @BugPattern(summary = "Checks annotation restoration through supertypes", severity = SUGGESTION)
  public static final class ClassTypeRestorationChecker extends BugChecker
      implements BugChecker.VariableTreeMatcher {

    private static final Supplier<Name> SOURCE = VisitorState.memoize(s -> s.getName("source"));

    private final Config config =
        new NullAway(ErrorProneFlags.fromMap(Map.of("NullAway:OnlyNullMarked", "true")))
            .getConfig();

    /** Restores onto the target and reports annotations and preservation of both input types. */
    @Override
    public Description matchVariable(VariableTree tree, VisitorState state) {
      if (!tree.getName().contentEquals("target")) {
        return NO_MATCH;
      }
      Symbol.VarSymbol targetSymbol = ASTHelpers.getSymbol(tree);
      Symbol.ClassSymbol owner = (Symbol.ClassSymbol) targetSymbol.owner;
      Type source = owner.members().findFirst(SOURCE.get(state)).type;
      Type target = targetSymbol.type;
      String sourceBefore = source.toString();
      String targetBefore = target.toString();
      Type result =
          TypeSubstitutionUtils.restoreExplicitNullabilityAnnotations(
              source, target, state.getTypes(), config);
      Type nestedArgument = result.getTypeArguments().head.getTypeArguments().head;
      Type secondArgument = result.getTypeArguments().tail.head;
      return buildDescription(tree)
          .setMessage(
              owner.getSimpleName()
                  + ": nestedNullable="
                  + GenericsUtils.isAnnotatedAsNullable(nestedArgument, config)
                  + ", secondNonNull="
                  + GenericsUtils.isAnnotatedAsNonNull(secondArgument, config)
                  + ", inputsPreserved="
                  + (sourceBefore.equals(source.toString())
                      && targetBefore.equals(target.toString())))
          .build();
    }
  }

  /**
   * Checker that exercises javac type copying and annotation restoration.
   *
   * <p>The fields named {@code typeVarField} and {@code capturedTypeField} exercise the two public
   * replacement helpers. The fields named {@code typeVarMetadataField} and {@code
   * capturedTypeMetadataField} exercise the metadata-copying path used by {@link
   * TypeSubstitutionUtils#typeWithAnnot}. The fields named {@code wildcardAnnotationField} and
   * {@code wildcardWithoutFormalField} exercise annotation restoration from unbounded wildcards,
   * with and without a corresponding formal type variable. The field named {@code
   * capturedWildcardAnnotationField} checks annotation updates to captured unbounded and super
   * wildcards.
   */
  @BugPattern(
      summary = "Checks javac type copying and annotation restoration",
      severity = SUGGESTION)
  public static final class TypeCopyIsolationChecker extends BugChecker
      implements BugChecker.VariableTreeMatcher {

    private static final String TYPE_VAR_FIELD = "typeVarField";
    private static final String CAPTURED_TYPE_FIELD = "capturedTypeField";
    private static final String CAPTURED_WILDCARD_ANNOTATION_FIELD =
        "capturedWildcardAnnotationField";
    private static final String TYPE_VAR_METADATA_FIELD = "typeVarMetadataField";
    private static final String CAPTURED_TYPE_METADATA_FIELD = "capturedTypeMetadataField";
    private static final String WILDCARD_ANNOTATION_FIELD = "wildcardAnnotationField";
    private static final String WILDCARD_WITHOUT_FORMAL_FIELD = "wildcardWithoutFormalField";

    @Override
    public Description matchVariable(VariableTree tree, VisitorState state) {
      String fieldName = tree.getName().toString();
      TestTypeContext testTypeContext = createTestTypeContext(tree, state);
      switch (fieldName) {
        case TYPE_VAR_FIELD -> checkUnboundedWildcardReplacement(testTypeContext);
        case CAPTURED_TYPE_FIELD -> checkCapturedWildcardReplacement(testTypeContext, tree, state);
        case CAPTURED_WILDCARD_ANNOTATION_FIELD ->
            checkCapturedWildcardAnnotation(testTypeContext, tree, state);
        case TYPE_VAR_METADATA_FIELD -> checkTypeVariableMetadataCopy(testTypeContext);
        case CAPTURED_TYPE_METADATA_FIELD ->
            checkCapturedTypeMetadataCopy(testTypeContext, tree, state);
        case WILDCARD_ANNOTATION_FIELD ->
            checkWildcardAnnotationRestoration(testTypeContext, false, state);
        case WILDCARD_WITHOUT_FORMAL_FIELD ->
            checkWildcardAnnotationRestoration(testTypeContext, true, state);
        default -> {
          throw new RuntimeException("Unknown field name: " + fieldName);
        }
      }
      return NO_MATCH;
    }

    /**
     * Extracts the compiler types shared by the test scenarios from a synthetic {@code Test<?>}
     * field.
     */
    private static TestTypeContext createTestTypeContext(VariableTree tree, VisitorState state) {
      Type.ClassType fieldType = (Type.ClassType) ASTHelpers.getType(tree);
      Type.WildcardType sourceWildcard = (Type.WildcardType) fieldType.getTypeArguments().head;
      Type.TypeVar formalTypeVariable = (Type.TypeVar) fieldType.tsym.type.getTypeArguments().head;
      Type originalUpperBound = formalTypeVariable.getUpperBound();
      Type nullableAnnotationType = GenericsChecks.getSyntheticNullableAnnotType(state);
      Type updatedUpperBound =
          TypeSubstitutionUtils.typeWithAnnot(originalUpperBound, nullableAnnotationType);
      Type.WildcardType unboundedWildcard =
          new Type.WildcardType(
              sourceWildcard.type, BoundKind.UNBOUND, sourceWildcard.tsym, formalTypeVariable);
      return new TestTypeContext(
          sourceWildcard,
          formalTypeVariable,
          originalUpperBound,
          updatedUpperBound,
          nullableAnnotationType,
          unboundedWildcard);
    }

    /**
     * Checks that replacing an implicit unbounded-wildcard bound copies its formal type variable.
     */
    private static void checkUnboundedWildcardReplacement(TestTypeContext context) {
      Type.WildcardType updatedWildcard =
          TypeSubstitutionUtils.replaceImplicitWildcardUpperBound(
              context.unboundedWildcard(),
              context.formalTypeVariable(),
              context.updatedUpperBound());
      assertThat(context.formalTypeVariable().getUpperBound())
          .isSameInstanceAs(context.originalUpperBound());
      assertThat(updatedWildcard).isNotSameInstanceAs(context.unboundedWildcard());
      assertThat(updatedWildcard.bound).isNotSameInstanceAs(context.formalTypeVariable());
      assertThat(updatedWildcard.bound.tsym).isSameInstanceAs(context.formalTypeVariable().tsym);
      assertThat(updatedWildcard.bound.lower).isSameInstanceAs(context.formalTypeVariable().lower);
      assertThat(updatedWildcard.bound.getUpperBound())
          .isSameInstanceAs(context.updatedUpperBound());
    }

    /**
     * Checks that annotating a captured implicit upper bound preserves its lower bound and returns
     * detached copies, whether or not javac records a corresponding formal type variable.
     */
    private static void checkCapturedWildcardAnnotation(
        TestTypeContext context, VariableTree tree, VisitorState state) {
      for (BoundKind kind : ImmutableList.of(BoundKind.UNBOUND, BoundKind.SUPER)) {
        for (boolean missingFormal : ImmutableList.of(false, true)) {
          for (Type annotationType :
              ImmutableList.of(
                  context.nullableAnnotationType(),
                  GenericsChecks.getSyntheticNonNullAnnotType(state))) {
            var assertions =
                assertWithMessage(
                    "kind=%s, missingFormal=%s, annotation=%s",
                    kind, missingFormal, annotationType);
            Type lowerBound =
                kind == BoundKind.SUPER ? state.getSymtab().stringType : state.getSymtab().botType;
            Type.WildcardType wildcard =
                new Type.WildcardType(
                    kind == BoundKind.SUPER ? lowerBound : context.sourceWildcard().type,
                    kind,
                    context.sourceWildcard().tsym,
                    missingFormal ? null : context.formalTypeVariable());
            Type.CapturedType capture =
                new Type.CapturedType(
                    context.formalTypeVariable().tsym.name,
                    ASTHelpers.getSymbol(tree),
                    context.originalUpperBound(),
                    lowerBound,
                    wildcard);
            Type.CapturedType updated =
                (Type.CapturedType)
                    NestedTypePathUpdater.addAnnotation(
                        capture, ImmutableList.of(), annotationType);
            assertions.that(updated).isNotSameInstanceAs(capture);
            assertions.that(updated.lower).isSameInstanceAs(lowerBound);
            assertions.that(updated.wildcard).isNotSameInstanceAs(wildcard);
            assertions.that(updated.wildcard.kind).isEqualTo(kind);
            assertions.that(updated.wildcard.type).isSameInstanceAs(wildcard.type);
            assertions
                .that(updated.getUpperBound().getAnnotationMirrors().head.type)
                .isSameInstanceAs(annotationType);
            assertions
                .that(updated.wildcard.bound.getUpperBound().getAnnotationMirrors().head.type)
                .isSameInstanceAs(annotationType);

            // Metadata wrappers can delegate mutations to compiler-owned types. Exercise both
            // copied bounds to ensure that neither can mutate the original capture or formal.
            updated.setUpperBound(state.getSymtab().stringType);
            updated.wildcard.bound.setUpperBound(state.getSymtab().stringType);
            assertions.that(capture.getUpperBound()).isSameInstanceAs(context.originalUpperBound());
            assertions.that(capture.wildcard).isSameInstanceAs(wildcard);
            assertions
                .that(wildcard.bound)
                .isSameInstanceAs(missingFormal ? null : context.formalTypeVariable());
            assertions
                .that(context.formalTypeVariable().getUpperBound())
                .isSameInstanceAs(context.originalUpperBound());
            assertions.that(context.originalUpperBound().getAnnotationMirrors()).isEmpty();
          }
        }
      }
    }

    /** Checks that adding metadata to a type variable does not share its mutable upper bound. */
    private static void checkTypeVariableMetadataCopy(TestTypeContext context) {
      Type.TypeVar updatedTypeVariable =
          (Type.TypeVar)
              TypeSubstitutionUtils.typeWithAnnot(
                  context.formalTypeVariable(), context.nullableAnnotationType());
      updatedTypeVariable.setUpperBound(context.updatedUpperBound());
      assertThat(context.formalTypeVariable().getUpperBound())
          .isSameInstanceAs(context.originalUpperBound());
      assertThat(updatedTypeVariable.getUpperBound()).isSameInstanceAs(context.updatedUpperBound());
      assertThat(updatedTypeVariable.baseType())
          .isSameInstanceAs(context.formalTypeVariable().baseType());
      assertThat(context.formalTypeVariable().getAnnotationMirrors()).isEmpty();
      assertThat(updatedTypeVariable.getAnnotationMirrors()).isNotEmpty();
    }

    /**
     * Checks that an extends wildcard receives annotations from an unbounded wildcard's implicit
     * upper bound, leaving compiler-owned types intact. Without a formal, restoration is skipped.
     */
    private static void checkWildcardAnnotationRestoration(
        TestTypeContext context, boolean missingFormal, VisitorState state) {
      Config config =
          new NullAway(
                  ErrorProneFlags.fromMap(
                      Map.of(
                          "NullAway:OnlyNullMarked", "true",
                          "NullAway:JSpecifyMode", "true",
                          "NullAway:HandleWildcardGenerics", "true")))
              .getConfig();
      Type.TypeVar annotatedFormal =
          TypeMetadataBuilder.TYPE_METADATA_BUILDER.createDetachedTypeVar(
              context.formalTypeVariable(), context.updatedUpperBound());
      Type.WildcardType source =
          new Type.WildcardType(
              context.sourceWildcard().type,
              BoundKind.UNBOUND,
              context.sourceWildcard().tsym,
              missingFormal ? null : annotatedFormal);
      Type.WildcardType target =
          new Type.WildcardType(
              context.originalUpperBound(), BoundKind.EXTENDS, context.sourceWildcard().tsym);
      Type.WildcardType restored =
          (Type.WildcardType)
              TypeSubstitutionUtils.restoreExplicitNullabilityAnnotations(
                  source, target, state.getTypes(), config);
      if (missingFormal) {
        assertThat(restored).isSameInstanceAs(target);
      } else {
        assertThat(restored).isNotSameInstanceAs(target);
        assertThat(restored.type.getAnnotationMirrors()).hasSize(1);
        assertThat(restored.type.getAnnotationMirrors().head.type)
            .isSameInstanceAs(context.nullableAnnotationType());
      }
      assertThat(target.type.getAnnotationMirrors()).isEmpty();
      assertThat(annotatedFormal.getUpperBound()).isSameInstanceAs(context.updatedUpperBound());
      assertThat(context.formalTypeVariable().getUpperBound())
          .isSameInstanceAs(context.originalUpperBound());
    }

    /** Checks that replacing a capture's backing wildcard returns a fully detached capture. */
    private static void checkCapturedWildcardReplacement(
        TestTypeContext context, VariableTree tree, VisitorState state) {
      Type.CapturedType capturedType = createCapturedType(context, tree, state);
      Type.WildcardType replacementWildcard =
          new Type.WildcardType(
              context.updatedUpperBound(), BoundKind.EXTENDS, context.sourceWildcard().tsym);
      Type.CapturedType updatedCapture =
          TypeSubstitutionUtils.replaceCapturedTypeWildcard(capturedType, replacementWildcard);
      assertThat(updatedCapture).isNotSameInstanceAs(capturedType);
      assertThat(updatedCapture.tsym).isSameInstanceAs(capturedType.tsym);
      assertThat(updatedCapture.lower).isSameInstanceAs(capturedType.lower);
      assertThat(capturedType.wildcard).isSameInstanceAs(context.unboundedWildcard());
      assertThat(updatedCapture.wildcard).isSameInstanceAs(replacementWildcard);

      // A javac metadata clone delegates this setter to the original capture. Mutating the
      // replacement therefore proves that it is a genuinely detached object, not such a clone.
      updatedCapture.setUpperBound(context.updatedUpperBound());
      assertThat(capturedType.getUpperBound()).isSameInstanceAs(context.originalUpperBound());
      assertThat(updatedCapture.getUpperBound()).isSameInstanceAs(context.updatedUpperBound());
    }

    /** Checks that adding metadata to a capture does not share its mutable upper bound. */
    private static void checkCapturedTypeMetadataCopy(
        TestTypeContext context, VariableTree tree, VisitorState state) {
      Type.CapturedType capturedType = createCapturedType(context, tree, state);
      Type.CapturedType updatedCapture =
          (Type.CapturedType)
              TypeSubstitutionUtils.typeWithAnnot(capturedType, context.nullableAnnotationType());
      updatedCapture.setUpperBound(context.updatedUpperBound());
      assertThat(capturedType.getUpperBound()).isSameInstanceAs(context.originalUpperBound());
      assertThat(updatedCapture.getUpperBound()).isSameInstanceAs(context.updatedUpperBound());
      assertThat(updatedCapture.baseType()).isSameInstanceAs(capturedType.baseType());
      assertThat(capturedType.getAnnotationMirrors()).isEmpty();
      assertThat(updatedCapture.getAnnotationMirrors()).isNotEmpty();
    }

    /** Creates the synthetic captured type used by both capture-copy scenarios. */
    private static Type.CapturedType createCapturedType(
        TestTypeContext context, VariableTree tree, VisitorState state) {
      Symbol owner = ASTHelpers.getSymbol(tree);
      return new Type.CapturedType(
          context.formalTypeVariable().tsym.name,
          owner,
          context.originalUpperBound(),
          state.getSymtab().botType,
          context.unboundedWildcard());
    }

    /** Compiler types derived from one synthetic field and shared by a single test scenario. */
    private record TestTypeContext(
        Type.WildcardType sourceWildcard,
        Type.TypeVar formalTypeVariable,
        Type originalUpperBound,
        Type updatedUpperBound,
        Type nullableAnnotationType,
        Type.WildcardType unboundedWildcard) {}
  }
}
