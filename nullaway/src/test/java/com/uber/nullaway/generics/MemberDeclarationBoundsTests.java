package com.uber.nullaway.generics;

import static com.google.common.truth.Truth.assertWithMessage;
import static com.google.errorprone.BugPattern.SeverityLevel.SUGGESTION;
import static com.google.errorprone.matchers.Description.NO_MATCH;
import static com.uber.nullaway.generics.TypeMetadataBuilder.TYPE_METADATA_BUILDER;

import com.google.errorprone.BugPattern;
import com.google.errorprone.CompilationTestHelper;
import com.google.errorprone.ErrorProneFlags;
import com.google.errorprone.VisitorState;
import com.google.errorprone.bugpatterns.BugChecker;
import com.google.errorprone.matchers.Description;
import com.google.errorprone.util.ASTHelpers;
import com.sun.source.tree.MethodTree;
import com.sun.tools.javac.code.Attribute;
import com.sun.tools.javac.code.Symbol;
import com.sun.tools.javac.code.TargetType;
import com.sun.tools.javac.code.Type;
import com.sun.tools.javac.code.TypeAnnotationPosition.TypePathEntryKind;
import com.sun.tools.javac.util.List;
import com.sun.tools.javac.util.ListBuffer;
import com.uber.nullaway.Config;
import com.uber.nullaway.NullAway;
import java.util.LinkedHashMap;
import java.util.Map;
import javax.lang.model.element.Element;
import org.junit.Test;

/** Declaration-bound repair must distinguish a nullable root from nullable type arguments. */
public class MemberDeclarationBoundsTests {

  // D infers diamond calls; fixed-owner and explicit constructor type arguments belong to E.
  @Test
  public void anonymousDiamondConstructorsRespectDeclarationBoundPaths() {
    CompilationTestHelper.newInstance(NullAway.class, getClass())
        .setArgs(
            JSpecifyJavacConfig.withJSpecifyModeArgs(
                java.util.List.of("-XepOpt:NullAway:OnlyNullMarked=true")))
        .addSourceLines(
            "Test.java",
            """
            import java.util.List;
            import org.jspecify.annotations.NullMarked;
            import org.jspecify.annotations.Nullable;
            @NullMarked
            class Test {
              static class NullableRoot<C> {
                <T extends @Nullable Object> NullableRoot(T value) {}
              }
              static class NullableElement<C> {
                <T extends List<@Nullable String>> NullableElement(T value) {}
              }
              static class NonNullElement<C> {
                <T extends List<String>> NonNullElement(T value) {}
              }
              void ordinaryDiamondNullableRoot(@Nullable String value) {
                new NullableRoot<>(value);
              }
              void anonymousDiamondNullableRoot(@Nullable String value) {
                new NullableRoot<>(value) {};
              }
              void anonymousDiamondNonNullRootControl(String value) {
                new NullableRoot<>(value) {};
              }
              void anonymousDiamondNullableElementWithNonNullRoot(List<@Nullable String> value) {
                new NullableElement<>(value) {};
              }
              void anonymousDiamondNestedBoundRejectsNullableRoot(
                  @Nullable List<@Nullable String> value) {
                // BUG: Diagnostic contains: inference failure
                new NullableElement<>(value) {};
              }
              void anonymousDiamondNonNullElementControl(List<String> value) {
                new NonNullElement<>(value) {};
              }
              void anonymousDiamondNonNullElementRejectsNullableRoot(@Nullable List<String> value) {
                // BUG: Diagnostic contains: inference failure
                new NonNullElement<>(value) {};
              }
            }
            """)
        .doTest();
  }

  @Test
  public void strippedDeclarationBoundsAreRestoredWithoutMutatingInputs() {
    CompilationTestHelper.newInstance(DeclarationBoundsChecker.class, getClass())
        .setArgs(java.util.List.of(JSpecifyJavacConfig.ADD_TYPE_ANNOTATIONS_FLAG))
        .addSourceLines(
            "Test.java",
            """
            import java.util.List;
            import org.jspecify.annotations.NonNull;
            import org.jspecify.annotations.NullMarked;
            import org.jspecify.annotations.Nullable;
            @NullMarked
            class Test {
              static <T extends @Nullable Object> void restoreNullableRoot(T value) {}
              static <T extends @NonNull Object> void restoreNonNullRoot(T value) {}
              static <T extends List<@Nullable String>> void restoreNullableElement(T value) {}
              static <T extends List<@NonNull String>> void restoreNonNullElement(T value) {}
              static <U, T extends List<@Nullable String>> void restoreSecondParameter(T value) {}
              static <T extends List<String>> void unchangedUnannotatedBound(T value) {}
            }
            """)
        .doTest();
  }

