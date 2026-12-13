package com.uber.nullaway.generics;

import static com.uber.nullaway.generics.TypeMetadataBuilder.TYPE_METADATA_BUILDER;

import com.google.errorprone.VisitorState;
import com.google.errorprone.suppliers.Supplier;
import com.sun.tools.javac.code.Attribute;
import com.sun.tools.javac.code.BoundKind;
import com.sun.tools.javac.code.Symbol;
import com.sun.tools.javac.code.Symtab;
import com.sun.tools.javac.code.Type;
import com.sun.tools.javac.util.List;
import com.sun.tools.javac.util.Names;
import com.uber.nullaway.Config;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.Map;

/**
 * Marks type uses whose nullness is unspecified in unmarked declarations with a synthetic type
 * annotation. The nested nullness comparisons accept either nullness at a marked component and
 * still compare its nested components.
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

  /** Identifies a direct supertype clause independently of javac's type instances. */
  private record SupertypeClause(Symbol.ClassSymbol declaringClass, Symbol.TypeSymbol supertype) {}

  private final Config config;
  private final Attribute.TypeCompound marker;

  private UnspecifiedNullness(Config config, Type markerType) {
    this.config = config;
    this.marker = new Attribute.TypeCompound(markerType, List.nil(), null);
  }

  /**
   * Marks unqualified type arguments, array elements, and wildcard bounds in an unmarked method
   * signature before substitution. A bare wildcard carries the marker for its implicit bound.
   * Preserves explicit nullness annotations, root parameter and return nullness, and method
   * type-variable bounds. Reuses the result for the same declaration type within a compilation.
   */
  static Type markMethodType(Type declarationType, VisitorState state, Config config) {
    return MARKED_METHOD_TYPES
        .get(state)
        .computeIfAbsent(
            declarationType,
            type -> new UnspecifiedNullness(config, MARKER.get(state)).visit(type, false));
  }

  /**
   * Marks unspecified components of a direct supertype from an unmarked declaration. Reuses the
   * same marked type for the clause throughout the compilation.
   */
  static Type markSupertype(
      Symbol.ClassSymbol declaringClass,
      Type declaredSupertype,
      VisitorState state,
      Config config) {
    return MARKED_SUPERTYPES
        .get(state)
        .computeIfAbsent(
            new SupertypeClause(declaringClass, declaredSupertype.tsym),
            unused ->
                new UnspecifiedNullness(config, MARKER.get(state)).visit(declaredSupertype, false));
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
    return markRoot ? markIfUnqualified(withMarkedChildren) : withMarkedChildren;
  }

  @Override
  public Type visitArrayType(Type.ArrayType type, Boolean markRoot) {
    Type withMarkedElement = super.visitArrayType(type, true);
    return markRoot ? markIfUnqualified(withMarkedElement) : withMarkedElement;
  }

  @Override
  public Type visitWildcardType(Type.WildcardType type, Boolean markRoot) {
    if (type.kind != BoundKind.UNBOUND) {
      return super.visitWildcardType(type, true);
    }
    // The marker on a bare wildcard describes its implicit bound at this use site.
    return addMarker(type);
  }

  @Override
  public Type visitTypeVar(Type.TypeVar type, Boolean markRoot) {
    return markRoot ? markIfUnqualified(type) : type;
  }

  /** Adds the marker to a type use whose declaration supplies no nullness annotation. */
  private Type markIfUnqualified(Type type) {
    if (GenericsUtils.isAnnotatedAsNullable(type, config)
        || GenericsUtils.isAnnotatedAsNonNull(type, config)) {
      return type;
    }
    return addMarker(type);
  }

  /** Attaches the marker while preserving the type's other annotations. */
  private Type addMarker(Type type) {
    return TYPE_METADATA_BUILDER.cloneTypeWithMetadata(
        type, TYPE_METADATA_BUILDER.create(type.getAnnotationMirrors().prepend(marker)));
  }
}
