/*
 * Copyright 2021 the original author or authors.
 * <p>
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 * <p>
 * https://www.apache.org/licenses/LICENSE-2.0
 * <p>
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */
package org.openrewrite.gradle.migrate.artifacts;

import lombok.Getter;
import org.jspecify.annotations.Nullable;
import org.openrewrite.ExecutionContext;
import org.openrewrite.Preconditions;
import org.openrewrite.Recipe;
import org.openrewrite.TreeVisitor;
import org.openrewrite.gradle.IsBuildGradle;
import org.openrewrite.gradle.trait.GradleDependency;
import org.openrewrite.groovy.tree.G;
import org.openrewrite.java.JavaVisitor;
import org.openrewrite.java.tree.Expression;
import org.openrewrite.java.tree.J;
import org.openrewrite.java.tree.JavaType;
import org.openrewrite.java.tree.Space;
import org.openrewrite.marker.Markers;
import org.openrewrite.maven.tree.Dependency;
import org.openrewrite.maven.tree.DependencyNotation;
import org.openrewrite.maven.tree.GroupArtifactVersion;

import java.util.*;

import static java.util.Collections.emptyList;
import static java.util.Collections.singletonList;
import static org.openrewrite.Tree.randomId;

public class DependencyUseStringNotation extends Recipe {
    private static final Set<String> SPELLABLE_KEYS = new HashSet<>(Arrays.asList("group", "name", "version", "classifier", "ext"));

    @Getter
    final String displayName = "Use `String` notation for Gradle dependency declarations";

    @Getter
    final String description = "In Gradle, dependencies can be expressed as a `String` like `\"groupId:artifactId:version\"`, " +
        "or equivalently as a `Map` like `group: 'groupId', name: 'artifactId', version: 'version'`, " +
        "or as positional parameters like `(\"groupId\", \"artifactId\", \"version\")`. " +
        "Gradle 9.1 deprecated the latter two, which it calls the multi-string notation: it \"has been deprecated and " +
        "will no longer be permitted in Gradle 10\", see the " +
        "[Gradle 9 upgrade guide](https://docs.gradle.org/current/userguide/upgrading_version_9.html). " +
        "Building with `--warning-mode=fail` already fails on it. " +
        "This recipe replaces dependencies represented as `Maps` or positional parameters with an equivalent dependency " +
        "represented as a `String`, which is also the " +
        "[Gradle best practice of declaring dependencies with a single GAV](https://docs.gradle.org/current/userguide/best_practices_dependencies.html#single-gav-string). " +
        "Modifiers such as `exclude group: 'groupId', module: 'artifactId'` are left alone: Gradle exempts them from " +
        "the recommendation and they are not part of the deprecation.";

