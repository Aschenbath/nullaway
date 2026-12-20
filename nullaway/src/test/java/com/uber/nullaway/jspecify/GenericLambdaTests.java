/*
 * Licensed to the Apache Software Foundation (ASF) under one or more
 * contributor license agreements.  See the NOTICE file distributed with
 * this work for additional information regarding copyright ownership.
 * The ASF licenses this file to You under the Apache License, Version 2.0
 * (the "License"); you may not use this file except in compliance with
 * the License.  You may obtain a copy of the License at
 *
 *      https://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */

package com.uber.nullaway.jspecify;

import com.google.errorprone.CompilationTestHelper;
import com.uber.nullaway.NullAwayTestsBase;
import com.uber.nullaway.generics.JSpecifyJavacConfig;
import java.util.Arrays;
import org.junit.Test;

public class GenericLambdaTests extends NullAwayTestsBase {

  @Test
  public void explicitLambdaParameterAnnotationsControlBodyNullness() {
    makeHelper()
        .addSourceLines(
            "Test.java",
            """
            package com.uber;
            import java.util.List;
            import org.jspecify.annotations.NonNull;
            import org.jspecify.annotations.Nullable;
            class Test {
              interface Consumer<T extends @Nullable Object> { void accept(T value); }

              Consumer<Object> instanceConsumer;
              {
                instanceConsumer = (@Nullable Object parameter) -> {
                  // BUG: Diagnostic contains: dereferenced expression
                  parameter.toString();
                };
              }
              static Consumer<Object> staticConsumer;
              static {
                staticConsumer = (@Nullable Object parameter) -> {
                  // BUG: Diagnostic contains: dereferenced expression
                  parameter.toString();
                };
              }
              Consumer<List<@Nullable String>> nestedTypeArgument() {
                return (List<@Nullable String> parameter) -> { parameter.size(); };
              }

              Consumer<@Nullable Object> nullableParameterOnNullableTarget() {
                return (@Nullable Object parameter) -> {
                  // BUG: Diagnostic contains: dereferenced expression
                  parameter.toString();
                };
              }
              Consumer<Object> nullableParameterOnNonNullTarget() {
                return (@Nullable Object parameter) -> {
                  // BUG: Diagnostic contains: dereferenced expression
                  parameter.toString();
                };
              }
              Consumer<Object> nullCheckRefinesType() {
                return (@Nullable Object parameter) -> {
                  if (parameter != null) {
                    parameter.toString();
                  }
                };
              }
              Consumer<Object> nonNullParameter() {
                return (@NonNull Object parameter) -> { parameter.toString(); };
              }
              Consumer<Object> unannotatedParameter() {
                return (Object parameter) -> { parameter.toString(); };
              }
              Consumer<@Nullable Object> implicitlyNullableParameter() {
                return parameter -> {
                  // BUG: Diagnostic contains: dereferenced expression
                  parameter.toString();
                };
              }
              Consumer<Object> declarationAnnotation() {
                return (@javax.annotation.Nullable Object parameter) -> {
                  // BUG: Diagnostic contains: dereferenced expression
                  parameter.toString();
                };
              }
              interface ArrayConsumer { void accept(String @Nullable [] value); }
              ArrayConsumer nullableArray() {
                return (String @Nullable [] parameter) -> {
                  // BUG: Diagnostic contains: dereferenced expression
                  int length = parameter.length;
                };
              }
              interface NullableElementConsumer { void accept(@Nullable String[] value); }
              NullableElementConsumer nullableElements() {
                return (@Nullable String[] parameter) -> {
                  int length = parameter.length;
                  // BUG: Diagnostic contains: dereferenced expression
                  parameter[0].toString();
                };
              }
            }
            """)
        .doTest();
  }

  @Test
  public void explicitLambdaParameterAnnotationsInInitializersStandardMode() {
    makeTestHelperWithArgs(Arrays.asList("-XepOpt:NullAway:AnnotatedPackages=com.uber"))
        .addSourceLines(
            "Test.java",
            """
            package com.uber;
            import java.util.List;
            import java.util.function.Consumer;
            import org.jspecify.annotations.Nullable;
            class Test {
              Consumer<Object> instanceConsumer;
              {
                instanceConsumer = (@Nullable Object parameter) -> {
                  // BUG: Diagnostic contains: dereferenced expression
                  parameter.toString();
                };
              }
              static Consumer<Object> staticConsumer;
              static {
                staticConsumer = (@Nullable Object parameter) -> {
                  // BUG: Diagnostic contains: dereferenced expression
                  parameter.toString();
                };
              }
              Consumer<List<@Nullable String>> nestedTypeArgument() {
                return (List<@Nullable String> parameter) -> { parameter.size(); };
              }
            }
            """)
        .doTest();
  }

