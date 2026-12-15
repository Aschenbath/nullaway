package com.uber.nullaway.generics;

import com.google.common.base.Equivalence;
import com.sun.tools.javac.code.Symbol;
import com.sun.tools.javac.code.Type;
import com.sun.tools.javac.code.Types;
import com.uber.nullaway.Config;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Deque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.BiFunction;
import javax.lang.model.type.DeclaredType;
import org.jspecify.annotations.Nullable;

/**
 * Utility to deal with nullability annotations within {@code extends} or {@code implements} clauses
 * in class declarations, e.g., {@code class Foo extends Supplier<@Nullable T2>}.
 */
public class ClassDeclarationNullnessAnnotUtils {

  /**
   * Returns the type of {@code subtype} viewed as {@code supertypeSymbol}, preserving explicit
   * nullness annotations in {@code extends} and {@code implements} clauses.
   *
   * <p>This method differs from {@link Types#asSuper(Type, Symbol)} in that it applies each
   * inheritance-edge substitution separately with NullAway's annotation-preserving substitution.
   * Consequently, it preserves annotations nested inside a type argument, such as the annotation in
   * {@code class C<T> implements I<List<@Nullable T>>}.
   *
   * @param subtype the type to start from
   * @param supertypeSymbol the symbol of the desired supertype
   * @param types the types instance
   * @param config the NullAway config
   * @return the annotated supertype, or {@code null} if no inheritance path exists or a raw type
   *     prevents annotation-preserving substitution
   */
  public static @Nullable Type getAnnotatedSupertype(
      DeclaredType subtype, Symbol.ClassSymbol supertypeSymbol, Types types, Config config) {
    return getAnnotatedSupertype(subtype, supertypeSymbol, types, config, null);
  }

  /**
   * Returns the subtype as the requested supertype, preserving explicit nullness annotations in
   * {@code extends} and {@code implements} clauses.
   *
   * @param subtype the starting type whose type arguments are substituted along the inheritance
   *     path
   * @param supertypeSymbol the class or interface symbol that identifies the end of the path
   * @param types the javac type utilities for finding direct supertypes and substituting type
   *     arguments
   * @param config the NullAway configuration used to interpret nullness annotations during
   *     substitution
   * @param prepareSupertype a function that receives the class or interface declaring each {@code
   *     extends} or {@code implements} clause and the declared supertype. It returns a possibly
   *     modified supertype to substitute into. Pass {@code null} to use the declared supertype
   *     directly.
   * @return the annotated supertype, or {@code null} if no inheritance path exists or a raw type
   *     prevents annotation-preserving substitution
   */
  static @Nullable Type getAnnotatedSupertype(
      DeclaredType subtype,
      Symbol.ClassSymbol supertypeSymbol,
      Types types,
      Config config,
      @Nullable BiFunction<Symbol.ClassSymbol, Type, Type> prepareSupertype) {
    Type currentType = (Type) subtype;
    if (currentType.tsym.equals(supertypeSymbol)) {
      return currentType;
    }
    List<DeclaredType> path = inheritancePath(subtype, supertypeSymbol, types);
    if (path.isEmpty()) {
      return null;
    }
    for (int i = 1; i < path.size(); i++) {
      Type.ClassType currentClassType = (Type.ClassType) currentType;
      if (currentClassType.isRaw()) {
        return null;
      }
      currentType =
          substituteSupertype(
              currentClassType, (Type) path.get(i), types, config, prepareSupertype);
    }
    return currentType;
  }

  /**
   * Returns the distinct parameterizations of the declaring supertype reachable through
   * parameterized inheritance paths. Equivalent paths share work even when javac creates fresh
   * types for them.
   */
  static List<Type> getDistinctAnnotatedSupertypes(
      Type.ClassType subtype,
      Symbol.ClassSymbol owner,
      Types types,
      Config config,
      BiFunction<Symbol.ClassSymbol, Type, Type> prepareSupertype) {
    List<Type> result = new ArrayList<>();
    Deque<Type.ClassType> pending = new ArrayDeque<>();
    Set<Integer> visited = new HashSet<>();
    Map<Symbol.TypeSymbol, Boolean> reachesOwner = new HashMap<>();
    Parameterizations parameterizations = new Parameterizations(config);
    pending.add(subtype);
    while (!pending.isEmpty()) {
      Type.ClassType current = pending.removeFirst();
      if (current.isRaw() || !visited.add(parameterizations.id(current))) {
        continue;
      }
      Symbol.ClassSymbol currentSymbol = (Symbol.ClassSymbol) current.tsym;
      if (currentSymbol.equals(owner)) {
        result.add(current);
        continue;
      }
      for (Type declaredSupertype : types.directSupertypes(currentSymbol.type)) {
        // The compiler caches its symbol closure. Prune branches before constructing annotated
        // parameterizations, which can fan out even where none can reach the overridden owner.
        if (reachesOwner.computeIfAbsent(
            declaredSupertype.tsym,
            symbol ->
                types.closure(symbol.type).stream().anyMatch(type -> type.tsym.equals(owner)))) {
          pending.addLast(
              substituteSupertype(current, declaredSupertype, types, config, prepareSupertype));
        }
      }
    }
    return List.copyOf(result);
  }

