package com.uber.nullaway.generics;

import static com.uber.nullaway.NullabilityUtil.castToNonNull;

import com.sun.source.tree.Tree;
import com.sun.tools.javac.code.Type;
import com.uber.nullaway.Nullness;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import javax.lang.model.element.Element;
import org.jspecify.annotations.Nullable;

/**
 * Solves nullability constraints for site-specific type arguments. Javac supplies Java structure;
 * inferred annotations and independent completion/consistency status describe each candidate.
 */
public interface ConstraintSolver {

  /**
   * An inference variable: a type variable whose type argument is being inferred at a particular
   * site. The same declared type variable can be inferred at several sites within one inference
   * problem, e.g., for {@code chooseFirst(id(t), id(s))}, where the two calls to {@code id} need
   * separate inference variables for the type variable of {@code id}.
   *
   * @param typeVariable the declared type variable
   * @param site the tree whose type argument is being inferred: a generic method invocation, a
   *     diamond constructor call, or a method reference to a generic method
   */
  record InferenceVariable(Element typeVariable, Tree site) {}

  /**
   * Candidate types and the status of each registered variable. Only candidates absent from both
   * status sets may be applied as full substitutions.
   *
   * @param inferredTypes a candidate for every variable; unconstrained fixed types remain symbolic
   * @param incompleteVariables variables whose Java structure is unconfirmed, or depends on one
   * @param inconsistentVariables variables whose bounds contradict one another
   */
  record Solution(
      Map<InferenceVariable, Type> inferredTypes,
      Set<InferenceVariable> incompleteVariables,
      Set<InferenceVariable> inconsistentVariables) {
    /** Copies candidates and status sets into unmodifiable snapshots. */
    public Solution {
      inferredTypes = Collections.unmodifiableMap(new LinkedHashMap<>(inferredTypes));
      incompleteVariables = Collections.unmodifiableSet(new LinkedHashSet<>(incompleteVariables));
      inconsistentVariables =
          Collections.unmodifiableSet(new LinkedHashSet<>(inconsistentVariables));
    }

    /** Returns whether every candidate is complete and consistent. */
    public boolean isComplete() {
      return incompleteVariables.isEmpty() && inconsistentVariables.isEmpty();
    }

    /** Returns whether this site's variables are complete and consistent. */
    public boolean isCompleteForSite(Tree site) {
      return incompleteVariables.stream().noneMatch(variable -> variable.site().equals(site))
          && inconsistentVariables.stream().noneMatch(variable -> variable.site().equals(site));
    }
  }

  /** Registers javac-inferred type arguments using the variables' declaration bounds. */
  default Map<Element, Type.TypeVar> registerInferenceVariables(
      Tree site, List<? extends Element> variables, Map<Element, Type> shapes) {
    return registerInferenceVariables(site, variables, Map.of(), Set.copyOf(variables), shapes);
  }

  /**
   * Registers fresh variables before constraint generation. Substitute them into this site's
   * constraints; unregistered symbols remain fixed. Fresh upper bounds refer to fresh peers and
   * retain the original library-modeled contracts.
   *
   * <p>Javac's inferred types determine the classes, array dimensions, and type-argument positions
   * onto which nullness is copied. Missing instantiations leave candidates incomplete.
   *
   * @param site the inference site
   * @param typeVariables the declared variables inferred at the site
   * @param instantiatedUpperBounds receiver/class-substituted upper bounds; nullable library-model
   *     overrides take precedence over their top-level nullness
   * @param variablesWithNullnessMarkedBounds declarations with authoritative nullness bounds
   * @param javacInstantiations attributed Java type arguments, keyed by declared variable element;
   *     omitted entries yield incomplete results. These types supply Java structure only; their
   *     nullness annotations do not generate inference constraints.
   * @return a map from each declared variable to its fresh variable at {@code site}
   */
  Map<Element, Type.TypeVar> registerInferenceVariables(
      Tree site,
      List<? extends Element> typeVariables,
      Map<? extends Element, ? extends Type> instantiatedUpperBounds,
      Set<? extends Element> variablesWithNullnessMarkedBounds,
      Map<? extends Element, ? extends Type> javacInstantiations);

  /**
   * Returns whether {@code type}, including its nested types and bounds, mentions a fresh type
   * variable registered with this solver. Fresh variables from other inference problems are fixed
   * types for this query.
   */
  boolean containsInferenceVariable(Type type);