  @Test
  public void lambdaAssignedToLocalRespectsExtendsWildcardBoundNullness() {
    makeHelper()
        .addSourceLines(
            "Test.java",
            """
            package com.uber;
            import java.util.function.Supplier;
            import org.jspecify.annotations.NullMarked;
            import org.jspecify.annotations.Nullable;
            @NullMarked
            class Test {
              void test() {
                Supplier<? extends @Nullable Object> supplier = () -> null;
                // BUG: Diagnostic contains: returning @Nullable
                Supplier<? extends Object> nonNullSupplier = () -> null;
              }
            }
            """)
        .doTest();
  }

  @Test
  public void lambdaArgumentUsesAnnotatedTypeVar() {
    makeHelper()
        .addSourceLines(
            "Test.java",
            """
            package com.uber;
            import org.jspecify.annotations.NullMarked;
            import org.jspecify.annotations.Nullable;
            import java.util.function.Function;
            @NullMarked
            class Test {
              static class Foo<T extends @Nullable CharSequence> {
                T doSomething(Function<@Nullable T, T> f) {
                  return f.apply(null);
                }
              }
              void test(Foo<String> foo) {
                foo.doSomething(
                    t -> {
                      // BUG: Diagnostic contains: dereferenced expression 't' is @Nullable
                      return "length: " + t.length();
                    });
              }
            }
            """)
        .doTest();
  }

  @Test
  public void lambdaAssignedToFieldOrLocalUsesAnnotatedTypeVar() {
    makeHelper()
        .addSourceLines(
            "Test.java",
            """
            package com.uber;
            import org.jspecify.annotations.NullMarked;
            import org.jspecify.annotations.Nullable;
            import java.util.function.Function;
            @NullMarked
            class Test {
              static class Box<T extends @Nullable CharSequence> {
                @Nullable Function<@Nullable T, T> field;
                void assignField(Box<String> box) {
                  box.field = t -> {
                    // BUG: Diagnostic contains: dereferenced expression 't' is @Nullable
                    t.length();
                    return t;
                  };
                }
                void assignLocal() {
                  Function<@Nullable T, T> local =
                      t -> {
                        // BUG: Diagnostic contains: dereferenced expression 't' is @Nullable
                        t.length();
                        return t;
                      };
                }
              }
            }
            """)
        .doTest();
  }

  @Test
  public void parenthesizedPolyExpressionAssignedToFieldUsesAnnotatedTypeVar() {
    makeHelper()
        .addSourceLines(
            "Test.java",
            """
            package com.uber;
            import org.jspecify.annotations.NullMarked;
            import org.jspecify.annotations.Nullable;
            import java.util.function.Function;
            @NullMarked
            class Test {
              static class Box<T extends @Nullable CharSequence> {
                @Nullable Function<@Nullable T, T> field;
              }
              static String requireNonNull(String s) {
                return s;
              }
              static @Nullable String acceptNullable(@Nullable String s) {
                return s;
              }
              void assignLambda(Box<String> box) {
                box.field = (t -> {
                  // BUG: Diagnostic contains: dereferenced expression 't' is @Nullable
                  t.length();
                  return "";
                });
              }
              void assignDoublyParenthesizedLambda(Box<String> box) {
                box.field = ((t -> {
                  // BUG: Diagnostic contains: dereferenced expression 't' is @Nullable
                  t.length();
                  return "";
                }));
              }
              void assignMethodRef(Box<String> box) {
                // BUG: Diagnostic contains: parameter s of referenced method is @NonNull
                box.field = Test::requireNonNull;
              }
              void assignParenthesizedMethodRef(Box<String> box) {
                // BUG: Diagnostic contains: parameter s of referenced method is @NonNull
                box.field = (Test::requireNonNull);
              }
              void assignNullableReturningMethodRef(Box<String> box) {
                // BUG: Diagnostic contains: referenced method returns @Nullable
                box.field = Test::acceptNullable;
              }
              void assignParenthesizedNullableReturningMethodRef(Box<String> box) {
                // BUG: Diagnostic contains: referenced method returns @Nullable
                box.field = (Test::acceptNullable);
              }
            }
            """)
        .doTest();
  }

  @Test
  public void lambdaReturnedUsesAnnotatedTypeVar() {
    makeHelper()
        .addSourceLines(
            "Test.java",
            """
            package com.uber;
            import org.jspecify.annotations.NullMarked;
            import org.jspecify.annotations.Nullable;
            import java.util.function.Function;
            @NullMarked
            class Test {
              static class Box<T extends @Nullable CharSequence> {
                Function<@Nullable T, T> make() {
                  return t -> {
                    // BUG: Diagnostic contains: dereferenced expression 't' is @Nullable
                    t.length();
                    return t;
                  };
                }
              }
            }
            """)
        .doTest();
  }

  @Test
  public void explicitlyAnnotatedLambdaArgument() {
    makeHelper()
        .addSourceLines(
            "Test.java",
            """
            package com.uber;
            import org.jspecify.annotations.NullMarked;
            import org.jspecify.annotations.Nullable;
            import java.util.function.Function;
            @NullMarked
            class Test {
              static class Foo<T extends @Nullable CharSequence> {
                T doSomething(Function<@Nullable T, T> f) {
                  return f.apply(null);
                }
              }
              void testPositive(Foo<String> foo) {
                foo.doSomething(
                    // BUG: Diagnostic contains: parameter t is @NonNull, but parameter in functional interface method
                    (String t) -> {
                      return "length: " + t.length();
                    });
              }
              void testNegative(Foo<String> foo) {
                foo.doSomething(
                    (@Nullable String t) -> {
                      return "hello";
                    });
              }
            }
            """)
        .doTest();
  }

