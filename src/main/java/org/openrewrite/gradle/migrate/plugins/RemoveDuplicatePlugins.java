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
package org.openrewrite.gradle.migrate.plugins;

import lombok.EqualsAndHashCode;
import lombok.Getter;
import lombok.Value;
import org.openrewrite.ExecutionContext;
import org.openrewrite.Preconditions;
import org.openrewrite.Recipe;
import org.openrewrite.TreeVisitor;
import org.openrewrite.gradle.IsBuildGradle;
import org.openrewrite.internal.ListUtils;
import org.openrewrite.java.JavaIsoVisitor;
import org.openrewrite.java.tree.J;
import org.openrewrite.java.tree.Statement;

import java.util.HashSet;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

@Value
@EqualsAndHashCode(callSuper = false)
public class RemoveDuplicatePlugins extends Recipe {

    private static final Pattern ID_DECLARATION = Pattern.compile("^id\"([^\"]+)\"(.*)$");

    @Getter
    String displayName = "Remove duplicate plugin declarations";

    @Getter
    String description = "Remove a plugin declared more than once, identically, in the `plugins` block of a build script, " +
            "keeping the first declaration. Gradle fails such a build with \"Plugin with id '...' was already requested\". " +
            "Declarations that differ, in version or in `apply false`, are left alone, since removing one of them changes " +
            "which plugin version is applied and that is a decision for the build's author.";

    @Override
    public TreeVisitor<?, ExecutionContext> getVisitor() {
        return Preconditions.check(new IsBuildGradle<>(), new JavaIsoVisitor<ExecutionContext>() {
            @Override
            public J.Block visitBlock(J.Block block, ExecutionContext ctx) {
                J.Block b = super.visitBlock(block, ctx);
                if (!isPluginsBlock()) {
                    return b;
                }
                Set<String> seen = new HashSet<>();
                return b.withStatements(ListUtils.map(b.getStatements(), statement ->
                        seen.add(declarationKey(statement)) ? statement : null));
            }

            private boolean isPluginsBlock() {
                Object parent = getCursor().getParentTreeCursor().getValue();
                if (!(parent instanceof J.Lambda)) {
                    return false;
                }
                J.MethodInvocation call = getCursor().getParentTreeCursor().getParentTreeCursor()
                        .firstEnclosing(J.MethodInvocation.class);
                return call != null && "plugins".equals(call.getSimpleName()) &&
                       call.getArguments().contains(parent);
            }

            /// Two declarations are the same when they print the same once quoting, parentheses, backticks and
            /// whitespace are ignored, so `id 'java'` and `id("java")` match. Anything that differs, such as a
            /// version, stays distinct.
            private String declarationKey(Statement statement) {
                String printed = statement.printTrimmed(getCursor().getParentTreeCursor())
                        .replace('\'', '"')
                        .replaceAll("[\\s()`]", "");
                Matcher id = ID_DECLARATION.matcher(printed);
                return id.matches() ? id.group(1) + id.group(2) : printed;
            }
        });
    }
}