    @Override
    public TreeVisitor<?, ExecutionContext> getVisitor() {
        return Preconditions.check(new IsBuildGradle<>(), new JavaVisitor<ExecutionContext>() {
            @Override
            public J visitMethodInvocation(J.MethodInvocation method, ExecutionContext ctx) {
                J.MethodInvocation m = (J.MethodInvocation) super.visitMethodInvocation(method, ctx);

                GradleDependency.Matcher gradleDependencyMatcher = new GradleDependency.Matcher();

                if (!gradleDependencyMatcher.get(getCursor()).isPresent()) {
                    return m;
                }

                if (m.getArguments().isEmpty()) {
                    return m;
                }

                Map<String, Expression> mapNotation = new HashMap<>();
                if (m.getArguments().get(0) instanceof G.MapLiteral) {
                    G.MapLiteral arg = (G.MapLiteral) m.getArguments().get(0);

                    for (G.MapEntry entry : arg.getElements()) {
                        if (entry.getKey() instanceof J.Literal) {
                            J.Literal key = (J.Literal) entry.getKey();
                            if (key.getType() == JavaType.Primitive.String) {
                                mapNotation.put((String) key.getValue(), entry.getValue());
                            }
                        }
                    }

                    J.Literal stringNotation = toLiteral(arg.getPrefix(), arg.getMarkers(), mapNotation);
                    if (stringNotation == null) {
                        return m;
                    }

                    Expression lastArg = m.getArguments().get(m.getArguments().size() - 1);
                    if (lastArg instanceof J.Lambda) {
                        m = m.withArguments(Arrays.asList(stringNotation, lastArg));
                    } else {
                        m = m.withArguments(singletonList(stringNotation));
                    }
                } else if (m.getArguments().get(0) instanceof G.MapEntry) {
                    G.MapEntry firstEntry = (G.MapEntry) m.getArguments().get(0);
                    Space prefix = firstEntry.getPrefix();
                    Markers markers = firstEntry.getMarkers();

                    for (Expression e : m.getArguments()) {
                        if (e instanceof G.MapEntry) {
                            G.MapEntry entry = (G.MapEntry) e;
                            if (entry.getKey() instanceof J.Literal) {
                                J.Literal key = (J.Literal) entry.getKey();
                                if (key.getType() == JavaType.Primitive.String) {
                                    mapNotation.put((String) key.getValue(), entry.getValue());
                                }
                            }
                        }
                    }

                    J.Literal stringNotation = toLiteral(prefix, markers, mapNotation);
                    if (stringNotation == null) {
                        return m;
                    }

                    Expression lastArg = m.getArguments().get(m.getArguments().size() - 1);
                    if (lastArg instanceof J.Lambda) {
                        m = m.withArguments(Arrays.asList(stringNotation, lastArg));
                    } else {
                        m = m.withArguments(singletonList(stringNotation));
                    }
                } else if (m.getArguments().get(0) instanceof J.Assignment) {
                    J.Assignment firstEntry = (J.Assignment) m.getArguments().get(0);
                    Space prefix = firstEntry.getPrefix();
                    Markers markers = firstEntry.getMarkers();

                    for (Expression e : m.getArguments()) {
                        if (e instanceof J.Assignment) {
                            J.Assignment assignment = (J.Assignment) e;
                            if (assignment.getVariable() instanceof J.Identifier) {
                                J.Identifier key = (J.Identifier) assignment.getVariable();
                                mapNotation.put(key.getSimpleName(), assignment.getAssignment());
                            }
                        }
                    }

                    J.Literal stringNotation = toLiteral(prefix, markers, mapNotation);
                    if (stringNotation == null) {
                        return m;
                    }

                    Expression lastArg = m.getArguments().get(m.getArguments().size() - 1);
                    if (lastArg instanceof J.Lambda) {
                        m = m.withArguments(Arrays.asList(stringNotation, lastArg));
                    } else {
                        m = m.withArguments(singletonList(stringNotation));
                    }
                } else if (isMultiComponentLiterals(m.getArguments())) {
                    J.Literal firstArg = (J.Literal) m.getArguments().get(0);
                    mapNotation.put("group", firstArg);
                    mapNotation.put("name", m.getArguments().get(1));
                    if (m.getArguments().size() >= 3) {
                        mapNotation.put("version", m.getArguments().get(2));
                    }
                    if (m.getArguments().size() >= 4) {
                        mapNotation.put("classifier", m.getArguments().get(3));
                    }

                    J.Literal stringNotation = toLiteral(firstArg.getPrefix(), firstArg.getMarkers(), mapNotation);
                    if (stringNotation != null) {
                        m = m.withArguments(singletonList(stringNotation));
                    }
                }

                return m;
            }

            private J.@Nullable Literal toLiteral(Space prefix, Markers markers, Map<String, Expression> mapNotation) {
                // Name is the only required key in a dependency map.
                if (mapNotation.containsKey("name")) {
                    // Any other key, such as `configuration` or `transitive`, has no place in the string and would be lost
                    if (!SPELLABLE_KEYS.containsAll(mapNotation.keySet())) {
                        return null;
                    }
                    for (Expression component : mapNotation.values()) {
                        if (!isSpellableVerbatim(component)) {
                            return null;
                        }
                    }
                    String group = coerceToStringNotation(mapNotation.get("group"));
                    String name = coerceToStringNotation(mapNotation.get("name"));
                    String version = coerceToStringNotation(mapNotation.get("version"));
                    String classifier = coerceToStringNotation(mapNotation.get("classifier"));
                    String extension = coerceToStringNotation(mapNotation.get("ext"));

                    Dependency dependency = Dependency.builder()
                            .gav(new GroupArtifactVersion(group, name, version))
                            .classifier(classifier)
                            .type(extension)
                            .build();
                    String stringNotation = DependencyNotation.toStringNotation(dependency);

                    return new J.Literal(randomId(), prefix, markers, stringNotation, "\"" + stringNotation + "\"", emptyList(), JavaType.Primitive.String);
                }

                return null;
            }

            private boolean isMultiComponentLiterals(List<Expression> arguments) {
                if (arguments.size() < 2 || arguments.size() > 4) {
                    return false;
                }
                for (Expression arg : arguments) {
                    if (!(arg instanceof J.Literal) || !(((J.Literal) arg).getValue() instanceof String)) {
                        return false;
                    }
                }
                String first = (String) ((J.Literal) arguments.get(0)).getValue();
                return first != null && !first.contains(":");
            }

            /**
             * Whether a fresh double quoted literal can hold {@code expression}, either as text or as a reference.
             * A quote, backslash or dollar has to be escaped, which the rebuilt notation cannot do.
             */
            private boolean isSpellableVerbatim(Expression expression) {
                if (expression instanceof J.Literal) {
                    Object value = ((J.Literal) expression).getValue();
                    return value == null || value instanceof String &&
                            ((String) value).chars().noneMatch(c -> c == '"' || c == '\\' || c == '$');
                }
                if (expression instanceof G.GString) {
                    for (J part : ((G.GString) expression).getStrings()) {
                        J tree = part instanceof G.GString.Value ? ((G.GString.Value) part).getTree() : part;
                        if (!(tree instanceof Expression) || !isSpellableVerbatim((Expression) tree)) {
                            return false;
                        }
                    }
                    return true;
                }
                return expression instanceof J.Identifier || expression instanceof J.FieldAccess;
            }

            private @Nullable String coerceToStringNotation(Expression expression) {
                if (expression instanceof J.Literal) {
                    return (String) ((J.Literal) expression).getValue();
                } else if (expression instanceof J.Identifier) {
                    return "$" + ((J.Identifier) expression).getSimpleName();
                } else if (expression instanceof J.FieldAccess) {
                    return "${" + expression.printTrimmed(getCursor()) + "}";
                } else if (expression instanceof G.GString) {
                    List<J> str = ((G.GString) expression).getStrings();
                    StringBuilder sb = new StringBuilder();
                    for (J valuePart : str) {
                        if (valuePart instanceof Expression) {
                            sb.append(coerceToStringNotation((Expression) valuePart));
                        } else if (valuePart instanceof G.GString.Value) {
                            J tree = ((G.GString.Value) valuePart).getTree();
                            if (tree instanceof J.Identifier && ((G.GString.Value) valuePart).isEnclosedInBraces()) {
                                // The text that follows could continue the name
                                sb.append("${").append(((J.Identifier) tree).getSimpleName()).append('}');
                            } else if (tree instanceof Expression) {
                                sb.append(coerceToStringNotation((Expression) tree));
                            }
                            //Can it be something else? If so, what?
                        }
                    }
                    return sb.toString();
                }
                return null;
            }
        });
    }
}
