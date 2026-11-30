package com.piper.gotosource;

import com.intellij.codeInsight.CodeInsightActionHandler;
import com.intellij.codeInsight.TargetElementUtil;
import com.intellij.codeInsight.navigation.GotoImplementationHandler;
import com.intellij.codeInsight.navigation.ImplementationSearcher;
import com.intellij.codeInsight.navigation.actions.GotoImplementationAction;
import com.intellij.openapi.application.ApplicationManager;
import com.intellij.openapi.diagnostic.Logger;
import com.intellij.openapi.editor.Editor;
import com.intellij.openapi.project.IndexNotReadyException;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.util.Computable;
import com.intellij.psi.PsiClass;
import com.intellij.psi.PsiElement;
import com.intellij.psi.PsiFile;
import com.intellij.psi.PsiMethod;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.Collections;
import java.util.List;

/**
 * Takes over Go to Implementation (Ctrl+Alt+B / Ctrl+Alt+Click / gutter icon / Ctrl+hover) by
 * replacing the platform action of the same id.
 * <p>
 * The {@code definitionsScopedSearch} extension point is intentionally <em>not</em> used: it
 * contributes to a global inheritance search, which changes results everywhere (structure view,
 * find usages, call hierarchy) and would need to stay consistent with the platform's
 * {@code acceptImplementationForReference} validation — a validation that filters out
 * implementations whose super method comes from a different jar version, which is exactly the
 * case this plugin has to support.
 * <p>
 * The resulting order is always "sources in this window, sources in the other open windows, then
 * the jar": sources are searched directly, and when none is found the native handler runs and
 * resolves the declaration against the compiled artifact.
 * <p>
 * One target jumps immediately, several open the grouped chooser. A single source implementation
 * is never compared against a jar copy before jumping — the source is the preferred destination
 * by definition here.
 */
public class SourceImplementationAction extends GotoImplementationAction {

    /** Action id of the platform action this class replaces; also used to look up gutter icons. */
    private static final String ACTION_ID = "GotoImplementation";

    @Override
    protected CodeInsightActionHandler getHandler() {
        return new ImplementationHandler(super.getHandler());
    }

    private static final class ImplementationHandler implements CodeInsightActionHandler {

        private static final Logger LOG = Logger.getInstance(SourceImplementationAction.class);

        private final CodeInsightActionHandler nativeHandler;

        private ImplementationHandler(CodeInsightActionHandler nativeHandler) {
            this.nativeHandler = nativeHandler;
        }

        @Override
        public void invoke(@NotNull Project project, @NotNull Editor editor, @NotNull PsiFile file) {
            List<ImplementationFinder.Group> groups = findGroups(editor);
            int total = 0;
            PsiElement single = null;
            for (ImplementationFinder.Group group : groups) {
                total += group.elements.size();
                if (single == null) {
                    single = group.elements.get(0);
                }
            }
            if (total == 0) {
                // Nothing in the workspace: the platform resolves the declaration to the jar, which
                // is the last step of the "current project, other projects, jar" order.
                LOG.info("No workspace implementation, the native Go to Implementation runs");
                nativeHandler.invoke(project, editor, file);
                return;
            }
            if (total == 1 && single != null) {
                LOG.info("One implementation target, jumping directly to " + pathOf(single));
                Navigator.navigate(project, single);
                return;
            }
            LOG.info("Showing the chooser: " + total + " target(s) in " + groups.size() + " window(s)");
            ImplementationChooser.show(project, groups, ImplementationChooser.IMPLEMENTATION_TITLE);
        }

        /**
         * Resolves the caret to the declaration the user is standing on, exactly like the native
         * action does (including the gutter-icon case), then searches for source implementations.
         * Everything runs in a read action; navigation itself stays outside of it.
         */
        private static List<ImplementationFinder.Group> findGroups(Editor editor) {
            Computable<List<ImplementationFinder.Group>> action = () -> {
                PsiElement declaration = resolveDeclaration(editor, editor.getCaretModel().getOffset());
                if (declaration == null) {
                    // Clicked the "implemented" gutter icon: the marker knows the real offset.
                    int gutterOffset = GotoImplementationHandler
                            .tryGetNavigationSourceOffsetFromGutterIcon(editor, ACTION_ID);
                    if (gutterOffset >= 0) {
                        declaration = resolveDeclaration(editor, gutterOffset);
                    }
                }
                if (!(declaration instanceof PsiClass) && !(declaration instanceof PsiMethod)) {
                    return Collections.<ImplementationFinder.Group>emptyList();
                }
                return ImplementationFinder.find(declaration);
            };
            try {
                return ApplicationManager.getApplication().runReadAction(action);
            } catch (IndexNotReadyException e) {
                // Index is not ready yet: leave the whole navigation to the platform.
                LOG.debug("GotoSource: index not ready, native Go to Implementation is used");
                return Collections.emptyList();
            }
        }

        @Nullable
        private static PsiElement resolveDeclaration(Editor editor, int offset) {
            return TargetElementUtil.getInstance()
                    .findTargetElement(editor, ImplementationSearcher.getFlags(), offset);
        }

        /** Target path for the log; the file of an element is not guaranteed to exist. */
        private static String pathOf(PsiElement element) {
            PsiFile file = element.getContainingFile();
            return file == null || file.getVirtualFile() == null ? "?" : file.getVirtualFile().getPath();
        }

        @Override
        public boolean startInWriteAction() {
            return nativeHandler.startInWriteAction();
        }

        @Nullable
        @Override
        public PsiElement getElementToMakeWritable(@NotNull PsiFile file) {
            return nativeHandler.getElementToMakeWritable(file);
        }
    }
}
