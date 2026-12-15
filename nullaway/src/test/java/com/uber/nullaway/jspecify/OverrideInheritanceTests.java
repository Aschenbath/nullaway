package com.uber.nullaway.jspecify;

import com.uber.nullaway.NullAwayTestsBase;
import com.uber.nullaway.generics.JSpecifyJavacConfig;
import java.util.List;
import org.junit.Test;

/** Tests nullness overrides of a declaration inherited through multiple paths. */
public class OverrideInheritanceTests extends NullAwayTestsBase {

  @Test
  public void checksMarkedContractsInEitherInterfaceOrder() {
    makeTestHelperWithArgs(
            JSpecifyJavacConfig.withJSpecifyModeArgs(
                List.of("-XepOpt:NullAway:OnlyNullMarked=true")))
        .addSourceLines(
            "Test.java",
            """
            import org.jspecify.annotations.NonNull;
            import org.jspecify.annotations.Nullable;
            import org.jspecify.annotations.NullMarked;
            import org.jspecify.annotations.NullUnmarked;
            @NullMarked
            class Test {
              interface Box<T extends @Nullable Object> {}
              interface Root<T extends @Nullable Object> {
                T get();
                void put(T value);
              }
              @NullUnmarked
              interface U extends Root<Box<String>> {}
              interface M extends Root<Box<@NonNull String>> {}
              interface MarkedDefault extends Root<Box<String>> {}
              abstract static class UnmarkedFirst implements U, M {
                // BUG: Diagnostic contains: mismatched type parameter nullability
                @Override public abstract Box<@Nullable String> get();
                // BUG: Diagnostic contains: mismatched type parameter nullability
                @Override public abstract void put(Box<@Nullable String> value);
              }
              abstract static class MarkedFirst implements M, U {
                // BUG: Diagnostic contains: mismatched type parameter nullability
                @Override public abstract Box<@Nullable String> get();
                // BUG: Diagnostic contains: mismatched type parameter nullability
                @Override public abstract void put(Box<@Nullable String> value);
              }
              abstract static class Compatible implements U, M {
                @Override public abstract Box<String> get();
                @Override public abstract void put(Box<String> value);
              }
              abstract static class FromMarkedDefault implements U, MarkedDefault {
                // BUG: Diagnostic contains: mismatched type parameter nullability
                @Override public abstract Box<@Nullable String> get();
              }
              interface NullableChild extends Box<@Nullable String> {}
              abstract static class CovariantReturn implements U, M {
                // BUG: Diagnostic contains: Method returns NullableChild, which is a subtype of Box<@Nullable String>, but the overridden method returns Box<@NonNull String>
                @Override public abstract NullableChild get();
              }
            }
            """)
        .doTest();
  }

  @Test
  public void topLevelNullnessUsesTheSelectedInheritedSignature() {
    makeTestHelperWithArgs(
            JSpecifyJavacConfig.withJSpecifyModeArgs(
                List.of("-XepOpt:NullAway:OnlyNullMarked=true")))
        .addSourceLines(
            "Test.java",
            """
            import org.jspecify.annotations.NonNull;
            import org.jspecify.annotations.Nullable;
            import org.jspecify.annotations.NullMarked;
            import org.jspecify.annotations.NullUnmarked;
            @NullMarked
            class Test {
              interface Root<T extends @Nullable Object> {
                T get();
                void put(T value);
              }
              @NullUnmarked interface U extends Root<String> {}
              interface Forward<T extends @Nullable Object> extends Root<T> {}
              interface NullableView extends Forward<@Nullable String> {}
              interface NonNullView extends Forward<@NonNull String> {}
              abstract static class Compatible implements U, NullableView {
                @Override public abstract @Nullable String get();
              }
              abstract static class NarrowerParameter implements NonNullView, NullableView {
                // BUG: Diagnostic contains: parameter value is @NonNull, but parameter in superclass method
                @Override public abstract void put(String value);
              }
              abstract static class Incompatible implements NullableView, NonNullView {
                // BUG: Diagnostic contains: method returns @Nullable, but superclass method
                @Override public abstract @Nullable String get();
              }
            }
            """)
        .doTest();
  }