  @Test
  public void explicitlyTypedLambdaParameterTypeArguments() {
    makeHelper()
        .addSourceLines(
            "Test.java",
            """
            package com.uber;
            import org.jspecify.annotations.NullMarked;
            import org.jspecify.annotations.Nullable;
            import java.util.List;
            import java.util.function.BiConsumer;
            import java.util.function.Consumer;
            @NullMarked
            class Test {
              interface NullableElementsFi {
                void apply(List<@Nullable String> list);
              }
              interface NonNullElementsFi {
                void apply(List<String> list);
              }
              interface RawListFi {
                @SuppressWarnings("rawtypes")
                void apply(List list);
              }
              static void take(Consumer<List<@Nullable String>> consumer) {}
              @SuppressWarnings("rawtypes")
              void testRaw() {
                Consumer rawTarget = (Object o) -> {};
                RawListFi rawParameter = (List list) -> {};
              }
              void test() {
                // BUG: Diagnostic contains: Parameter has type List<String>, but overridden method has parameter type List<@Nullable String>
                NullableElementsFi nonNullElements = (List<String> list) -> {};
                NullableElementsFi nullableElements = (List<@Nullable String> list) -> {};
                NullableElementsFi implicit = list -> {};
                // BUG: Diagnostic contains: Parameter has type List<@Nullable String>, but overridden method has parameter type List<String>
                NonNullElementsFi invariant = (List<@Nullable String> list) -> {};
                // BUG: Diagnostic contains: Parameter has type List<String>, but overridden method has parameter type List<@Nullable String>
                Consumer<List<@Nullable String>> local = (List<String> list) -> {};
                Consumer<List<@Nullable String>> localMatching = (List<@Nullable String> list) -> {};
                // BUG: Diagnostic contains: Parameter has type List<String>, but overridden method has parameter type List<@Nullable String>
                Consumer<? super List<@Nullable String>> wildcard = (List<String> list) -> {};
                Consumer<? super List<@Nullable String>> wildcardMatching = (List<@Nullable String> list) -> {};
                // BUG: Diagnostic contains: Parameter has type List<String>, but overridden method has parameter type List<@Nullable String>
                Consumer<? extends List<@Nullable String>> extendsWildcard = (List<String> list) -> {};
                Consumer<? extends List<@Nullable String>> extendsMatching = (List<@Nullable String> list) -> {};
                BiConsumer<List<String>, List<@Nullable String>> second =
                    // BUG: Diagnostic contains: Parameter has type List<String>, but overridden method has parameter type List<@Nullable String>
                    (List<String> first, List<String> list) -> {};
                BiConsumer<List<String>, List<@Nullable String>> bothMatching =
                    (List<String> first, List<@Nullable String> list) -> {};
                // BUG: Diagnostic contains: Parameter has type List<String>, but overridden method has parameter type List<@Nullable String>
                take((List<String> list) -> {});
                take((List<@Nullable String> list) -> {});
              }
            }
            """)
        .doTest();
  }

  @Test
  public void explicitlyTypedLambdaParameterTypeArgumentsInferGenericMethodTypeArgument() {
    makeHelper()
        .addSourceLines(
            "Test.java",
            """
            package com.uber;
            import org.jspecify.annotations.NullMarked;
            import org.jspecify.annotations.Nullable;
            import java.util.List;
            import java.util.function.Consumer;
            @NullMarked
            class Test {
              static <T extends @Nullable Object> void take(Consumer<List<T>> consumer) {}
              static <T> void takeNonNull(Consumer<List<T>> consumer) {}
              static <T extends @Nullable Object> void takeWith(List<T> list, Consumer<List<T>> consumer) {}
              static <T extends @Nullable Object> void takeValue(T value, Consumer<T> consumer) {}
              void test(List<@Nullable String> nullableElements, List<String> nonNullElements) {
                take((List<@Nullable String> list) -> {});
                take((List<String> list) -> {});
                // BUG: Diagnostic contains: Parameter has type List<@Nullable String>, but overridden method has parameter type List<String>
                takeNonNull((List<@Nullable String> list) -> {});
                takeWith(nullableElements, (List<@Nullable String> list) -> {});
                takeWith(nonNullElements, (List<String> list) -> {});
                // BUG: Diagnostic contains: Parameter has type List<@Nullable String>, but overridden method has parameter type List<String>
                takeWith(nonNullElements, (List<@Nullable String> list) -> {});
                // BUG: Diagnostic contains: parameter s is @NonNull, but parameter in functional interface method
                takeValue(null, (String s) -> {});
              }
              interface RawListFi {
                @SuppressWarnings("rawtypes")
                void apply(List list);
              }
              static <T> void takeRaw(T value, RawListFi consumer) {}
              @SuppressWarnings("rawtypes")
              void testRaw() {
                takeRaw("", (List list) -> {});
              }
            }
            """)
        .doTest();
  }

