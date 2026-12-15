package com.uber.nullaway.generics;

import static java.util.stream.Collectors.joining;

import com.google.errorprone.VisitorState;
import com.google.errorprone.util.ASTHelpers;
import com.sun.tools.javac.code.Attribute;
import com.sun.tools.javac.code.BoundKind;
import com.sun.tools.javac.code.Type;
import com.sun.tools.javac.code.Types;
import com.uber.nullaway.Config;
import org.jspecify.annotations.Nullable;

/**
 * A visitor that pretty prints a generic type including its type-use nullability annotations, for
 * use in error messages.
 *
 * <p>This code is a modified and extended version of code in {@link
 * com.google.errorprone.util.Signatures}
 */
final class GenericTypePrettyPrintingVisitor extends Types.DefaultTypeVisitor<String, Boolean> {

  private final VisitorState state;
  private final @Nullable Config nonNullAnnotationConfig;

  /**
   * With a configuration, prints non-null annotations and non-null defaults on nested types. The
   * visitor argument is true at type arguments, array elements, and wildcard bounds.
   */
  GenericTypePrettyPrintingVisitor(VisitorState state, @Nullable Config nonNullAnnotationConfig) {
    this.state = state;
    this.nonNullAnnotationConfig = nonNullAnnotationConfig;
  }

  @Override
  public String visitWildcardType(Type.WildcardType t, Boolean unused) {
    StringBuilder sb = new StringBuilder();
    sb.append(t.kind);
    if (t.kind != BoundKind.UNBOUND) {
      sb.append(t.type.accept(this, true));
    }
    return sb.toString();
  }

  @Override
  public String visitClassType(Type.ClassType t, Boolean nested) {
    if (t.isIntersection()) {
      return prettyIntersectionType((Type.IntersectionClassType) t);
    }
    if (t.tsym.isAnonymous()) {
      // eventually, we could probably do even better formatting here, but this provides all the
      // needed information for now
      return t.toString();
    }
    StringBuilder sb = new StringBuilder();
    Type enclosingType = t.getEnclosingType();
    if (!ASTHelpers.isSameType(enclosingType, Type.noType, state)) {
      sb.append(enclosingType.accept(this, false)).append('.');
    }
    appendNullnessAnnotation(t, sb, nested);
    sb.append(t.tsym.getSimpleName());
    if (t.getTypeArguments().nonEmpty()) {
      sb.append('<');
      sb.append(
          t.getTypeArguments().stream().map(a -> a.accept(this, true)).collect(joining(", ")));
      sb.append(">");
    }
    return sb.toString();
  }

  /**
   * Prints the nullness of a component. Only nested class and array types have an implicit non-null
   * default here. A bare type variable can still admit null through its type argument.
   */
  private void appendNullnessAnnotation(Type t, StringBuilder sb, boolean useNonNullDefault) {
    if (nonNullAnnotationConfig != null) {
      if (GenericsUtils.isAnnotatedAsNullable(t, nonNullAnnotationConfig)) {
        sb.append("@Nullable ");
      } else if (GenericsUtils.isAnnotatedAsNonNull(t, nonNullAnnotationConfig)
          || (useNonNullDefault && !UnspecifiedNullness.isUnspecified(t))) {
        sb.append("@NonNull ");
      }
      return;
    }
    for (Attribute.TypeCompound compound : t.getAnnotationMirrors()) {
      String annotName = compound.type.accept(this, false);
      if ("Nullable".equals(annotName)) {
        sb.append("@Nullable ");
        return;
      }
    }
  }

  @Override
  public String visitTypeVar(Type.TypeVar t, Boolean unused) {
    StringBuilder sb = new StringBuilder();
    appendNullnessAnnotation(t, sb, false);
    sb.append(t.tsym.getSimpleName());
    return sb.toString();
  }

  private String prettyIntersectionType(Type.IntersectionClassType t) {
    return t.getBounds().stream()
        .map(type -> ((Type) type).accept(this, false))
        .collect(joining(" & "));
  }

  @Override
  public String visitCapturedType(Type.CapturedType t, Boolean unused) {
    StringBuilder sb = new StringBuilder();
    appendNullnessAnnotation(t, sb, false);
    sb.append("capture of ");
    sb.append(t.wildcard.accept(this, false));
    return sb.toString();
  }

  @Override
  public String visitArrayType(Type.ArrayType t, Boolean nested) {
    StringBuilder sb = new StringBuilder();
    sb.append(t.elemtype.accept(this, true)).append(' ');
    appendNullnessAnnotation(t, sb, nested);
    return sb.append("[]").toString();
  }

  @Override
  public String visitErrorType(Type.ErrorType t, Boolean unused) {
    // this arises for our synthetic @Nullable and @NonNull annotations; we just return the simple
    // name
    return t.tsym.getSimpleName().toString();
  }

  @Override
  public String visitType(Type t, Boolean unused) {
    return t.toString();
  }
}
