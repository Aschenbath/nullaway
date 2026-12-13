package com.uber.nullaway.generics;

import static com.uber.nullaway.generics.TypeMetadataBuilder.TYPE_METADATA_BUILDER;

import com.google.common.collect.ImmutableList;
import com.google.common.collect.ImmutableSet;
import com.google.errorprone.VisitorState;
import com.google.errorprone.suppliers.Supplier;
import com.sun.source.tree.MethodInvocationTree;
import com.sun.source.tree.Tree;
import com.sun.tools.javac.code.Symbol;
import com.sun.tools.javac.code.Type;
import com.sun.tools.javac.util.ListBuffer;
import com.sun.tools.javac.util.Name;
import com.uber.nullaway.Config;
import com.uber.nullaway.LibraryModels.PolyNullLocation;
import com.uber.nullaway.LibraryModels.PolyNullLocation.Parameter;
import com.uber.nullaway.LibraryModels.PolyNullLocation.Position;
import com.uber.nullaway.LibraryModels.PolyNullLocation.Return;
import com.uber.nullaway.NullabilityUtil;
import com.uber.nullaway.Nullness;
import com.uber.nullaway.handlers.Handler;
import com.uber.nullaway.librarymodel.NestedTypePathUpdater;
import java.util.ArrayList;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import javax.lang.model.element.Element;
import javax.lang.model.type.NullType;
import org.jspecify.annotations.Nullable;

/**
 * Infers linked nullness at modeled method locations without equating their Java types. A PolyNull
 * projection freshens qualifier occurrences into ordinary variables at javac's nominal positions;
 * it is not JLS type projection and never supplies a new Java shape.
 */
final class PolyNullInference {

  private static final Supplier<Name> POLY_NULL_VARIABLE_NAME =
      VisitorState.memoize(state -> state.getName("$PolyNull$0"));

  /** Formats a diagnostic for incompatible linked-nullness constraints on a modeled method. */
  static String inferenceFailureMessage(Symbol.MethodSymbol methodSymbol) {
    return String.format(
        "inference failure: linked nullness for call to %s constrained to be both @NonNull and"
            + " @Nullable",
        methodSymbol.getSimpleName());
  }

  /** The modeled method-type overlay and shared PolyNull variable for one call. */
  record PolyNullInferenceContext(
      Type.MethodType inferenceMethodType,
      ImmutableList<PolyNullLocation> locations,
      Type.TypeVar inferenceVariable) {

    /** Returns whether at least one modeled parameter location applies to the call. */
    boolean hasInputLocations() {
      return locations.stream().anyMatch(location -> location.position() instanceof Parameter);
    }

    /** Returns whether the overlay contains at least one modeled return location. */
    boolean hasReturnLocations() {
      return locations.stream().anyMatch(location -> location.position() instanceof Return);
    }
  }

  private PolyNullInference() {}

  /** Applies a resolved PolyNull annotation to every modeled parameter and return location. */
  @SuppressWarnings({"ReferenceEquality", "TypeEquals"}) // deliberate reference equality checks
  static Type.MethodType applyToMethodType(
      Type.MethodType methodType, ImmutableSet<PolyNullLocation> locations, Type annotationType) {
    boolean changed = false;
    ListBuffer<Type> updatedParameterTypes = new ListBuffer<>();
    int parameterIndex = 0;
    for (com.sun.tools.javac.util.List<Type> remaining = methodType.argtypes;
        remaining.nonEmpty();
        remaining = remaining.tail, parameterIndex++) {
      Type parameterType = remaining.head;
      Type updatedParameterType =
          applyToType(parameterType, new Parameter(parameterIndex), locations, annotationType);
      updatedParameterTypes.append(updatedParameterType);
      changed |= updatedParameterType != parameterType;
    }
    Type returnType = methodType.restype;
    Type updatedReturnType = applyToReturnType(returnType, locations, annotationType);
    changed |= updatedReturnType != returnType;
    return changed
        ? new Type.MethodType(
            updatedParameterTypes.toList(), updatedReturnType, methodType.thrown, methodType.tsym)
        : methodType;
  }

  /** Applies a resolved PolyNull annotation to every modeled location within a return type. */
  static Type applyToReturnType(
      Type returnType, ImmutableSet<PolyNullLocation> locations, Type annotationType) {
    return applyToType(returnType, new Return(), locations, annotationType);
  }