  /**
   * Type-argument nullness of an explicit lambda parameter is compared only against a marked
   * functional interface method, as for the parameters of an overriding method.
   */
  @Test
  public void explicitlyTypedLambdaParameterTypeArgumentsCheckedOnlyAgainstMarkedInterface() {
    makeHelper()
        .addSourceLines(
            "Test.java",
            """
            package com.uber;
            import org.jspecify.annotations.NullMarked;
            import org.jspecify.annotations.NullUnmarked;
            import org.jspecify.annotations.Nullable;
            import java.util.List;
            @NullMarked
            class Test {
              @NullUnmarked
              interface UnmarkedFi {
                void apply(List<String> list);
              }
              interface MarkedFi {
                void apply(List<String> list);
              }
              void unmarked() {
                UnmarkedFi nullableElements = (List<@Nullable String> list) -> {};
              }
              void marked() {
                // BUG: Diagnostic contains: Parameter has type List<@Nullable String>, but overridden method has parameter type List<String>
                MarkedFi nullableElements = (List<@Nullable String> list) -> {};
              }
            }
            """)
        .doTest();
  }

  @Test
  public void explicitlyTypedLambdaParameterTypeArgumentsOutsideJSpecifyMode() {
    makeTestHelperWithArgs(Arrays.asList("-XepOpt:NullAway:AnnotatedPackages=com.uber"))
        .addSourceLines(
            "Test.java",
            """
            package com.uber;
            import org.jspecify.annotations.NullMarked;
            import org.jspecify.annotations.Nullable;
            import java.util.List;
            @NullMarked
            class Test {
              interface NullableElementsFi {
                void apply(List<@Nullable String> list);
              }
              void test() {
                NullableElementsFi nonNullElements = (List<String> list) -> {};
              }
            }
            """)
        .doTest();
  }

  @Test
  public void issue1448() {
    makeHelper()
        .addSourceLines(
            "Test.java",
            """
            package org.example;

            import org.jspecify.annotations.NullMarked;
            import org.jspecify.annotations.Nullable;

            @NullMarked
            class Test {
                interface Func<T> {
                    void apply( @Nullable T t );
                }

                class Bar {
                    Func<Integer> baz = ( @Nullable Integer i ) -> {};
                }
            }
            """)
        .doTest();
  }

  @Test
  public void varAndGenericInference() {
    makeHelper()
        .addSourceLines(
            "Test.java",
            """
            import java.util.concurrent.CompletableFuture;
            import org.jspecify.annotations.NullMarked;
            import org.jspecify.annotations.Nullable;
            @NullMarked
            final class Test {
                static void reproduce() {
                    var future = future();
                    run(() -> future.join());
                }
                private static CompletableFuture<?> future() {
                    return new CompletableFuture<>();
                }
                private static <T extends @Nullable Object> T run(Action<T> action) {
                    return action.run();
                }
                private interface Action<T extends @Nullable Object> {
                    T run();
                }
            }
            """)
        .doTest();
  }

  @Test
  public void varAndGenericInferenceWithNonNullUpperBound() {
    makeHelper()
        .addSourceLines(
            "Test.java",
            """
            import java.util.concurrent.CompletableFuture;
            import org.jspecify.annotations.NullMarked;
            import org.jspecify.annotations.NonNull;
            @NullMarked
            final class Test {
                static void reproduce() {
                    var future = future();
                    // BUG: Diagnostic contains: inference failure: type variable T is constrained to be @Nullable, but its upper bound requires it to be @NonNull
                    run(() -> future.join());
                }
                private static CompletableFuture<?> future() {
                    return new CompletableFuture<>();
                }
                private static <T> T run(Action<T> action) {
                    return action.run();
                }
                private interface Action<T> {
                    T run();
                }
            }
            """)
        .doTest();
  }

  @Test
  public void optionalOfNullableRefinesNullableFunctionResult() {
    makeHelper()
        .addSourceLines(
            "Test.java",
            """
            package com.uber;
            import java.util.List;
            import java.util.Optional;
            import java.util.function.Function;
            import org.jspecify.annotations.NullMarked;
            import org.jspecify.annotations.Nullable;
            @NullMarked
            class Test {
              public static <T> Optional<String> convert(
                  final T value, final Function<T, @Nullable List<String>> extractor) {
                return Optional.ofNullable(extractor.apply(value))
                    .map(list -> Integer.toString(list.size()));
              }
            }
            """)
        .doTest();
  }

