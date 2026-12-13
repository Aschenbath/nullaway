package com.uber.nullaway.generics;

import static com.google.common.truth.Truth.assertThat;
import static com.google.errorprone.BugPattern.SeverityLevel.SUGGESTION;
import static com.google.errorprone.matchers.Description.NO_MATCH;

import com.google.errorprone.BugPattern;
import com.google.errorprone.CompilationTestHelper;
import com.google.errorprone.VisitorState;
import com.google.errorprone.bugpatterns.BugChecker;
import com.google.errorprone.matchers.Description;
import com.google.errorprone.util.ASTHelpers;
import com.sun.source.tree.CompilationUnitTree;
import com.sun.source.tree.MethodInvocationTree;
import com.sun.source.tree.MethodTree;
import com.sun.source.util.TreePath;
import com.sun.source.util.TreePathScanner;
import com.sun.tools.javac.code.Symbol;
import com.sun.tools.javac.code.Type;
import com.uber.nullaway.NullAway;
import com.uber.nullaway.Nullness;
import com.uber.nullaway.handlers.Handler;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.atomic.AtomicInteger;
import org.jspecify.annotations.Nullable;
import org.junit.Test;

/**
 * Checks that failed inference problems are reused without repeating nested constraint generation.
 */
public class InferenceResultCacheTests {

  @Test
  public void failuresReuseVisitedCallsWithoutRepeatingInference() {
    CompilationTestHelper.newInstance(FailureReuseChecker.class, getClass())
        .setArgs(
            JSpecifyJavacConfig.withJSpecifyModeArgs(
                List.of("-XepOpt:NullAway:OnlyNullMarked=true")))
        .addSourceLines(
            "Test.java",
            """
            import java.util.ArrayList;
            import java.util.List;
            import org.jspecify.annotations.NullMarked;
            import org.jspecify.annotations.Nullable;
            @NullMarked class Test {
              static class NullableStrings extends ArrayList<@Nullable String> {}
              static <T extends @Nullable Object> T id(T value) { return value; }
              static <T extends List<String>> T requireClean(T value) { return value; }
              static <T> T first(T first, T second) { return first; }
              void nestedBoundFailure(NullableStrings value) {
                // BUG: Diagnostic contains: inferred type for T
                requireClean(id(id(value)));
              }
              void rootFailureAfterNestedCalls(@Nullable String value) {
                // BUG: Diagnostic contains: inference failure
                first(id(id(value)), value);
              }
              void failureBeforeNestedCalls(@Nullable String value) {
                // BUG: Diagnostic contains: inference failure
                first(null, id(value));
              }
              void partialAfterNestedCalls(List<String> clean, List<@Nullable String> nullable) {
                first(id(id(clean)), nullable);
              }
            }
            """)
        .doTest();
  }

  /**
   * Counts generic executable modeling while repeatedly querying a failed problem and its sites.
   */
  @SuppressWarnings("BugPatternNaming") // Internal inference reports use NullAway's name.
  @BugPattern(name = "NullAway", summary = "Checks failure reuse", severity = SUGGESTION)
  public static final class FailureReuseChecker extends BugChecker
      implements BugChecker.CompilationUnitTreeMatcher, BugChecker.MethodTreeMatcher {

    private @Nullable NullAway analysis;

    /** Initializes the analysis and its dataflow handlers before any fixture method is queried. */
    @Override
    public Description matchCompilationUnit(CompilationUnitTree tree, VisitorState state) {
      NullAway initializedAnalysis = new NullAway(state.errorProneOptions().getFlags());
      analysis = initializedAnalysis;
      return initializedAnalysis.matchCompilationUnit(tree, state);
    }

    @Override
    public Description matchMethod(MethodTree tree, VisitorState state) {
      if (!tree.getName().contentEquals("nestedBoundFailure")
          && !tree.getName().contentEquals("rootFailureAfterNestedCalls")
          && !tree.getName().contentEquals("failureBeforeNestedCalls")
          && !tree.getName().contentEquals("partialAfterNestedCalls")) {
        return NO_MATCH;
      }
      NullAway analysis = Objects.requireNonNull(this.analysis);
      AtomicInteger nestedExecutables = new AtomicInteger();
      Handler handler =
          new Handler() {
            @Override
            public Type.MethodType onOverrideMethodType(
                Symbol.MethodSymbol method,
                Type.MethodType methodType,
                VisitorState state,
                @Nullable MethodInvocationTree invocation) {
              if (method.getSimpleName().contentEquals("id")
                  && methodType.getReturnType() instanceof Type.TypeVar) {
                nestedExecutables.incrementAndGet();
              }
              return methodType;
            }
          };
      GenericsChecks checks = new GenericsChecks(analysis, analysis.getConfig(), handler);
      List<TreePath> calls = new ArrayList<>();
      new TreePathScanner<@Nullable Void, @Nullable Void>() {
        @Override
        public @Nullable Void visitMethodInvocation(
            MethodInvocationTree call, @Nullable Void unused) {
          calls.add(getCurrentPath());
          return super.visitMethodInvocation(call, null);
        }
      }.scan(state.getPath(), null);
      boolean stoppedBeforeNestedCall = tree.getName().contentEquals("failureBeforeNestedCalls");
      assertThat(calls).hasSize(stoppedBeforeNestedCall ? 2 : 3);
      queryCall(checks, calls.get(0), state);
      if (stoppedBeforeNestedCall) {
        assertThat(nestedExecutables.get()).isEqualTo(0);
        assertThat(queryCall(checks, calls.get(1), state)).isEqualTo(Nullness.NULLABLE);
      }
      int firstInferenceWork = nestedExecutables.get();
      assertThat(firstInferenceWork).isGreaterThan(0);
      for (int repeat = 0; repeat < 3; repeat++) {
        for (TreePath path : calls) {
          queryCall(checks, path, state);
        }
      }
      assertThat(nestedExecutables.get()).isEqualTo(firstInferenceWork);
      return NO_MATCH;
    }

    /** Requests non-dataflow return inference, as the ordinary invocation checks do. */
    private static Nullness queryCall(GenericsChecks checks, TreePath path, VisitorState state) {
      MethodInvocationTree call = (MethodInvocationTree) path.getLeaf();
      return checks.getGenericReturnNullnessAtInvocation(
          ASTHelpers.getSymbol(call), call, path, state.withPath(path), false);
    }
  }
}