  /** Resolves PolyNull nullness by invocation after a shared generic-inference solver run. */
  static IdentityHashMap<MethodInvocationTree, Nullness> resolveNullnessByInvocation(
      IdentityHashMap<MethodInvocationTree, PolyNullInferenceContext> contexts,
      ConstraintSolver.Solution solution,
      Config config) {
    IdentityHashMap<MethodInvocationTree, Nullness> nullnessByInvocation = new IdentityHashMap<>();
    for (Map.Entry<MethodInvocationTree, PolyNullInferenceContext> entry : contexts.entrySet()) {
      Nullness resolved = resolveContext(entry.getKey(), entry.getValue(), solution, config);
      if (resolved != null) {
        nullnessByInvocation.put(entry.getKey(), resolved);
      }
    }
    return nullnessByInvocation;
  }

  /**
   * Returns the invocation's qualifier, or null if its candidate is absent, incomplete, or
   * inconsistent.
   */
  static @Nullable Nullness resolveContext(
      MethodInvocationTree invocationTree,
      PolyNullInferenceContext inferenceContext,
      ConstraintSolver.Solution solution,
      Config config) {
    ConstraintSolver.InferenceVariable variable =
        new ConstraintSolver.InferenceVariable(
            inferenceContext.inferenceVariable().asElement(), invocationTree);
    Type inferred = solution.inferredTypes().get(variable);
    if (inferred == null
        || solution.incompleteVariables().contains(variable)
        || solution.inconsistentVariables().contains(variable)) {
      return null;
    }
    return GenericsUtils.isAnnotatedAsNullable(inferred, config)
        ? Nullness.NULLABLE
        : Nullness.NONNULL;
  }

  /**
   * Creates a method-type overlay with one shared variable at applicable modeled PolyNull
   * locations.
   *
   * <p>Locations whose parameter index or type path does not exist in the method type are skipped.
   * The returned context's {@code locations()} contains only locations that were replaced, and a
   * top-level location on the varargs array of a call that passes its elements individually. That
   * array is created by javac and is non-null, so the location constrains nothing, and the overlay
   * keeps the array type for the elements to be checked against its component type.
   */
  @SuppressWarnings({"ReferenceEquality", "TypeEquals"}) // deliberate reference equality checks
  static PolyNullInferenceContext createContext(
      Symbol.MethodSymbol methodSymbol,
      MethodInvocationTree invocationTree,
      Type.MethodType methodType,
      ImmutableSet<PolyNullLocation> locations,
      Type nullableAnnotationType,
      VisitorState state) {
    int individuallyPassedVarargsIndex =
        methodSymbol.isVarArgs() && NullabilityUtil.isVarArgsCall(invocationTree)
            ? methodType.argtypes.size() - 1
            : -1;
    Map<Integer, java.util.List<PolyNullLocation>> locationsByParameter = new LinkedHashMap<>();
    ImmutableList.Builder<PolyNullLocation> appliedLocations = ImmutableList.builder();
    Type.TypeVar inferenceVariable =
        createInferenceVariable(methodSymbol, nullableAnnotationType, state);
    for (PolyNullLocation location : locations) {
      if (!(location.position() instanceof Parameter parameter)) {
        continue;
      }
      int parameterIndex = parameter.index();
      locationsByParameter
          .computeIfAbsent(parameterIndex, unused -> new ArrayList<>())
          .add(location);
    }
    ListBuffer<Type> updatedParameterTypes = new ListBuffer<>();
    int parameterIndex = 0;
    for (com.sun.tools.javac.util.List<Type> remaining = methodType.argtypes;
        remaining.nonEmpty();
        remaining = remaining.tail, parameterIndex++) {
      Type updated = remaining.head;
      for (PolyNullLocation location :
          locationsByParameter.getOrDefault(parameterIndex, java.util.List.of())) {
        if (parameterIndex == individuallyPassedVarargsIndex && location.typePath().isEmpty()) {
          appliedLocations.add(location);
          continue;
        }
        Type replaced =
            NestedTypePathUpdater.replaceType(updated, location.typePath(), inferenceVariable);
        if (replaced != updated) {
          updated = replaced;
          appliedLocations.add(location);
        }
      }
      updatedParameterTypes.append(updated);
    }
    Type updatedReturnType = methodType.restype;
    for (PolyNullLocation location : locations) {
      if (location.position() instanceof Return) {
        Type replaced =
            NestedTypePathUpdater.replaceType(
                updatedReturnType, location.typePath(), inferenceVariable);
        if (replaced != updatedReturnType) {
          updatedReturnType = replaced;
          appliedLocations.add(location);
        }
      }
    }
    return new PolyNullInferenceContext(
        new Type.MethodType(
            updatedParameterTypes.toList(), updatedReturnType, methodType.thrown, methodType.tsym),
        appliedLocations.build(),
        inferenceVariable);
  }