  /**
   * Type-argument nullness of a method reference passed as an argument is compared only against a
   * marked functional interface method, as the arguments of a call to an unmarked method are not
   * checked. JDK functional interfaces are still checked.
   */
  @Test
  public void methodReferenceArgumentTypeArgumentsCheckedOnlyAgainstMarkedInterface() {
    makeHelper()
        .addSourceLines(
            "Test.java",
            """
            package com.uber;
            import org.jspecify.annotations.NullMarked;
            import org.jspecify.annotations.NullUnmarked;
            import org.jspecify.annotations.Nullable;
            import java.util.List;
            import java.util.function.Consumer;
            import java.util.function.Supplier;
            @NullMarked
            class Test {
              @NullUnmarked
              interface UnmarkedConsumer {
                void apply(List<String> list);
              }
              @NullUnmarked
              interface UnmarkedSupplier {
                List<String> get();
              }
              @NullUnmarked
              interface UnmarkedFn<T> {
                void apply(T t);
              }
              interface MarkedConsumer {
                void apply(List<String> list);
              }
              interface MarkedSupplier {
                List<String> get();
              }
              static void takeNullableElements(List<@Nullable String> list) {}
              static List<@Nullable String> returnNullableElements() {
                throw new RuntimeException();
              }
              static void useUnmarkedConsumer(UnmarkedConsumer c) {}
              static void useUnmarkedSupplier(UnmarkedSupplier s) {}
              static void useUnmarkedFn(UnmarkedFn<List<String>> f) {}
              static void useMarkedConsumer(MarkedConsumer c) {}
              static void useMarkedSupplier(MarkedSupplier s) {}
              static void useJdkConsumer(Consumer<List<String>> c) {}
              static void useJdkSupplier(Supplier<List<String>> s) {}
              void unmarkedParameter() {
                useUnmarkedConsumer(Test::takeNullableElements);
              }
              void unmarkedReturn() {
                useUnmarkedSupplier(Test::returnNullableElements);
              }
              void unmarkedGenericParameter() {
                useUnmarkedFn(Test::takeNullableElements);
              }
              void markedParameter() {
                // BUG: Diagnostic contains: parameter type of referenced method is List<@Nullable String>, but parameter in functional interface method has type List<String>
                useMarkedConsumer(Test::takeNullableElements);
              }
              void markedReturn() {
                // BUG: Diagnostic contains: referenced method returns List<@Nullable String>, but functional interface method
                useMarkedSupplier(Test::returnNullableElements);
              }
              void jdkParameter() {
                // BUG: Diagnostic contains: parameter type of referenced method is List<@Nullable String>, but parameter in functional interface method has type List<String>
                useJdkConsumer(Test::takeNullableElements);
              }
              void jdkReturn() {
                // BUG: Diagnostic contains: referenced method returns List<@Nullable String>, but functional interface method
                useJdkSupplier(Test::returnNullableElements);
              }
            }
            """)
        .doTest();
  }

  private CompilationTestHelper makeHelper() {
    return makeTestHelperWithArgs(
        JSpecifyJavacConfig.withJSpecifyModeArgs(
            Arrays.asList("-XepOpt:NullAway:AnnotatedPackages=com.uber")));
  }

  @Test
  public void lambdaReturnTypeArgumentsAreCheckedOnlyAgainstMarkedInterface() {
    makeHelper()
        .addSourceLines(
            "UnmarkedListSupplier.java",
            """
            package com.example.unmarked;
            import java.util.List;
            public interface UnmarkedListSupplier {
              List<String> get();
            }
            """)
        .addSourceLines(
            "MarkedListSupplier.java",
            """
            package com.uber;
            import java.util.List;
            import org.jspecify.annotations.NullMarked;
            @NullMarked
            public interface MarkedListSupplier {
              List<String> get();
            }
            """)
        .addSourceLines(
            "Test.java",
            """
            package com.uber;
            import com.example.unmarked.UnmarkedListSupplier;
            import java.util.List;
            import org.jspecify.annotations.NullMarked;
            import org.jspecify.annotations.Nullable;
            @NullMarked
            class Test {
              void expressionBodyToUnmarkedInterface(List<@Nullable String> l) {
                UnmarkedListSupplier s = () -> l;
              }
              void blockBodyToUnmarkedInterface(List<@Nullable String> l) {
                UnmarkedListSupplier s = () -> { return l; };
              }
              void expressionBodyToMarkedInterface(List<@Nullable String> l) {
                // BUG: Diagnostic contains: incompatible nullability in type argument for E of List: source has @Nullable String where target requires String
                MarkedListSupplier s = () -> l;
              }
              void blockBodyToMarkedInterface(List<@Nullable String> l) {
                // BUG: Diagnostic contains: incompatible nullability in type argument for E of List: source has @Nullable String where target requires String
                MarkedListSupplier s = () -> { return l; };
              }
              void matchingTypeArgumentsToMarkedInterface(List<String> l) {
                MarkedListSupplier s = () -> l;
              }
            }
            """)
        .doTest();
  }

