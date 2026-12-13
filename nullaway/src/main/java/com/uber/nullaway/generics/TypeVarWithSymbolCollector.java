package com.uber.nullaway.generics;

import com.sun.tools.javac.code.Type;
import com.sun.tools.javac.code.Type.ArrayType;
import com.sun.tools.javac.code.Type.CapturedType;
import com.sun.tools.javac.code.Type.ClassType;
import com.sun.tools.javac.code.Type.ForAll;
import com.sun.tools.javac.code.Type.MethodType;
import com.sun.tools.javac.code.Type.TypeVar;
import com.sun.tools.javac.code.Type.WildcardType;
import com.sun.tools.javac.code.Types;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.LinkedHashSet;
import java.util.Objects;
import java.util.Set;
import java.util.function.Predicate;
import javax.lang.model.element.Element;
import org.jspecify.annotations.Nullable;

/**
 * Collects type-variable occurrences selected by symbol, including nested types and bounds.
 * Identity tracking stops recursive bounds while retaining annotation-distinct occurrences. Prefer
 * the static helpers for an independent scan; visitor instances accumulate results.
 */
public final class TypeVarWithSymbolCollector
    extends Types.DefaultTypeVisitor<@Nullable Void, @Nullable Void> {

  private final Predicate<Element> symbolPredicate;
  private final Set<TypeVar> matches = new LinkedHashSet<>();

  /** Creates a collector for occurrences of a single type variable symbol. */
  public TypeVarWithSymbolCollector(Element symbol) {
    this(candidate -> Objects.equals(candidate, symbol));
  }

  /** Collects type variables whose symbols satisfy {@code symbolPredicate}. */
  TypeVarWithSymbolCollector(Predicate<Element> symbolPredicate) {
    this.symbolPredicate = symbolPredicate;
  }

  /** Collects matching occurrences with a single cycle-safe traversal of {@code type}. */
  public static Set<TypeVar> collectMatching(Type type, Predicate<Element> symbolPredicate) {
    TypeVarWithSymbolCollector collector = new TypeVarWithSymbolCollector(symbolPredicate);
    collector.scan(type);
    return collector.getMatches();
  }

  /** Tests symbol membership without rescanning the type once for each candidate symbol. */
  public static boolean containsAny(Type type, Predicate<Element> symbolPredicate) {
    return !collectMatching(type, symbolPredicate).isEmpty();
  }

  private final Set<Type> seen = Collections.newSetFromMap(new IdentityHashMap<>());

  /** Walk a (possibly null) type. */
  private void scan(@Nullable Type t) {
    if (t != null && seen.add(t)) {
      t.accept(this, null);
    }
  }

  /** Returns an unmodifiable view of accumulated matches. */
  public Set<TypeVar> getMatches() {
    return Collections.unmodifiableSet(matches);
  }

  // ---- Core matching logic ----
  @Override
  public @Nullable Void visitTypeVar(TypeVar t, @Nullable Void p) {
    if (symbolPredicate.test(t.tsym)) {
      matches.add(t);
    }
    scan(t.getUpperBound());
    scan(t.getLowerBound());
    return null;
  }

  // ---- Common container types ----
  @Override
  public @Nullable Void visitClassType(ClassType t, @Nullable Void p) {
    if (t instanceof Type.IntersectionClassType intersection) {
      for (Type component : intersection.getExplicitComponents()) {
        scan(component);
      }
    }
    for (Type arg : t.getTypeArguments()) {
      scan(arg);
    }
    // For inner classes, the enclosing type may also carry args.
    scan(t.getEnclosingType());
    return null;
  }

  @Override
  public @Nullable Void visitArrayType(ArrayType t, @Nullable Void p) {
    scan(t.getComponentType());
    return null;
  }

  @Override
  public @Nullable Void visitWildcardType(WildcardType t, @Nullable Void p) {
    scan(t.getExtendsBound());
    scan(t.getSuperBound());
    return null;
  }

  @Override
  public @Nullable Void visitCapturedType(CapturedType t, @Nullable Void p) {
    scan(t.getUpperBound());
    scan(t.getLowerBound());
    scan(t.wildcard);
    return null;
  }

  // ---- Functional / executable types ----
  @Override
  public @Nullable Void visitMethodType(MethodType t, @Nullable Void p) {
    scan(t.getReturnType());
    for (Type pt : t.getParameterTypes()) {
      scan(pt);
    }
    for (Type thrown : t.getThrownTypes()) {
      scan(thrown);
    }
    return null;
  }

  @Override
  public @Nullable Void visitForAll(ForAll t, @Nullable Void p) {
    scan(t.qtype);
    for (Type type : t.getTypeArguments()) {
      scan(type);
    }
    return null;
  }

  // ---- Trivial / leaf types we don't need to descend into ----
  @Override
  public @Nullable Void visitType(Type t, @Nullable Void p) {
    // Fallback: best-effort traversal via type arguments, if any.
    for (Type arg : t.getTypeArguments()) {
      scan(arg);
    }
    return null;
  }
}