  /**
   * Substitutes call-specific variables into the overlay while retaining the original PolyNull
   * variable as the key used to look up its solution and identify inference failures.
   */
  static PolyNullInferenceContext substituteInferenceVariables(
      PolyNullInferenceContext context,
      Map<Element, Type.TypeVar> inferenceVariables,
      VisitorState state,
      Config config) {
    return new PolyNullInferenceContext(
        (Type.MethodType)
            TypeSubstitutionUtils.substituteTypeVariables(
                context.inferenceMethodType(), inferenceVariables, state.getTypes(), config),
        context.locations(),
        context.inferenceVariable());
  }

  /**
   * Applies the modeled qualifier to concrete parameter positions in the nominal pass too. A
   * library declaration's unannotated Object slot is not an additional non-null obligation once
   * modeled as PolyNull. Type variables remain in this pass so their declaration bounds and nominal
   * relationships are still checked independently of the qualifier overlay.
   */
  static Type.MethodType argumentMethodType(
      Type.MethodType methodType,
      PolyNullInferenceContext context,
      Map<Element, Type.TypeVar> inferenceVariables) {
    ListBuffer<Type> parameters = new ListBuffer<>();
    int index = 0;
    for (Type parameter : methodType.argtypes) {
      Type updated = parameter;
      for (PolyNullLocation location : context.locations()) {
        if (location.position() instanceof Parameter input && input.index() == index) {
          if (location.typePath().isEmpty()
              && parameter instanceof Type.ArrayType
              && context.inferenceMethodType().argtypes.get(index) instanceof Type.ArrayType) {
            // The expanded varargs array is synthesized non-null, not a modeled input.
            continue;
          }
          updated =
              NestedTypePathUpdater.replaceConcreteType(
                  updated,
                  location.typePath(),
                  Objects.requireNonNull(
                      inferenceVariables.get(context.inferenceVariable().asElement())));
        }
      }
      parameters.append(updated);
      index++;
    }
    return new Type.MethodType(
        parameters.toList(), methodType.restype, methodType.thrown, methodType.tsym);
  }

  /** Adds a call-result subtype constraint using the invocation's shared PolyNull variable. */
  static void addResultConstraints(
      ConstraintSolver solver,
      PolyNullInferenceContext inferenceContext,
      Type targetType,
      boolean assignedToLocal) {
    if (!inferenceContext.hasReturnLocations()
        || targetType.getKind() == javax.lang.model.type.TypeKind.VOID) {
      return;
    }
    solver.addSubtypeConstraint(
        inferenceContext.inferenceMethodType().getReturnType(), targetType, assignedToLocal);
  }

  /** Returns the invocation whose PolyNull variable is {@code typeVariable}, or null if absent. */
  static @Nullable MethodInvocationTree getInvocationForInferenceVariable(
      IdentityHashMap<MethodInvocationTree, PolyNullInferenceContext> contexts,
      Element typeVariable) {
    for (Map.Entry<MethodInvocationTree, PolyNullInferenceContext> entry : contexts.entrySet()) {
      if (Objects.equals(entry.getValue().inferenceVariable().asElement(), typeVariable)) {
        return entry.getKey();
      }
    }
    return null;
  }

  /** Creates the nullable-bounded synthetic type variable for one PolyNull invocation. */
  private static Type.TypeVar createInferenceVariable(
      Symbol.MethodSymbol methodSymbol, Type nullableAnnotationType, VisitorState state) {
    Symbol.TypeVariableSymbol symbol =
        new PolyNullVariableSymbol(POLY_NULL_VARIABLE_NAME.get(state), methodSymbol);
    Type nullableObject =
        TypeSubstitutionUtils.typeWithAnnot(state.getSymtab().objectType, nullableAnnotationType);
    Type.TypeVar variable = new Type.TypeVar(symbol, nullableObject, state.getSymtab().botType);
    symbol.type = variable;
    return variable;
  }

