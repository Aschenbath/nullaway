package com.uber.nullaway.generics;

import static com.uber.nullaway.generics.TypeMetadataBuilder.TYPE_METADATA_BUILDER;

import com.google.errorprone.VisitorState;
import com.google.errorprone.suppliers.Supplier;
import com.sun.tools.javac.code.Attribute;
import com.sun.tools.javac.code.BoundKind;
import com.sun.tools.javac.code.Symbol;
import com.sun.tools.javac.code.Symtab;
import com.sun.tools.javac.code.Type;
import com.sun.tools.javac.code.TypeTag;
import com.sun.tools.javac.util.List;
import com.sun.tools.javac.util.Names;
import com.uber.nullaway.CodeAnnotationInfo;
import com.uber.nullaway.Config;
import com.uber.nullaway.handlers.Handler;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.Map;

/**
 * Prepares nested types in declarations for override substitution. An unspecified component accepts
 * either nullness while its nested components still participate in the comparison.
 */
@SuppressWarnings({"ReferenceEquality", "TypeEquals"}) // Compare javac type objects by identity.
final class UnspecifiedNullness extends Type.StructuralTypeMapping<Boolean> {
  private static final String MARKER_NAME = "nullaway.synthetic.UnspecifiedNullness";

  private static final Supplier<Type> MARKER =
      VisitorState.memoize(
          state -> {
            Names names = Names.instance(state.context);
            Symbol.PackageSymbol owner =
                new Symbol.PackageSymbol(
                    names.fromString("nullaway.synthetic"),
                    Symtab.instance(state.context).noSymbol);
            return new Type.ErrorType(names.fromString("UnspecifiedNullness"), owner, Type.noType);
          });

  private static final Supplier<Map<Type, Type>> MARKED_METHOD_TYPES =
      VisitorState.memoize(state -> new IdentityHashMap<>());

  private static final Supplier<Map<SupertypeClause, Type>> MARKED_SUPERTYPES =
      VisitorState.memoize(state -> new HashMap<>());

  private static final Supplier<Map<Symbol.TypeSymbol, Boolean>> NULL_EXCLUSIVE_BOUNDS =
      VisitorState.memoize(state -> new HashMap<>());

  /** Identifies a direct supertype clause independently of javac's type instances. */
  private record SupertypeClause(Symbol.ClassSymbol declaringClass, Symbol.TypeSymbol supertype) {}

  private final Config config;
  private final VisitorState state;
  private final Handler handler;
  private final boolean unmarked;
  private final Attribute.TypeCompound marker;

  private UnspecifiedNullness(
      VisitorState state, Config config, Handler handler, boolean unmarked) {
    this.state = state;
    this.config = config;
    this.handler = handler;
    this.unmarked = unmarked;
    this.marker = new Attribute.TypeCompound(MARKER.get(state), List.nil(), null);
  }

  /**
   * Prepares nested components of a method signature in its declaration scope before substitution.
   * Preserves root parameter and return nullness and method type-variable bounds. Reuses the result
   * for the same declaration type within a compilation.
   */
  static Type prepareMethodType(
      Symbol.MethodSymbol method, VisitorState state, Config config, Handler handler) {
    return MARKED_METHOD_TYPES
        .get(state)
        .computeIfAbsent(
            method.type,
            type -> {
              boolean unmarked =
                  CodeAnnotationInfo.instance(state.context)
                      .isSymbolUnannotated(method, config, handler);
              return new UnspecifiedNullness(state, config, handler, unmarked).visit(type, false);
            });
  }

  /**
   * Prepares nested components of a direct supertype in the scope of the class that declares the
   * clause. Reuses the result for that clause throughout the compilation.
   */
  static Type prepareSupertype(
      Symbol.ClassSymbol declaringClass,
      Type declaredSupertype,
      VisitorState state,
      Config config,
      Handler handler) {
    return MARKED_SUPERTYPES
        .get(state)
        .computeIfAbsent(
            new SupertypeClause(declaringClass, declaredSupertype.tsym),
            unused -> {
              boolean unmarked =
                  !CodeAnnotationInfo.instance(state.context)
                      .isClassNullAnnotated(declaringClass, config, handler);
              return new UnspecifiedNullness(state, config, handler, unmarked)
                  .visit(declaredSupertype, false);
            });
  }

  /** Returns whether the annotation represents unspecified nullness. */
  static boolean isMarker(Type annotationType) {
    return annotationType.tsym.getQualifiedName().contentEquals(MARKER_NAME);
  }

