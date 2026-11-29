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
import org.jspecify.annotations.Nullable;
import org.openrewrite.Cursor;
import org.openrewrite.ExecutionContext;
import org.openrewrite.Preconditions;
import org.openrewrite.Recipe;
import org.openrewrite.TreeVisitor;
import org.openrewrite.gradle.IsBuildGradle;
import org.openrewrite.gradle.trait.GradlePlugin;
import org.openrewrite.internal.ListUtils;
import org.openrewrite.java.JavaIsoVisitor;
import org.openrewrite.java.MethodMatcher;
import org.openrewrite.java.tree.J;
import org.openrewrite.java.tree.Statement;
import org.openrewrite.kotlin.tree.K;

import java.util.HashSet;
import java.util.Set;

@Value
@EqualsAndHashCode(callSuper = false)
public class RemoveDuplicatePlugins extends Recipe {

    private static final GradlePlugin.Matcher PLUGIN = new GradlePlugin.Matcher();
    private static final MethodMatcher VERSION = new MethodMatcher("* version(..)", false);

    @Getter
    String displayName = "Remove duplicate plugin declarations";

    @Getter
    String description = "Remove a plugin declared more than once in the `plugins` block of a build script, with the same " +
            "version and `apply` flag, keeping the first declaration. Gradle fails such a build with \"Plugin with id '...' " +
            "was already requested\". Declarations that differ in version or in `apply false` are left alone, since which " +
            "one to keep is a decision for the build's author, and so are version catalog aliases.";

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
                return b.withStatements(ListUtils.map(b.getStatements(), statement -> {
                    String key = declarationKey(statement);
                    return key == null || seen.add(key) ? statement : null;
                }));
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

            /// The trait reports a non-literal version as `null`, the same as no version at all, so a declaration
            /// with one is given no key rather than risk matching a different version.
            private @Nullable String declarationKey(Statement statement) {
                J declaration = unwrap(statement);
                if (declaration == null) {
                    return null;
                }
                GradlePlugin plugin = PLUGIN.get(new Cursor(getCursor(), declaration)).orElse(null);
                if (plugin == null || plugin.getPluginId() == null ||
                    plugin.getVersion() == null && declaration instanceof J.MethodInvocation &&
                    VERSION.matches((J.MethodInvocation) declaration, true)) {
                    return null;
                }
                return plugin.getPluginId() + ":" + plugin.getVersion() + ":" + plugin.isApplied();
            }

            private @Nullable J unwrap(Statement statement) {
                if (statement instanceof J.Return) {
                    return ((J.Return) statement).getExpression();
                }
                if (statement instanceof K.ExpressionStatement) {
                    return ((K.ExpressionStatement) statement).getExpression();
                }
                return statement;
            }
        });
    }
}