  @Test
  public void lambdaReturnTypeSubstitutesFunctionalInterfaceTypeArguments() {
    makeHelper()
        .addSourceLines(
            "Test.java",
            """
            package com.uber;
            import java.io.Serializable;
            import java.util.ArrayList;
            import java.util.Collections;
            import java.util.List;
            import java.util.Map;
            import java.util.function.Supplier;
            import org.jspecify.annotations.NullMarked;
            import org.jspecify.annotations.Nullable;
            @NullMarked
            class Test {
              interface Source<T extends @Nullable Object> {
                List<T> items();
              }
              interface SubSource<U extends @Nullable Object> extends Source<U> {}
              interface NullableStringSource extends Source<@Nullable String> {}
              interface NonNullStringSource extends Source<String> {}
              interface Attempt<R extends @Nullable Object> {
                Supplier<R> prepare();
              }
              interface NestedSource<R extends @Nullable Object> {
                Supplier<List<R>> prepare();
              }
              interface OuterNullable<T extends @Nullable Object> {
                Source<@Nullable T> prepare();
              }
              interface BiSource<A extends @Nullable Object, B extends @Nullable Object> {
                Map<A, B> entries();
              }
              interface ArraySource<T extends @Nullable Object> {
                T[] items();
              }

              static @Nullable String body() {
                return null;
              }

              static void takeNullableSource(Source<@Nullable String> source) {}
              static void takeNonNullSource(Source<String> source) {}

              @Nullable Source<@Nullable String> nullableField;
              @Nullable Source<String> nonNullField;

              // Issue #2268 reproducer and positive variants
              static Source<@Nullable String> returnExpressionLambda(List<@Nullable String> items) {
                return () -> items;
              }
              static Source<@Nullable String> returnBlockLambda(List<@Nullable String> items) {
                return () -> {
                  return items;
                };
              }
              static void localVariable(List<@Nullable String> items) {
                Source<@Nullable String> source = () -> items;
                Source<@Nullable String> blockSource = () -> {
                  return items;
                };
              }
              static Attempt<@Nullable String> nestedLambdaReturningLambda() {
                return () -> () -> body();
              }
              static NestedSource<@Nullable String> nestedLambdaReturningList(
                  List<@Nullable String> items) {
                return () -> () -> items;
              }
              static OuterNullable<String> nestedLambdaWithAnnotatedTypeVar(
                  List<@Nullable String> items) {
                return () -> () -> items;
              }
              void methodArgFieldCastTernary(
                  boolean cond, List<@Nullable String> items, List<@Nullable String> other) {
                takeNullableSource(() -> items);
                nullableField = () -> items;
                Object cast = (Source<@Nullable String>) () -> items;
                Object castWithParam =
                    (java.util.function.Function<List<@Nullable String>, List<@Nullable String>>)
                        l -> l;
                Object castWithExplicitParam =
                    (java.util.function.Function<List<@Nullable String>, List<@Nullable String>>)
                        (List<@Nullable String> l) -> l;
                Object intersectionCast =
                    (Source<@Nullable String> & Serializable) () -> items;
                Source<@Nullable String> ternary = cond ? () -> items : () -> other;
              }
              static void subtypesAndMultiParam(
                  List<@Nullable String> items,
                  Map<String, @Nullable Integer> map,
                  @Nullable String[] arr) {
                SubSource<@Nullable String> sub = () -> items;
                NullableStringSource inherited = () -> items;
                BiSource<String, @Nullable Integer> bi = () -> map;
                ArraySource<@Nullable String> arraySource = () -> arr;
                Supplier<List<@Nullable String>> supplier = () -> items;
              }
              static void wildcardsAndInference(
                  List<@Nullable String> nullableStrings, List<@Nullable Object> nullableObjects) {
                Source<? extends @Nullable String> extendsWildcard = () -> nullableStrings;
                Source<? super @Nullable String> superWildcard = () -> nullableStrings;
                Source<?> unboundedWildcard = () -> nullableObjects;
                Source<@Nullable String> emptyExpr = () -> Collections.emptyList();
                Source<@Nullable String> emptyBlock = () -> {
                  return Collections.emptyList();
                };
                Source<@Nullable String> diamond = () -> new ArrayList<>();
              }
              static Source<? extends @Nullable String> returnWildcard(
                  List<@Nullable String> items) {
                return () -> items;
              }
              static Source<?> returnUnboundedWildcard(List<@Nullable Object> items) {
                return () -> items;
              }
              static class Box<T extends @Nullable Object> {
                Source<@Nullable T> returnAnnotatedTypeVar(List<@Nullable T> items) {
                  return () -> items;
                }
                Source<@Nullable T> ternaryAnnotatedTypeVar(
                    boolean cond, List<@Nullable T> a, List<@Nullable T> b) {
                  return cond ? () -> a : () -> b;
                }
              }
              @SuppressWarnings("rawtypes")
              static void rawTarget(List<@Nullable String> items) {
                Source raw = () -> items;
                java.util.function.Function rawFn =
                    l -> {
                      Object o = l;
                      return o;
                    };
              }

              // Negative tests: incompatible nested nullability must still be reported
              static Source<String> returnNonNullTargetWithNullableItems(
                  List<@Nullable String> items) {
                // BUG: Diagnostic contains: incompatible nullability in type argument for E of List: source has @Nullable String where target requires String
                return () -> items;
              }
              static Source<@Nullable String> returnNullableTargetWithNonNullItems(
                  List<String> items) {
                // BUG: Diagnostic contains: a non-wildcard type argument must have the same nullability in source and target; source has String where target requires @Nullable String
                return () -> items;
              }
              static Source<String> returnBlockLambdaMismatch(List<@Nullable String> items) {
                return () -> {
                  // BUG: Diagnostic contains: incompatible nullability in type argument for E of List: source has @Nullable String where target requires String
                  return items;
                };
              }
              static Attempt<String> nestedLambdaReturningNullable() {
                // BUG: Diagnostic contains: returning @Nullable expression from method with @NonNull return type
                return () -> () -> body();
              }
              static NestedSource<String> nestedLambdaReturningNullableList(
                  List<@Nullable String> items) {
                // BUG: Diagnostic contains: incompatible nullability in type argument for E of List: source has @Nullable String where target requires String
                return () -> () -> items;
              }
              void negativeContexts(
                  boolean cond,
                  List<@Nullable String> nullableItems,
                  List<String> nonNullItems,
                  @Nullable String[] nullableArray) {
                // BUG: Diagnostic contains: incompatible nullability in type argument for E of List: source has @Nullable String where target requires String
                takeNonNullSource(() -> nullableItems);
                // BUG: Diagnostic contains: incompatible nullability in type argument for E of List: source has @Nullable String where target requires String
                nonNullField = () -> nullableItems;
                // BUG: Diagnostic contains: incompatible nullability in type argument for E of List: source has @Nullable String where target requires String
                NonNullStringSource inherited = () -> nullableItems;
                // BUG: Diagnostic contains: incompatible nullability in type argument for E of List: source has @Nullable String where target requires String
                Supplier<List<String>> supplierNonNull = () -> nullableItems;
                // BUG: Diagnostic contains: a non-wildcard type argument must have the same nullability in source and target; source has String where target requires @Nullable String
                Supplier<List<@Nullable String>> supplierNullable = () -> nonNullItems;
                // BUG: Diagnostic contains: incompatible nullability in type argument for E of List: source has @Nullable String where target requires String
                Source<? extends String> extendsNonNull = () -> nullableItems;
                // BUG: Diagnostic contains: incompatible nullability in array component type: source has @Nullable String where target requires String
                ArraySource<String> arrayNonNull = () -> nullableArray;
                // BUG: Diagnostic contains: incompatible nullability in type argument for E of List: source has @Nullable String where target requires String
                Source<String> ternaryBad = cond ? () -> nonNullItems : () -> nullableItems;
                Object castBad =
                    (java.util.function.Function<List<@Nullable String>, List<String>>)
                        // BUG: Diagnostic contains: incompatible nullability in type argument for E of List: source has @Nullable String where target requires String
                        l -> l;
              }
            }
            """)
        .doTest();
  }