  /** Distinguishes qualifier variables from Java type variables without relying on their name. */
  private static final class PolyNullVariableSymbol extends Symbol.TypeVariableSymbol {
    PolyNullVariableSymbol(Name name, Symbol.MethodSymbol owner) {
      super(0, name, Type.noType, owner);
    }
  }

  /** Shares structural reduction with the delegate while keeping qualifier-only edges separate. */
  static final class Solver implements ConstraintSolver {
    private final ConstraintSolver delegate;
    private final VisitorState state;
    private final Config config;
    private final Handler handler;
    private final Map<Element, InferenceVariable> variables = new LinkedHashMap<>();
    private final Map<InferenceVariable, Type.TypeVar> freshVariables = new LinkedHashMap<>();
    private final Map<Element, Type> shapes = new LinkedHashMap<>();
    private final Map<Element, InferenceVariable> projectionOwners = new LinkedHashMap<>();
    private final Set<Element> polySymbols = new LinkedHashSet<>();
    private final java.util.List<ScalarConstraint> scalarConstraints = new ArrayList<>();
    private final Map<InferenceVariable, Nullness> forced = new LinkedHashMap<>();
    private final Set<InferenceVariable> incompleteVariables = new LinkedHashSet<>();

    private record ScalarConstraint(Type subtype, Type supertype) {}

    /** Gives each projection its own registration without changing a call's declared variables. */
    private record ProjectionSite(InferenceVariable owner, Element variable) implements Tree {
      @Override
      public Kind getKind() {
        return Kind.OTHER;
      }

      @Override
      public <R, D> R accept(com.sun.source.tree.TreeVisitor<R, D> visitor, D data) {
        return visitor.visitOther(this, data);
      }
    }

    Solver(ConstraintSolver delegate, VisitorState state, Config config, Handler handler) {
      this.delegate = delegate;
      this.state = state;
      this.config = config;
      this.handler = handler;
    }

    /**
     * Registers qualifier carriers alongside ordinary fresh variables and their attributed shapes.
     */
    @Override
    public Map<Element, Type.TypeVar> registerInferenceVariables(
        Tree site,
        java.util.List<? extends Element> typeVariables,
        Map<? extends Element, ? extends Type> bounds,
        Set<? extends Element> markedBounds,
        Map<? extends Element, ? extends Type> javacInstantiations) {
      Map<Element, Type> instantiations = new LinkedHashMap<>(javacInstantiations);
      for (Element variable : typeVariables) {
        if (variable instanceof PolyNullVariableSymbol) {
          // This shape is only a carrier for the solved qualifier, never a replacement for a
          // modeled Java type. No nominal bounds from modeled locations reach this variable.
          instantiations.put(variable, state.getSymtab().objectType);
        }
      }
      Map<Element, Type.TypeVar> fresh =
          delegate.registerInferenceVariables(
              site, typeVariables, bounds, markedBounds, instantiations);
      fresh.forEach(
          (declaration, type) -> {
            InferenceVariable variable = new InferenceVariable(declaration, site);
            variables.put(type.asElement(), variable);
            freshVariables.put(variable, type);
            Type shape = instantiations.get(declaration);
            if (shape != null) {
              shapes.put(type.asElement(), shape);
            }
            if (declaration instanceof PolyNullVariableSymbol) {
              polySymbols.add(type.asElement());
            }
          });
      return fresh;
    }

    @Override
    public boolean containsInferenceVariable(Type type) {
      return delegate.containsInferenceVariable(type);
    }

    @Override
    public boolean hasDeferredFailure() {
      return delegate.hasDeferredFailure();
    }

    /** Distinguishes established qualifier facts from symbolic attributed candidates. */
    @Override
    public @Nullable Nullness knownNullness(InferenceVariable variable) {
      Nullness value = forced.get(variable);
      return value == null ? delegate.knownNullness(variable) : value;
    }

    /** Composes qualifier leaves with any outer handler while sharing nominal reduction. */
    @Override
    public void addSubtypeConstraint(
        Type subtype,
        Type supertype,
        boolean localVariableType,
        QualifierConstraintHandler qualifierHandler) {
      delegate.addSubtypeConstraint(
          subtype,
          supertype,
          localVariableType,
          (sub, sup, local) ->
              handleQualifierConstraint(sub, sup, local)
                  || qualifierHandler.handle(sub, sup, local));
    }

    /** Finds owned modeled qualifiers in one cycle-safe scan. */
    private boolean containsPoly(Type type) {
      return !polySymbols.isEmpty()
          && TypeVarWithSymbolCollector.containsAny(type, polySymbols::contains);
    }

