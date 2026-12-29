/*
 * Copyright 2026 the original author or authors.
 * <p>
 * Licensed under the Moderne Source Available License (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 * <p>
 * https://docs.moderne.io/licensing/moderne-source-available-license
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
import org.openrewrite.Cursor;
import org.openrewrite.ExecutionContext;
import org.openrewrite.Preconditions;
import org.openrewrite.Recipe;
import org.openrewrite.TreeVisitor;
import org.openrewrite.gradle.IsBuildGradle;
import org.openrewrite.gradle.trait.GradleDependency;
import org.openrewrite.groovy.tree.G;
import org.openrewrite.internal.ListUtils;
import org.openrewrite.java.JavaIsoVisitor;
import org.openrewrite.java.tree.Expression;
import org.openrewrite.java.tree.J;
import org.openrewrite.java.tree.JavaSourceFile;
import org.openrewrite.java.tree.JavaType;
import org.openrewrite.java.tree.Space;
import org.openrewrite.kotlin.tree.K;
import org.openrewrite.marker.Markers;

import java.util.Arrays;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.regex.Pattern;

import static org.openrewrite.Tree.randomId;

public class DependencyUseStringInterpolation extends Recipe {
    private static final Pattern GROUP_AND_ARTIFACT = Pattern.compile("[^:\\s]+:[^:\\s]+:");
    private static final Pattern WORD = Pattern.compile("\\w+");
    private static final Pattern VARIABLE_PATH = Pattern.compile("[\\w$]+(\\.[\\w$]+)*");

    @Getter
    final String displayName = "Use string interpolation for Gradle dependency versions";

    @Getter
    final String description = "Replace string concatenation in a dependency declaration, like `'group:artifact:' + version`, " +
            "with an interpolated string, like `\"group:artifact:$version\"`. That is the notation the Gradle documentation " +
            "uses, and recipes that change dependencies recognize it in more places than they do a concatenation. " +
            "Only a version that is a single variable is replaced, and only in a dependency declaration: " +
            "elsewhere in a Groovy script, an interpolated string is a `GString` that is not equal to the same `String`.";

    @Override
    public TreeVisitor<?, ExecutionContext> getVisitor() {
        return Preconditions.check(new IsBuildGradle<>(), new JavaIsoVisitor<ExecutionContext>() {
            @Override
            public J.MethodInvocation visitMethodInvocation(J.MethodInvocation method, ExecutionContext ctx) {
                J.MethodInvocation m = super.visitMethodInvocation(method, ctx);
                if (!isStatement(getCursor()) || !GradleDependency.isDependencyDeclaration(getCursor())) {
                    return m;
                }
                J.MethodInvocation interpolated = m.withArguments(ListUtils.map(m.getArguments(), arg -> {
                    if (arg instanceof J.MethodInvocation && isPlatform((J.MethodInvocation) arg)) {
                        J.MethodInvocation platform = (J.MethodInvocation) arg;
                        return platform.withArguments(ListUtils.map(platform.getArguments(), a -> interpolate(a, getCursor())));
                    }
                    return interpolate(arg, getCursor());
                }));
                return interpolated == m || isDeclaredInScript(m.getSimpleName(), getCursor()) ? m : interpolated;
            }
        });
    }

    /// The Gradle DSL types attribute helper calls, like `files(..)`, to the dependency handler too.
    private static boolean isStatement(Cursor cursor) {
        Object parent = cursor.getParentTreeCursor().getValue();
        return parent instanceof J.Block || parent instanceof J.Return || parent instanceof J.If || parent instanceof J.If.Else;
    }

    /// The Gradle DSL also types a call to the script's own helper as a dependency declaration, but that helper can
    /// compare or collect the notation, where a `GString` is not equal to the same `String`.
    private static boolean isDeclaredInScript(String name, Cursor cursor) {
        return new JavaIsoVisitor<AtomicBoolean>() {
            @Override
            public J.MethodDeclaration visitMethodDeclaration(J.MethodDeclaration method, AtomicBoolean declared) {
                if (name.equals(method.getSimpleName())) {
                    declared.set(true);
                }
                return super.visitMethodDeclaration(method, declared);
            }

            @Override
            public J.Assignment visitAssignment(J.Assignment assignment, AtomicBoolean declared) {
                if (assignment.getAssignment() instanceof J.Lambda && name.equals(assignedName(assignment.getVariable()))) {
                    declared.set(true);
                }
                return super.visitAssignment(assignment, declared);
            }
        }.reduce(cursor.firstEnclosingOrThrow(JavaSourceFile.class), new AtomicBoolean()).get();
    }

    private static @Nullable String assignedName(Expression variable) {
        return variable instanceof J.Identifier ? ((J.Identifier) variable).getSimpleName() :
                variable instanceof J.FieldAccess ? ((J.FieldAccess) variable).getSimpleName() : null;
    }

    private static boolean isPlatform(J.MethodInvocation method) {
        return "platform".equals(method.getSimpleName()) || "enforcedPlatform".equals(method.getSimpleName());
    }

    private static Expression interpolate(Expression notation, Cursor cursor) {
        if (!(notation instanceof J.Binary)) {
            return notation;
        }
        J.Binary concatenation = (J.Binary) notation;
        boolean kotlin = cursor.firstEnclosing(K.CompilationUnit.class) != null;
        String coordinate = literalText(concatenation.getLeft());
        Expression version = concatenation.getRight();
        if (concatenation.getOperator() != J.Binary.Type.Addition ||
                coordinate == null || !GROUP_AND_ARTIFACT.matcher(coordinate).matches() ||
                !isVersionVariable(version, kotlin, cursor) ||
                !isInline(concatenation.getPadding().getOperator().getBefore()) ||
                !isInline(version.getPrefix())) {
            return notation;
        }

        J variable = version.withPrefix(Space.EMPTY);
        boolean braces = !(version instanceof J.Identifier && WORD.matcher(((J.Identifier) version).getSimpleName()).matches());
        J.Literal text = new J.Literal(randomId(), Space.EMPTY, Markers.EMPTY, coordinate, coordinate, null, JavaType.Primitive.String);

        // The argument list finds the space after an argument by its id, and the markers of the first argument say
        // whether a Groovy call has parentheses
        return kotlin ?
                new K.StringTemplate(notation.getId(), notation.getPrefix(), notation.getMarkers(), "\"", Arrays.asList(text,
                        new K.StringTemplate.Expression(randomId(), Space.EMPTY, Markers.EMPTY, variable, Space.EMPTY, braces)), notation.getType()) :
                new G.GString(notation.getId(), notation.getPrefix(), notation.getMarkers(), "\"", Arrays.asList(text,
                        new G.GString.Value(randomId(), Markers.EMPTY, variable, Space.EMPTY, braces)), JavaType.buildType("groovy.lang.GString"));
    }

    /// Only what `GradleDependency#getVersionVariable()` recognizes once interpolated: a recipe that sets the version of
    /// any other interpolated notation can replace all that follows the coordinate, where it leaves a concatenation alone.
    private static boolean isVersionVariable(Expression version, boolean kotlin, Cursor cursor) {
        return (version instanceof J.Identifier || !kotlin && version instanceof J.FieldAccess) &&
                VARIABLE_PATH.matcher(version.printTrimmed(cursor)).matches();
    }

    private static boolean isInline(Space space) {
        return space.getComments().isEmpty() && !space.getWhitespace().contains("\n");
    }

    private static @Nullable String literalText(Expression expression) {
        if (!(expression instanceof J.Literal) || !(((J.Literal) expression).getValue() instanceof String)) {
            return null;
        }
        String source = ((J.Literal) expression).getValueSource();
        if (source == null || !(source.startsWith("'") || source.startsWith("\"")) ||
                source.startsWith("'''") || source.startsWith("\"\"\"")) {
            return null;
        }
        String text = source.substring(1, source.length() - 1);
        return text.contains("$") || text.contains("\\") || text.contains("\"") ? null : text;
    }
}