  /**
   * Returns the established top-level qualifier, NONNULL or NULLABLE, or null if no fact is known.
   * Defaults and javac-attributed annotations do not establish a fact; NULL and BOTTOM are dataflow
   * states, not type qualifiers.
   */
  @Nullable Nullness knownNullness(InferenceVariable variable);

  /** A proven contradiction, retained during constraint generation and reported by solve. */
  class UnsatisfiableConstraintsException extends RuntimeException {
    /** Declared type variable on which the contradiction was detected */
    private final Element typeVariable;

    /** Whether a {@code @Nullable} constraint conflicts with the type variable's upper bound. */
    private final boolean causedByNonNullUpperBound;

    /** Site owning the conflicting inference variable, when available. */
    private final @Nullable Tree inferenceSite;

    public UnsatisfiableConstraintsException(Element typeVariable) {
      this(typeVariable, false);
    }

    public UnsatisfiableConstraintsException(
        Element typeVariable, boolean causedByNonNullUpperBound) {
      this(typeVariable, causedByNonNullUpperBound, null);
    }

    /** Records the declaration, root-bound cause, and owning inference site of a contradiction. */
    public UnsatisfiableConstraintsException(
        Element typeVariable, boolean causedByNonNullUpperBound, @Nullable Tree inferenceSite) {
      this.typeVariable = typeVariable;
      this.causedByNonNullUpperBound = causedByNonNullUpperBound;
      this.inferenceSite = inferenceSite;
    }

    public @Nullable Tree getInferenceSite() {
      return inferenceSite;
    }

    public Element getTypeVariable() {
      return typeVariable;
    }

    public boolean isCausedByNonNullUpperBound() {
      return causedByNonNullUpperBound;
    }
  }

  /**
   * A proven nested declaration-bound violation with no safe annotation source for ordinary
   * compatibility diagnostics. The caller reports the lower/upper pair at the owning site.
   */
  class NestedUpperBoundViolationException extends UnsatisfiableConstraintsException {
    private final Type lowerBound;
    private final Type upperBound;

    /** Records the inference site and the lower/declaration-bound pair proving the violation. */
    public NestedUpperBoundViolationException(
        Element typeVariable, Tree site, Type lowerBound, Type upperBound) {
      super(typeVariable, false, site);

      this.lowerBound = lowerBound;
      this.upperBound = upperBound;
    }

    public Tree getSite() {
      return castToNonNull(getInferenceSite());
    }

    public Type getLowerBound() {
      return lowerBound;
    }

    public Type getUpperBound() {
      return upperBound;
    }
  }

  /**
   * Constrains the subtype relation, including nested positions. Inference variables must use the
   * fresh symbols returned by registration. A local-variable target excludes only top-level
   * nullness. The first contradiction is retained for {@link #solve()}; later constraints are
   * ignored.
   */
  default void addSubtypeConstraint(Type subtype, Type supertype, boolean localVariableType) {
    addSubtypeConstraint(subtype, supertype, localVariableType, (sub, sup, local) -> false);
  }

  /** Handles a reduced qualifier relation; returning true suppresses ordinary leaf reduction. */
  @FunctionalInterface
  interface QualifierConstraintHandler {
    /**
     * Consumes a leaf after structural/wildcard dispatch, before fixed-variable bound expansion.
     * {@code localVariableType} suppresses root inference only; nested positions are not local
     * roots.
     */
    boolean handle(Type subtype, Type supertype, boolean localVariableType);
  }

  /**
   * Adds a relation with a handler scoped to this reduction and its nested positions.
   * Contradictions, including those raised by the handler, are retained for {@link #solve()}, not
   * thrown here.
   */
  void addSubtypeConstraint(
      Type subtype,
      Type supertype,
      boolean localVariableType,
      QualifierConstraintHandler qualifierHandler);

  /**
   * Returns whether adding a constraint detected a contradiction that {@link #solve()} will report.
   */
  boolean hasDeferredFailure();

  /**
   * Solves the collected constraints and checks each candidate against its bounds. Missing or
   * unsupported Java structure leaves a candidate incomplete; contradictory bounds make it
   * inconsistent. Such candidates may supply diagnostic annotations, but not full substitutions.
   *
   * @return candidates for every registered variable, with independent status sets
   * @throws UnsatisfiableConstraintsException if the collected constraints prove a contradiction
   */
  Solution solve() throws UnsatisfiableConstraintsException;
}
