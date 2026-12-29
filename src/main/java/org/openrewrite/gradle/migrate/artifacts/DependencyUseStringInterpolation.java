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
import org.openrewrite.java.tree.JavaType;
import org.openrewrite.java.tree.Space;
import org.openrewrite.kotlin.tree.K;
import org.openrewrite.marker.Markers;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;

import static org.openrewrite.Tree.randomId;

public class DependencyUseStringInterpolation extends Recipe {
    private static final Pattern COORDINATE_START = Pattern.compile("[^:\\s]+:[^:\\s]+(:.*)?");
    private static final Pattern VARIABLE = Pattern.compile("\\w+");
    private static final Pattern VARIABLE_PATH = Pattern.compile("[\\w$]+(\\.[\\w$]+)*");

    @Getter
    final String displayName = "Use string interpolation for Gradle dependency versions";

    @Getter
    final String description = "Replace string concatenation in a dependency declaration, like `'group:artifact:' + version`, " +
            "with an interpolated string, like `\"group:artifact:$version\"`. That is the notation the Gradle documentation " +
            "uses, and recipes that change dependencies recognize it in more places than they do a concatenation. " +
            "Only concatenations of string literals and variables are replaced, and only where they declare a dependency: " +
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
                return m.withArguments(ListUtils.map(m.getArguments(), arg -> {
                    if (arg instanceof J.MethodInvocation && isPlatform((J.MethodInvocation) arg)) {
                        J.MethodInvocation platform = (J.MethodInvocation) arg;
                        return platform.withArguments(ListUtils.map(platform.getArguments(), a -> interpolate(a, getCursor())));
                    }
                    return interpolate(arg, getCursor());
                }));
            }
        });
    }

    /// The Gradle DSL types attribute helper calls, like `files(..)`, to the dependency handler too.
    private static boolean isStatement(Cursor cursor) {
        Object parent = cursor.getParentTreeCursor().getValue();
        return parent instanceof J.Block || parent instanceof J.Return || parent instanceof J.If || parent instanceof J.If.Else;
    }

    private static boolean isPlatform(J.MethodInvocation method) {
        return "platform".equals(method.getSimpleName()) || "enforcedPlatform".equals(method.getSimpleName());
    }

    private static Expression interpolate(Expression notation, Cursor cursor) {
        if (!(notation instanceof J.Binary)) {
            return notation;
        }
        List<Expression> operands = new ArrayList<>();
        if (!collectOperands(notation, operands)) {
            return notation;
        }
        String start = literalText(operands.get(0));
        if (start == null || !COORDINATE_START.matcher(start).matches()) {
            return notation;
        }

        boolean kotlin = cursor.firstEnclosing(K.CompilationUnit.class) != null;
        List<J> parts = new ArrayList<>();
        StringBuilder text = new StringBuilder();
        boolean interpolated = false;
        for (int i = 0; i < operands.size(); i++) {
            Expression operand = operands.get(i);
            String literal = literalText(operand);
            if (literal != null) {
                text.append(literal);
                continue;
            }
            if (!isVariable(operand, cursor)) {
                return notation;
            }
            addText(parts, text);
            boolean braces = i < operands.size() - 1 ||
                    !(operand instanceof J.Identifier && VARIABLE.matcher(((J.Identifier) operand).getSimpleName()).matches());
            J variable = operand.withPrefix(Space.EMPTY);
            parts.add(kotlin ?
                    new K.StringTemplate.Expression(randomId(), Space.EMPTY, Markers.EMPTY, variable, Space.EMPTY, braces) :
                    new G.GString.Value(randomId(), Markers.EMPTY, variable, Space.EMPTY, braces));
            interpolated = true;
        }
        if (!interpolated) {
            return notation;
        }
        addText(parts, text);

        // The argument list finds the space after an argument by its id, and the markers of the first argument say
        // whether a Groovy call has parentheses
        return kotlin ?
                new K.StringTemplate(notation.getId(), notation.getPrefix(), notation.getMarkers(), "\"", parts, notation.getType()) :
                new G.GString(notation.getId(), notation.getPrefix(), notation.getMarkers(), "\"", parts, JavaType.buildType("groovy.lang.GString"));
    }

    private static boolean collectOperands(Expression expression, List<Expression> operands) {
        if (!(expression instanceof J.Binary)) {
            return operands.add(expression);
        }
        J.Binary binary = (J.Binary) expression;
        return binary.getOperator() == J.Binary.Type.Addition &&
                isInline(binary.getLeft().getPrefix()) &&
                isInline(binary.getPadding().getOperator().getBefore()) &&
                isInline(binary.getRight().getPrefix()) &&
                collectOperands(binary.getLeft(), operands) &&
                operands.add(binary.getRight());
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

    private static boolean isVariable(Expression expression, Cursor cursor) {
        return (expression instanceof J.Identifier || expression instanceof J.FieldAccess) &&
                VARIABLE_PATH.matcher(expression.printTrimmed(cursor)).matches();
    }

    private static void addText(List<J> parts, StringBuilder text) {
        if (text.length() > 0) {
            parts.add(new J.Literal(randomId(), Space.EMPTY, Markers.EMPTY, text.toString(), text.toString(), null, JavaType.Primitive.String));
            text.setLength(0);
        }
    }
}