  /** Exercises the changed branch even on javac versions that retain source bound metadata. */
  @BugPattern(summary = "Checks member declaration bound restoration", severity = SUGGESTION)
  public static final class DeclarationBoundsChecker extends BugChecker
      implements BugChecker.MethodTreeMatcher {
    private final Config config =
        new NullAway(
                ErrorProneFlags.fromMap(
                    Map.of("NullAway:OnlyNullMarked", "true", "NullAway:JSpecifyMode", "true")))
            .getConfig();

    /** Turns each assertion into a diagnostic so later fixture methods are still checked. */
    @Override
    public Description matchMethod(MethodTree tree, VisitorState state) {
      try {
        checkMethod(tree, state);
        return NO_MATCH;
      } catch (AssertionError failure) {
        return buildDescription(tree)
            .setMessage(tree.getName() + ": " + failure.getMessage())
            .build();
      }
    }

    /** Copies raw attributes onto a detached method whose bound metadata has been stripped. */
    private void checkMethod(MethodTree tree, VisitorState state) {
      Symbol.MethodSymbol original = ASTHelpers.getSymbol(tree);
      if (original == null || !(original.type instanceof Type.ForAll declaration)) {
        return;
      }
      String scenario = tree.getName().toString();
      int parameterIndex = scenario.equals("restoreSecondParameter") ? 1 : 0;
      boolean unchanged = scenario.equals("unchangedUnannotatedBound");
      boolean nested = !scenario.endsWith("Root");
      boolean nullable =
          !scenario.equals("restoreNonNullRoot") && !scenario.equals("restoreNonNullElement");
      List<Attribute.TypeCompound> originalAttributes = original.getRawTypeAttributes();
      ListBuffer<Type> originalBounds = new ListBuffer<>();
      ListBuffer<Type> detachedVariables = new ListBuffer<>();
      Map<Element, Type.TypeVar> substitutions = new LinkedHashMap<>();
      for (Type variable : declaration.tvars) {
        Type.TypeVar source = (Type.TypeVar) variable;
        originalBounds.append(source.getUpperBound());
        Type.TypeVar detached =
            TYPE_METADATA_BUILDER.createDetachedTypeVar(
                source, stripClassAnnotations(source.getUpperBound()));
        detachedVariables.append(detached);
        substitutions.put(variable.asElement(), detached);
      }
      List<Type> variables = detachedVariables.toList();
      Type executable =
          TypeSubstitutionUtils.substituteTypeVariables(
              declaration.qtype, substitutions, state.getTypes(), config);
      Type.ForAll stripped = new Type.ForAll(variables, executable);
      Symbol.MethodSymbol member =
          new Symbol.MethodSymbol(original.flags(), original.name, stripped, original.owner);
      member.appendUniqueTypeAttributes(originalAttributes);
      Type.TypeVar strippedVariable = (Type.TypeVar) variables.get(parameterIndex);
      Type strippedBound = strippedVariable.getUpperBound();
      String context = scenario + ": stripped=" + stripped + "; raw=" + originalAttributes;
      assertWithMessage(context).that(member).isNotSameInstanceAs(original);
      assertWithMessage(context)
          .that(member.getRawTypeAttributes())
          .containsExactlyElementsIn(originalAttributes)
          .inOrder();
      assertEmptyClassAnnotations(strippedBound, context);

      if (!unchanged) {
        int matchingAttributes = 0;
        for (Attribute.TypeCompound annotation : originalAttributes) {
          if (annotation.position.type != TargetType.METHOD_TYPE_PARAMETER_BOUND) {
            continue;
          }
          matchingAttributes++;
          assertWithMessage(context)
              .that(annotation.position.parameter_index)
              .isEqualTo(parameterIndex);
          // Object is a class bound (slot 0); a sole List interface bound occupies slot 1.
          assertWithMessage(context)
              .that(annotation.position.bound_index)
              .isEqualTo(nested ? 1 : 0);
          if (nested) {
            assertWithMessage(context).that(annotation.position.location).hasSize(1);
            assertWithMessage(context)
                .that(annotation.position.location.head.tag)
                .isEqualTo(TypePathEntryKind.TYPE_ARGUMENT);
            assertWithMessage(context).that(annotation.position.location.head.arg).isEqualTo(0);
          } else {
            assertWithMessage(context).that(annotation.position.location).isEmpty();
          }
          assertWithMessage(context)
              .that(annotation.type.tsym.getQualifiedName().toString())
              .isEqualTo(
                  nullable
                      ? "org.jspecify.annotations.Nullable"
                      : "org.jspecify.annotations.NonNull");
        }
        assertWithMessage(context).that(matchingAttributes).isEqualTo(1);
      }

      Type result =
          TypeSubstitutionUtils.restoreMemberDeclarationBounds(state.getTypes(), member, config);
      context += "; restored=" + result;
      assertWithMessage(context).that(result).isInstanceOf(Type.ForAll.class);
      if (unchanged) {
        assertWithMessage(context).that(result).isSameInstanceAs(stripped);
      } else {
        // Returning member.type cannot satisfy this assertion, even if natural calls still pass.
        assertWithMessage(context).that(result).isNotSameInstanceAs(stripped);
        Type.ForAll restored = (Type.ForAll) result;
        Type.TypeVar restoredVariable = (Type.TypeVar) restored.tvars.get(parameterIndex);
        Type restoredBound = restoredVariable.getUpperBound();
        assertWithMessage(context).that(restoredVariable).isNotSameInstanceAs(strippedVariable);
        assertWithMessage(context).that(restoredBound).isNotSameInstanceAs(strippedBound);
        assertWithMessage(context)
            .that(state.getTypes().isSameType(restoredBound, strippedBound))
            .isTrue();
        Type annotatedPosition = nested ? restoredBound.getTypeArguments().head : restoredBound;
        assertWithMessage(context).that(annotatedPosition.getAnnotationMirrors()).hasSize(1);
        assertWithMessage(context)
            .that(GenericsUtils.isAnnotatedAsNullable(annotatedPosition, config))
            .isEqualTo(nullable);
        assertWithMessage(context)
            .that(GenericsUtils.isAnnotatedAsNonNull(annotatedPosition, config))
            .isEqualTo(!nullable);
        if (nested) {
          assertWithMessage(context).that(restoredBound.getAnnotationMirrors()).isEmpty();
          assertWithMessage(context)
              .that(GenericsUtils.isAnnotatedAsNullable(restoredBound, config))
              .isFalse();
        }
        if (parameterIndex == 1) {
          assertEmptyClassAnnotations(
              ((Type.TypeVar) restored.tvars.head).getUpperBound(), context);
        }
        // A later mutation of the returned view must not rewrite either input declaration.
        restoredVariable.setUpperBound(state.getSymtab().objectType);
      }
      assertWithMessage(context).that(member.type).isSameInstanceAs(stripped);
      assertWithMessage(context)
          .that(strippedVariable.getUpperBound())
          .isSameInstanceAs(strippedBound);
      assertEmptyClassAnnotations(strippedBound, context);
      assertWithMessage(context).that(original.type).isSameInstanceAs(declaration);
      for (int i = 0; i < declaration.tvars.size(); i++) {
        assertWithMessage(context)
            .that(((Type.TypeVar) declaration.tvars.get(i)).getUpperBound())
            .isSameInstanceAs(originalBounds.toList().get(i));
      }
      assertWithMessage(context)
          .that(original.getRawTypeAttributes())
          .containsExactlyElementsIn(originalAttributes)
          .inOrder();
      assertWithMessage(context)
          .that(member.getRawTypeAttributes())
          .containsExactlyElementsIn(originalAttributes)
          .inOrder();
    }

    /**
     * Removes annotations from these Object/List/String fixtures without changing javac objects.
     */
    private static Type stripClassAnnotations(Type type) {
      if (!(type instanceof Type.ClassType classType)) {
        return type;
      }
      ListBuffer<Type> arguments = new ListBuffer<>();
      for (Type argument : classType.getTypeArguments()) {
        arguments.append(stripClassAnnotations(argument));
      }
      Type copy =
          TYPE_METADATA_BUILDER.createClassType(
              classType, stripClassAnnotations(classType.getEnclosingType()), arguments.toList());
      return TYPE_METADATA_BUILDER.cloneTypeWithMetadata(
          copy, TYPE_METADATA_BUILDER.create(List.nil()));
    }

    /** Verifies stripping and input preservation at every class node, not merely the bound root. */
    private static void assertEmptyClassAnnotations(Type type, String context) {
      if (!(type instanceof Type.ClassType classType)) {
        return;
      }
      assertWithMessage(context).that(type.getAnnotationMirrors()).isEmpty();
      for (Type argument : classType.getTypeArguments()) {
        assertEmptyClassAnnotations(argument, context);
      }
      assertEmptyClassAnnotations(classType.getEnclosingType(), context);
    }
  }
}