    /**
     * Consumes qualifier leaves and shape-backed ordinary-variable relations. Fixed variables fall
     * through to the shared visitor so their bounds can expose nested qualifier constraints.
     */
    private boolean handleQualifierConstraint(Type subtype, Type supertype, boolean local) {
      if (!containsPoly(subtype) && !containsPoly(supertype)) {
        return false;
      }
      if ((subtype instanceof Type.TypeVar && polySymbols.contains(subtype.asElement()))
          || (supertype instanceof Type.TypeVar && polySymbols.contains(supertype.asElement()))) {
        if (!local) {
          scalarConstraints.add(new ScalarConstraint(subtype, supertype));
          propagateScalars(null);
        }
        return true;
      }
      if (subtype instanceof Type.TypeVar && variables.containsKey(subtype.asElement())) {
        if (shapes.containsKey(subtype.asElement())) {
          projectConstraint(subtype, supertype, local, true);
        } else {
          markIncomplete(subtype, supertype);
        }
        return true;
      }
      if (supertype instanceof Type.TypeVar && variables.containsKey(supertype.asElement())) {
        if (shapes.containsKey(supertype.asElement())) {
          projectConstraint(supertype, subtype, local, false);
        } else {
          markIncomplete(subtype, supertype);
        }
        return true;
      }
      if (subtype instanceof Type.TypeVar
          && !(subtype instanceof Type.CapturedType)
          && (supertype instanceof Type.ClassType || supertype instanceof Type.ArrayType)) {
        return false;
      }
      markIncomplete(subtype, supertype);
      return true;
    }

    /** Retains incomplete status for every owned variable in an unavailable qualifier shape. */
    private void markIncomplete(Type... types) {
      for (Type type : types) {
        for (Type.TypeVar occurrence :
            TypeVarWithSymbolCollector.collectMatching(type, variables::containsKey)) {
          incompleteVariables.add(Objects.requireNonNull(variables.get(occurrence.asElement())));
        }
      }
    }

    /**
     * Connects a structural PolyNull use to its ordinary variable without reading annotations from
     * the recovered Java shape. Each qualifier occurrence gets a nominally typed projection: full
     * bounds constrain its nullness, while qualifier-only constraints link it to the shared
     * qualifier. A String and an Integer projection never acquire nominal bounds on each other.
     */
    private void projectConstraint(
        Type variableType, Type modeledType, boolean local, boolean lower) {
      InferenceVariable variable = Objects.requireNonNull(variables.get(variableType.asElement()));
      Type projected =
          projectQualifiers(
              modeledType, Objects.requireNonNull(shapes.get(variableType.asElement())), variable);
      if (projected == null) {
        incompleteVariables.add(variable);
        for (Type.TypeVar occurrence :
            TypeVarWithSymbolCollector.collectMatching(modeledType, polySymbols::contains)) {
          incompleteVariables.add(Objects.requireNonNull(variables.get(occurrence.asElement())));
        }
        return;
      }
      addNominalConstraint(
          lower ? variableType : projected, lower ? projected : variableType, local);
    }