  /** Substitutes the current type's actual arguments into a direct superclass or interface. */
  private static Type.ClassType substituteSupertype(
      Type.ClassType current,
      Type declaredSupertype,
      Types types,
      Config config,
      @Nullable BiFunction<Symbol.ClassSymbol, Type, Type> prepareSupertype) {
    // javac represents intersection bounds as supertypes of a synthetic class.
    if (prepareSupertype != null && !current.isIntersection()) {
      declaredSupertype =
          prepareSupertype.apply((Symbol.ClassSymbol) current.tsym, declaredSupertype);
    }
    return (Type.ClassType)
        TypeSubstitutionUtils.subst(
            types, declaredSupertype, current.tsym.type.allparams(), current.allparams(), config);
  }

  /** Interns type shapes with their nullness operators, hashing shared argument trees once. */
  private static final class Parameterizations {
    private enum Operator {
      UNSPECIFIED,
      NULLABLE,
      NON_NULL,
      DEFAULT
    }

    /**
     * Describes a type using interned identifiers for its components. A null head represents {@link
     * Type#noType}, the absent enclosing type of a top-level class.
     */
    private record Shape(@Nullable Object head, Operator operator, List<Integer> components) {}

    private final Config config;
    private final IdentityHashMap<Type, Integer> byIdentity = new IdentityHashMap<>();
    private final Map<Shape, Integer> byShape = new HashMap<>();

    private Parameterizations(Config config) {
      this.config = config;
    }

    /** Gets the identifier for this type in the current inheritance traversal. */
    private int id(Type type) {
      // Recursive calls populate byIdentity too, so computeIfAbsent is unsuitable here.
      Integer previous = byIdentity.get(type);
      if (previous != null) {
        return previous;
      }
      int id = byShape.computeIfAbsent(shape(type), unused -> byShape.size());
      byIdentity.put(type, id);
      return id;
    }

    /** Includes the enclosing type and wildcard kind so differing contracts stay distinct. */
    private Shape shape(Type type) {
      Operator operator = operator(type);
      if (type instanceof Type.CapturedType) {
        // Detached copies can share a symbol but have different, possibly recursive bounds.
        return new Shape(Equivalence.identity().wrap(type), operator, List.of());
      }
      if (type instanceof Type.IntersectionClassType intersection) {
        return new Shape(
            type.getTag(),
            operator,
            intersection.getExplicitComponents().stream().map(this::id).toList());
      }
      if (type instanceof Type.ClassType classType) {
        List<Integer> components = new ArrayList<>(classType.getTypeArguments().size() + 1);
        components.add(id(classType.getEnclosingType()));
        for (Type argument : classType.getTypeArguments()) {
          components.add(id(argument));
        }
        return new Shape(type.tsym, operator, components);
      }
      if (type instanceof Type.ArrayType array) {
        return new Shape(type.getTag(), operator, List.of(id(array.elemtype)));
      }
      if (type instanceof Type.WildcardType wildcard) {
        return new Shape(wildcard.kind, operator, List.of(id(wildcard.type)));
      }
      return new Shape(type.tsym, operator, List.of());
    }

    /** Distinguishes the operators used by override substitution and comparison. */
    private Operator operator(Type type) {
      if (UnspecifiedNullness.isUnspecified(type)) {
        return Operator.UNSPECIFIED;
      }
      if (GenericsUtils.isAnnotatedAsNullable(type, config)) {
        return Operator.NULLABLE;
      }
      return GenericsUtils.isAnnotatedAsNonNull(type, config)
          ? Operator.NON_NULL
          : Operator.DEFAULT;
    }
  }

  private static boolean dfsWithFormals(
      Type.ClassType currentFormal,
      Symbol.ClassSymbol targetOwner,
      Types types,
      List<DeclaredType> out,
      Set<Symbol.ClassSymbol> seen) {

    if (!seen.add((Symbol.ClassSymbol) currentFormal.tsym)) {
      return false; // avoid visiting paths redundantly
    }

    for (Type supFormal : types.directSupertypes(currentFormal)) {
      DeclaredType dt = (DeclaredType) supFormal; // version from the extends / implements clause
      if (dt.asElement().equals(targetOwner)) {
        out.add(dt);
        return true;
      }
      if (dfsWithFormals((Type.ClassType) ((Type) dt).tsym.type, targetOwner, types, out, seen)) {
        out.add(dt);
        return true;
      }
    }
    return false;
  }

  /**
   * Computes the inheritance path from {@code t} to {@code supertypeSymbol}. Each {@link
   * DeclaredType} in the list is the type as it appears in the relevant {@code extends} or {@code
   * implements} clause along the path, including any annotations on type arguments in the clauses.
   *
   * @param t the type to start from
   * @param supertypeSymbol the supertype symbol
   * @param types the types instance
   * @return the inheritance path from {@code t} to {@code supertypeSymbol}
   */
  private static List<DeclaredType> inheritancePath(
      DeclaredType t, Symbol.ClassSymbol supertypeSymbol, Types types) {
    List<DeclaredType> reversed = new ArrayList<>();
    if (dfsWithFormals(
        (Type.ClassType) ((Type) t).tsym.type, supertypeSymbol, types, reversed, new HashSet<>())) {

      Collections.reverse(reversed);
      // prepend the concrete start‑type
      List<DeclaredType> res = new ArrayList<>(reversed.size() + 1);
      res.add(t);
      res.addAll(reversed);
      return Collections.unmodifiableList(res);
    }
    return Collections.emptyList();
  }
}