  @Test
  public void lambdaReturnTypeArgumentsWithUnmarkedCallerAndInference() {
    makeHelper()
        .addSourceLines(
            "UnmarkedCaller.java",
            """
            package com.example.unmarked;
            import java.util.List;
            import java.util.function.Supplier;
            import com.uber.Test.MarkedListSupplier;
            import com.uber.Test.Source;
            public class UnmarkedCaller {
              public static void takeSupplier(Supplier<List<String>> s) {}
              public static void takeStringSupplier(Supplier<String> s) {}
              public static void takeSource(Source<String> s) {}
              public static void takeMarkedListSupplier(MarkedListSupplier s) {}
            }
            """)
        .addSourceLines(
            "Test.java",
            """
            package com.uber;
            import com.example.unmarked.UnmarkedCaller;
            import com.uber.lib.unannotated.PolyNullMethods;
            import java.util.List;
            import java.util.function.Consumer;
            import java.util.function.Function;
            import java.util.function.Supplier;
            import org.jspecify.annotations.NullMarked;
            import org.jspecify.annotations.Nullable;
            @NullMarked
            public class Test {
              public interface Source<T extends @Nullable Object> {
                List<T> items();
              }
              public interface MarkedListSupplier {
                List<String> get();
              }
              interface OuterFunction<T extends @Nullable CharSequence> {
                Function<@Nullable T, T> prepare();
              }
              static class Box<T extends @Nullable Object> {
                T get() {
                  throw new UnsupportedOperationException();
                }
              }
              static class FieldBox<T extends @Nullable CharSequence> {
                @Nullable Function<@Nullable T, T> field;
              }
              static <U extends @Nullable Object> Box<U> id(Box<U> input) {
                return input;
              }
              static <U extends @Nullable Object> U idVal(U input) {
                return input;
              }
              static <U extends @Nullable Object> Box<U> box(U value) {
                return new Box<>();
              }
              static <P extends @Nullable Object, R extends @Nullable Object> Box<R> map(
                  Box<P> input, Function<Box<P>, Box<R>> mapper) {
                throw new UnsupportedOperationException();
              }
              static <P extends @Nullable Object, R extends @Nullable Object> R mapValue(
                  Box<P> input, Function<Box<P>, R> mapper) {
                throw new UnsupportedOperationException();
              }
              static <T> void failFirstWithIndependentSource(
                  Box<T> first, Source<String> second) {}
              static <T, P extends @Nullable Object, R extends @Nullable Object> void failSecond(
                  Box<P> input, Function<Box<P>, R> mapper, Box<T> second) {}
              static <T> void failSecondWithInt(int first, Box<T> second) {}
              static String requireNonNull(String s) {
                return s;
              }
              static void acceptNullableBox(Box<@Nullable String> b) {}
              static void acceptNonNullBox(Box<String> b) {}
              static void acceptNonNullList(List<String> l) {}

              void unmarkedCaller(List<@Nullable String> nullableItems) {
                UnmarkedCaller.takeSupplier(() -> nullableItems);
                UnmarkedCaller.takeStringSupplier(() -> null);
                UnmarkedCaller.takeSource((() -> nullableItems));
                // Non-parameterized marked interface still checks its declared return type
                // BUG: Diagnostic contains: incompatible nullability in type argument for E of List: source has @Nullable String where target requires String
                UnmarkedCaller.takeMarkedListSupplier(() -> nullableItems);
              }

              void varLocalGenericCallReturnedInMultipleBranches(
                  boolean cond, Box<@Nullable String> input) {
                var result =
                    map(
                        input,
                        value -> {
                          var copy = id(value);
                          if (cond) {
                            return copy;
                          }
                          return copy;
                        });
                acceptNullableBox(result);
                // BUG: Diagnostic contains: incompatible nullability in type argument for T of Box: source has @Nullable String where target requires String
                acceptNonNullBox(result);
              }

              void independentLambdaStillCheckedWhenEnclosingCallFails(
                  Box<@Nullable String> first, List<@Nullable String> nullableItems) {
                // BUG: Diagnostic contains: inference failure: type variable T is constrained to be @Nullable
                failFirstWithIndependentSource(
                    // BUG: Diagnostic contains: incompatible nullability in type argument for T of Box: source has @Nullable String where target requires String
                    first,
                    // BUG: Diagnostic contains: incompatible nullability in type argument for E of List: source has @Nullable String where target requires String
                    () -> nullableItems);
              }

              void cachedAndStandaloneInferenceEdges(
                  Box<@Nullable String> nullableBox, Box<String> nonNullBox, boolean cond) {
                var pre = id(nullableBox);
                // BUG: Diagnostic contains: inference failure: type variable T is constrained to be @Nullable
                failSecond(
                    nonNullBox,
                    value -> pre,
                    // BUG: Diagnostic contains: incompatible nullability in type argument for T of Box: source has @Nullable String where target requires String
                    nullableBox);
                // pre keeps its cached Box<@Nullable String> type despite failSecond failing
                // BUG: Diagnostic contains: incompatible nullability in type argument for T of Box: source has @Nullable String where target requires String
                acceptNonNullBox(pre);

                // BUG: Diagnostic contains: inference failure: type variable T is constrained to be @Nullable
                failSecondWithInt(
                    // BUG: Diagnostic contains: dereferenced expression 'id(nullableBox).get()' is @Nullable
                    id(nullableBox).get().length(),
                    // BUG: Diagnostic contains: incompatible nullability in type argument for T of Box: source has @Nullable String where target requires String
                    nullableBox);

                var dataflowResult =
                    mapValue(
                        nullableBox,
                        value -> {
                          Object y = "nonnull";
                          var x = box(null);
                          y = x.get();
                          return y;
                        });
                // BUG: Diagnostic contains: dereferenced expression 'dataflowResult' is @Nullable
                dataflowResult.toString();

                PolyNullMethods.<String>withMapper(
                    "a",
                    x -> {
                      var copy = idVal(x);
                      return copy.toString();
                    });
              }

              void explicitParamAndTargetTypePropagation(
                  boolean cond,
                  FieldBox<String> fieldBox,
                  List<String> nonNullItems,
                  List<@Nullable String> nullableItems) {
                Consumer<List<String>> explicitMismatch =
                    // BUG: Diagnostic contains: Parameter has type List<@Nullable String>, but overridden method has parameter type List<String>
                    (List<@Nullable String> l) -> {
                      // BUG: Diagnostic contains: incompatible nullability in type argument for E of List: source has @Nullable String where target requires String
                      acceptNonNullList(l);
                    };
                OuterFunction<String> returnedInnerLambda =
                    () ->
                        t -> {
                          // BUG: Diagnostic contains: dereferenced expression 't' is @Nullable
                          t.length();
                          return "";
                        };
                OuterFunction<String> returnedInnerMethodRef =
                    // BUG: Diagnostic contains: parameter s of referenced method is @NonNull
                    () -> Test::requireNonNull;
                fieldBox.field =
                    cond
                        ? (t -> {
                          // BUG: Diagnostic contains: dereferenced expression 't' is @Nullable
                          t.length();
                          return "";
                        })
                        : (t -> {
                          // BUG: Diagnostic contains: dereferenced expression 't' is @Nullable
                          t.length();
                          return "";
                        });
              }
            }
            """)
        .doTest();
  }
}