    /**
     * Replaces only modeled qualifier occurrences with fresh ordinary variables at the recovered
     * nominal positions. Recovered annotations supply Java shapes only; actual bounds supply
     * nullness evidence.
     */
    private @Nullable Type projectQualifiers(
        Type modeled, Type shape, InferenceVariable projectionOwner) {
      if (!containsPoly(modeled)) {
        return modeled;
      }
      if (modeled instanceof Type.TypeVar && polySymbols.contains(modeled.asElement())) {
        InferenceVariable owner = Objects.requireNonNull(variables.get(modeled.asElement()));
        Symbol.TypeVariableSymbol symbol =
            new Symbol.TypeVariableSymbol(
                0,
                state.getName("PolyNullProjection" + projectionOwners.size()),
                Type.noType,
                ((Symbol) owner.typeVariable()).owner);
        Type nullableObject =
            TypeSubstitutionUtils.typeWithAnnot(
                state.getSymtab().objectType, GenericsChecks.getSyntheticNullableAnnotType(state));
        symbol.type = new Type.TypeVar(symbol, nullableObject, state.getSymtab().botType);
        Tree projectionSite = new ProjectionSite(projectionOwner, symbol);
        Type.TypeVar fresh =
            Objects.requireNonNull(
                delegate
                    .registerInferenceVariables(
                        projectionSite,
                        java.util.List.of(symbol),
                        Map.of(symbol, nullableObject),
                        Set.of(symbol),
                        Map.of(symbol, shape))
                    .get(symbol));
        InferenceVariable projection = new InferenceVariable(symbol, projectionSite);
        variables.put(fresh.asElement(), projection);
        freshVariables.put(projection, fresh);
        projectionOwners.put(symbol, owner);
        scalarConstraints.add(new ScalarConstraint(modeled, fresh));
        scalarConstraints.add(new ScalarConstraint(fresh, modeled));
        return fresh;
      }
      if (modeled instanceof Type.ArrayType array && shape instanceof Type.ArrayType actual) {
        Type component = projectQualifiers(array.elemtype, actual.elemtype, projectionOwner);
        return component == null ? null : TYPE_METADATA_BUILDER.createArrayType(array, component);
      }
      if (modeled instanceof Type.WildcardType wildcard) {
        Type bound = shape instanceof Type.WildcardType actual ? actual.type : shape;
        Type projected = projectQualifiers(wildcard.type, bound, projectionOwner);
        if (projected == null) {
          return null;
        }
        Type.WildcardType result = TYPE_METADATA_BUILDER.createWildcardType(wildcard, projected);
        result.bound = wildcard.bound;
        return result;
      }
      if (modeled instanceof Type.ClassType clazz && shape instanceof Type.ClassType) {
        Type aligned =
            TypeSubstitutionUtils.asSuper(
                state.getTypes(), shape, (Symbol.ClassSymbol) clazz.tsym, config);
        if (aligned == null
            || aligned.isRaw()
            || clazz.isRaw()
            || aligned.getTypeArguments().size() != clazz.getTypeArguments().size()) {
          return null;
        }
        ListBuffer<Type> arguments = new ListBuffer<>();
        for (int i = 0; i < clazz.getTypeArguments().size(); i++) {
          Type argument =
              projectQualifiers(
                  clazz.getTypeArguments().get(i),
                  aligned.getTypeArguments().get(i),
                  projectionOwner);
          if (argument == null) {
            return null;
          }
          arguments.append(argument);
        }
        Type enclosing =
            projectQualifiers(
                clazz.getEnclosingType(), aligned.getEnclosingType(), projectionOwner);
        return enclosing == null
            ? null
            : TYPE_METADATA_BUILDER.createClassType(clazz, enclosing, arguments.toList());
      }
      return null;
    }

    /** Preserves the owning modeled call when a nominal projection proves a qualifier conflict. */
    private UnsatisfiableConstraintsException projectionFailure(
        UnsatisfiableConstraintsException failure) {
      InferenceVariable owner = projectionOwners.get(failure.getTypeVariable());
      return owner == null
          ? failure
          : new UnsatisfiableConstraintsException(
              owner.typeVariable(), failure.isCausedByNonNullUpperBound(), owner.site());
    }

    /**
     * Adds a nominal relation; solve attributes deferred projection failures to the modeled call.
     */
    private void addNominalConstraint(Type lower, Type upper, boolean local) {
      try {
        delegate.addSubtypeConstraint(lower, upper, local);
      } catch (UnsatisfiableConstraintsException failure) {
        throw projectionFailure(failure);
      }
    }

    /**
     * Returns a registered variable unless this use explicitly overrides its top-level nullness.
     */
    private @Nullable InferenceVariable variableForUse(Type type) {
      return type instanceof Type.TypeVar
              && !GenericsUtils.isAnnotatedAsNullable(type, config)
              && !GenericsUtils.isAnnotatedAsNonNull(type, config)
          ? variables.get(type.asElement())
          : null;
    }

