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
package org.openrewrite.gradle.migrate.settings;

import org.openrewrite.groovy.tree.G;
import org.openrewrite.internal.ListUtils;
import org.openrewrite.java.tree.Comment;
import org.openrewrite.java.tree.J;
import org.openrewrite.java.tree.JavaSourceFile;
import org.openrewrite.java.tree.Space;
import org.openrewrite.java.tree.Statement;
import org.openrewrite.kotlin.tree.K;

import java.util.List;

import static java.util.Collections.singletonList;

final class SettingsScripts {

    private SettingsScripts() {
    }

    /**
     * Whether the script has no statements yet, only whitespace and comments if anything.
     */
    static boolean isEmpty(JavaSourceFile cu) {
        if (cu instanceof G.CompilationUnit) {
            return ((G.CompilationUnit) cu).getStatements().isEmpty();
        }
        K.CompilationUnit k = (K.CompilationUnit) cu;
        return k.getStatements().isEmpty() ||
               k.getStatements().get(0) instanceof J.Block && ((J.Block) k.getStatements().get(0)).getStatements().isEmpty();
    }

    /**
     * Make the statement the only one of an empty script. A file without statements has no last line whose line break
     * to keep, so the statement starts the file, after any comments it held, and a newline ends it.
     */
    static JavaSourceFile withOnlyStatement(JavaSourceFile cu, Statement statement) {
        if (cu instanceof G.CompilationUnit) {
            G.CompilationUnit g = (G.CompilationUnit) cu;
            return g.withStatements(singletonList(statement.withPrefix(commentsOf(g.getEof()))))
                    .withEof(Space.format("\n"));
        }
        K.CompilationUnit k = (K.CompilationUnit) cu;
        if (k.getStatements().isEmpty() || !(k.getStatements().get(0) instanceof J.Block)) {
            return cu;
        }
        J.Block script = (J.Block) k.getStatements().get(0);
        Space comments = commentsOf(script.getEnd().getComments().isEmpty() ? k.getEof() : script.getEnd());
        return k.withStatements(ListUtils.mapFirst(k.getStatements(), b -> ((J.Block) b)
                        .withStatements(singletonList(statement.withPrefix(comments)))
                        .withEnd(Space.EMPTY)))
                .withEof(Space.format("\n"));
    }

    private static Space commentsOf(Space space) {
        List<Comment> comments = space.getComments();
        if (comments.isEmpty()) {
            return Space.EMPTY;
        }
        // The statement goes on the line after the last comment, which a line comment would otherwise swallow
        Comment last = comments.get(comments.size() - 1);
        String suffix = last.getSuffix();
        if (!suffix.contains("\n")) {
            comments = ListUtils.mapLast(comments, c -> c.withSuffix(suffix + "\n"));
        }
        return space.withWhitespace("").withComments(comments);
    }
}