  /** Returns whether the top-level nullness of either type is unspecified. */
  static boolean eitherUnspecified(Type first, Type second) {
    return isUnspecified(first) || isUnspecified(second);
  }

  /** Returns whether the type has unspecified nullness at its root. */
  static boolean isUnspecified(Type type) {
    return type.getAnnotationMirrors().stream().anyMatch(annotation -> isMarker(annotation.type));
  }

  /** Retains the original type variables when marking a generic method's signature. */
  @Override
  public Type visitForAll(Type.ForAll type, Boolean markRoot) {
    Type signature = visit(type.qtype, markRoot);
    return signature == type.qtype ? type : new Type.ForAll(type.tvars, signature);
  }

  @Override
  public Type visitClassType(Type.ClassType type, Boolean markRoot) {
    Type enclosing = type.getEnclosingType();
    Type markedEnclosing = visit(enclosing, false);
    List<Type> arguments = type.getTypeArguments();
    List<Type> markedArguments = arguments.map(argument -> visit(argument, true));
    Type withMarkedChildren =
        enclosing == markedEnclosing && arguments == markedArguments
            ? type
            : TYPE_METADATA_BUILDER.createClassType(type, markedEnclosing, markedArguments);
    return markRoot ? prepareComponent(withMarkedChildren) : withMarkedChildren;
  }

  @Override
  public Type visitArrayType(Type.ArrayType type, Boolean markRoot) {
    Type withMarkedElement = super.visitArrayType(type, true);
    return markRoot ? prepareComponent(withMarkedElement) : withMarkedElement;
  }

  @Override
  public Type visitWildcardType(Type.WildcardType type, Boolean markRoot) {
    if (type.kind != BoundKind.UNBOUND) {
      return super.visitWildcardType(type, true);
    }
    // The marker on a bare wildcard describes its implicit bound at this use site.
    return unmarked ? addMarker(type) : type;
  }

  @Override
  public Type visitTypeVar(Type.TypeVar type, Boolean markRoot) {
    return markRoot ? prepareComponent(type) : type;
  }

  /** Determines the component's annotated or default operator before substitution. */
  private Type prepareComponent(Type type) {
    if (GenericsUtils.isAnnotatedAsNullable(type, config)
        || GenericsUtils.isAnnotatedAsNonNull(type, config)) {
      return type;
    }
    if (unmarked) {
      return addMarker(type);
    }
    if (type instanceof Type.TypeVar typeVar && hasNullExclusiveBound(typeVar.tsym)) {
      // Restoration applies this operator to the substituted argument's root.
      return TypeSubstitutionUtils.typeWithAnnot(
          type, GenericsChecks.getSyntheticNonNullAnnotType(state));
    }
    return type;
  }

  /** Returns whether the canonical formal's upper bound excludes null in all worlds. */
  private boolean hasNullExclusiveBound(Symbol.TypeSymbol variable) {
    Map<Symbol.TypeSymbol, Boolean> bounds = NULL_EXCLUSIVE_BOUNDS.get(state);
    Boolean cached = bounds.get(variable);
    if (cached != null) {
      return cached;
    }
    // An incomplete proof cannot establish null exclusivity if an erroneous bound is cyclic.
    bounds.put(variable, false);
    Type bound = variable.type.getUpperBound();
    boolean result =
        !GenericsUtils.hasNullableUpperBoundModel(variable, handler, state)
            && boundExcludesNull(
                bound,
                CodeAnnotationInfo.instance(state.context)
                    .isSymbolUnannotated(variable.owner, config, handler));
    bounds.put(variable, result);
    return result;
  }

  /** Follows bound roots only. Nested type arguments do not establish root null exclusivity. */
  private boolean boundExcludesNull(Type bound, boolean boundUnmarked) {
    if (bound instanceof Type.IntersectionClassType intersection) {
      return intersection.getExplicitComponents().stream()
          .anyMatch(component -> boundExcludesNull(component, boundUnmarked));
    }
    if (GenericsUtils.isAnnotatedAsNullable(bound, config)) {
      return false;
    }
    if (GenericsUtils.isAnnotatedAsNonNull(bound, config)) {
      return true;
    }
    if (boundUnmarked) {
      return false;
    }
    return bound instanceof Type.TypeVar boundVariable
        ? hasNullExclusiveBound(boundVariable.tsym)
        : bound.hasTag(TypeTag.CLASS);
  }

  /** Attaches the marker while preserving the type's other annotations. */
  private Type addMarker(Type type) {
    return TYPE_METADATA_BUILDER.cloneTypeWithMetadata(
        type, TYPE_METADATA_BUILDER.create(type.getAnnotationMirrors().prepend(marker)));
  }
}