    /** Propagates qualifier facts without adding nominal bounds between unrelated Java shapes. */
    private void propagateScalars(@Nullable Solution solution) {
      int previous;
      do {
        previous = forced.size();
        for (ScalarConstraint constraint : scalarConstraints) {
          InferenceVariable lower = variableForUse(constraint.subtype());
          InferenceVariable upper = variableForUse(constraint.supertype());
          Type inferredLower =
              solution != null && lower != null ? solution.inferredTypes().get(lower) : null;
          boolean nullable =
              constraint.subtype() instanceof NullType
                  || GenericsUtils.isAnnotatedAsNullable(constraint.subtype(), config)
                  || (lower != null && forced.get(lower) == Nullness.NULLABLE)
                  || (lower != null
                      && inferredLower != null
                      && delegate.knownNullness(lower) == Nullness.NULLABLE);
          boolean nonnull =
              upper != null
                  ? forced.get(upper) == Nullness.NONNULL
                  : !GenericsUtils.isAnnotatedAsNullable(constraint.supertype(), config)
                      && (!(constraint.supertype() instanceof Type.TypeVar variable)
                          || GenericsUtils.isAnnotatedAsNonNull(variable, config)
                          || !GenericsUtils.upperBoundIsNullable(
                              variable.asElement(), config, handler, state));
          if (nullable && upper != null) {
            force(upper, Nullness.NULLABLE);
          }
          if (nonnull && lower != null) {
            force(lower, Nullness.NONNULL);
          }
        }
      } while (forced.size() != previous);
    }

    /**
     * Imposes a root fact on the variable itself, never on an unrelated carrier's nominal shape.
     */
    private void force(InferenceVariable variable, Nullness nullness) {
      Nullness previous = forced.putIfAbsent(variable, nullness);
      if (previous != null) {
        if (previous != nullness) {
          throw new UnsatisfiableConstraintsException(
              variable.typeVariable(), false, variable.site());
        }
        return;
      }
      Type fresh = Objects.requireNonNull(freshVariables.get(variable));
      Type annotated =
          TypeSubstitutionUtils.typeWithAnnot(
              fresh,
              nullness == Nullness.NULLABLE
                  ? GenericsChecks.getSyntheticNullableAnnotType(state)
                  : GenericsChecks.getSyntheticNonNullAnnotType(state));
      Type lower = nullness == Nullness.NULLABLE ? annotated : fresh;
      Type upper = nullness == Nullness.NULLABLE ? fresh : annotated;
      addNominalConstraint(lower, upper, false);
    }

    /** Carries qualifier status to linked qualifiers and their exact structural owners. */
    private void propagateStatus(Set<InferenceVariable> status) {
      boolean changed;
      do {
        changed = false;
        for (InferenceVariable variable : freshVariables.keySet()) {
          if (variable.site() instanceof ProjectionSite projection && status.contains(variable)) {
            changed |= status.add(projection.owner());
          }
        }
        for (ScalarConstraint constraint : scalarConstraints) {
          InferenceVariable lower = variableForUse(constraint.subtype());
          InferenceVariable upper = variableForUse(constraint.supertype());
          if (lower != null
              && upper != null
              && (status.contains(lower) || status.contains(upper))) {
            changed |= status.add(lower);
            changed |= status.add(upper);
          }
        }
      } while (changed);
    }

    /**
     * Alternates Java type solving and qualifier propagation until neither adds a forced qualifier.
     */
    @Override
    public Solution solve() {
      Solution solution;
      int previous;
      do {
        previous = forced.size();
        try {
          solution = delegate.solve();
        } catch (UnsatisfiableConstraintsException failure) {
          throw projectionFailure(failure);
        }
        propagateScalars(solution);
      } while (forced.size() != previous);
      Set<InferenceVariable> incomplete = new LinkedHashSet<>(solution.incompleteVariables());
      incomplete.addAll(incompleteVariables);
      // A symbolic type's root annotation need not be nullness established by constraints.
      for (ScalarConstraint constraint : scalarConstraints) {
        InferenceVariable lower = variableForUse(constraint.subtype());
        Type candidate = lower == null ? null : solution.inferredTypes().get(lower);
        if (lower != null
            && candidate != null
            && GenericsUtils.isAnnotatedAsNullable(candidate, config)
            && knownNullness(lower) == null) {
          incomplete.add(lower);
        }
      }
      Set<InferenceVariable> inconsistent = new LinkedHashSet<>(solution.inconsistentVariables());
      propagateStatus(incomplete);
      propagateStatus(inconsistent);
      return new Solution(solution.inferredTypes(), incomplete, inconsistent);
    }
  }

  /** Applies {@code annotationType} at modeled locations within one method-type component. */
  private static Type applyToType(
      Type type, Position position, ImmutableSet<PolyNullLocation> locations, Type annotationType) {
    Type updated = type;
    for (PolyNullLocation location : locations) {
      if (location.position().equals(position)) {
        updated = NestedTypePathUpdater.addAnnotation(updated, location.typePath(), annotationType);
      }
    }
    return updated;
  }
}