  @Test
  public void oneFailingViewIsEnoughWhenBothViewsRejectAnOverride() {
    makeTestHelperWithArgs(
            JSpecifyJavacConfig.withJSpecifyModeArgs(
                List.of("-XepOpt:NullAway:OnlyNullMarked=true")))
        .addSourceLines(
            "Test.java",
            """
            import org.jspecify.annotations.NonNull;
            import org.jspecify.annotations.Nullable;
            import org.jspecify.annotations.NullMarked;
            import org.jspecify.annotations.NullUnmarked;
            @NullMarked
            class Test {
              interface Box<T extends @Nullable Object> {}
              interface Root<R extends @Nullable Object, P extends @Nullable Object> {
                R apply(P value);
              }
              @NullUnmarked
              interface ReturnContract
                  extends Root<Box<@NonNull String>, Box<String>> {}
              @NullUnmarked
              interface ParameterContract
                  extends Root<Box<String>, Box<@NonNull String>> {}
              abstract static class Incompatible implements ReturnContract, ParameterContract {
                @Override
                // BUG: Diagnostic contains: mismatched type parameter nullability
                public abstract Box<@Nullable String> apply(
                    Box<@Nullable String> value);
              }
              abstract static class ParameterFirst implements ParameterContract, ReturnContract {
                @Override
                public abstract Box<@Nullable String> apply(
                    // BUG: Diagnostic contains: mismatched type parameter nullability
                    Box<@Nullable String> value);
              }
            }
            """)
        .doTest();
  }

  @Test
  public void checksLaterViewsOnlyAfterCompatibleMethodBounds() {
    makeTestHelperWithArgs(
            JSpecifyJavacConfig.withJSpecifyModeArgs(
                List.of("-XepOpt:NullAway:OnlyNullMarked=true")))
        .addSourceLines(
            "Test.java",
            """
            import org.jspecify.annotations.NonNull;
            import org.jspecify.annotations.NullMarked;
            import org.jspecify.annotations.Nullable;
            @NullMarked
            class Test {
              interface Root<T extends @Nullable Object> {
                <U extends T> void bound(U value);
                <U extends T> void boundOrParameter(U value, T other);
                <U> void erased(U value, T other);
                java.util.List<T> rawReturn(T other);
              }
              interface Free<T extends @Nullable Object> extends Root<T> {}
              interface Projected<T extends @Nullable Object>
                  extends Root<@NonNull T> {}
              abstract static class Projection<T extends @Nullable Object>
                  implements Free<T>, Projected<T> {
                // BUG: Diagnostic contains: Method type variable U has a @Nullable upper bound
                @Override public abstract <U extends T> void bound(U value);
              }
              interface Strict extends Root<String> {}
              interface Permissive extends Root<@Nullable String> {}
              abstract static class Impl implements Strict, Permissive {
                // BUG: Diagnostic contains: Method type variable U has a non-null upper bound
                @Override public abstract <U extends String> void bound(U value);
                // BUG: Diagnostic contains: Method type variable U has a @Nullable upper bound
                @Override public abstract <U extends @Nullable String> void boundOrParameter(
                    U value, String other);
                @Override public abstract void erased(Object value,
                    // BUG: Diagnostic contains: parameter other is @NonNull, but parameter in superclass method
                    String other);
                // BUG: Diagnostic contains: parameter other is @NonNull, but parameter in superclass method
                @Override public abstract java.util.List rawReturn(String other);
              }
            }
            """)
        .doTest();
  }

  @Test
  public void retainsDifferentNullnessInsideWildcardsAndArrays() {
    makeTestHelperWithArgs(
            JSpecifyJavacConfig.withJSpecifyModeArgs(
                List.of("-XepOpt:NullAway:OnlyNullMarked=true")))
        .addSourceLines(
            "Test.java",
            """
            import org.jspecify.annotations.Nullable;
            import org.jspecify.annotations.NullMarked;
            @NullMarked
            class Test {
              interface Box<T extends @Nullable Object> {}
              interface Root<T extends @Nullable Object> { T get(); }
              interface NullableElements extends Root<Box<? extends @Nullable String[]>> {}
              interface NonNullElements extends Root<Box<? extends String[]>> {}
              abstract static class Incompatible implements NullableElements, NonNullElements {
                // BUG: Diagnostic contains: mismatched type parameter nullability
                @Override public abstract Box<? extends @Nullable String[]> get();
              }
              abstract static class Compatible implements NullableElements, NonNullElements {
                @Override public abstract Box<? extends String[]> get();
              }
            }
            """)
        .doTest();
  }
}
