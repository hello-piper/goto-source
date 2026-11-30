package com.piper.gotosource;

import com.intellij.codeInsight.CodeInsightActionHandler;
import com.intellij.codeInsight.TargetElementUtil;
import com.intellij.codeInsight.navigation.actions.GotoDeclarationAction;
import com.intellij.openapi.actionSystem.DataContext;
import com.intellij.openapi.application.ApplicationManager;
import com.intellij.openapi.diagnostic.Logger;
import com.intellij.openapi.editor.Editor;
import com.intellij.openapi.project.DumbService;
import com.intellij.openapi.project.IndexNotReadyException;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.util.Computable;
import com.intellij.psi.PsiElement;
import com.intellij.psi.PsiFile;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.Collections;
import java.util.List;

/**
 * Takes over Go to Declaration (Ctrl+B / Ctrl+Click) by replacing the platform action of the same
 * id, the same way {@link SourceImplementationAction} takes over Go to Implementation.
 * <p>
 * The action is replaced instead of relying on the {@code gotoDeclarationHandler} extension point
 * alone because only the action can decide <em>not</em> to navigate: the extension point is
 * consulted by the platform and its result is always followed by a jump, so a chooser cannot be
 * shown from there. Ctrl+Click reaches the same action through the mouse shortcut bound to
 * {@code GotoDeclaration}, which is why one override covers both gestures.
 * <p>
 * The native handler stays in charge whenever the plugin has nothing to add: a reference that
 * already resolves into source (including "ctrl+B on a usage" opening the usages list), and a
 * reference whose class has no source anywhere in the workspace. In both cases the platform
 * behaves exactly as it would without the plugin.
 */
public class SourceDeclarationAction extends GotoDeclarationAction {

    @Override
    protected CodeInsightActionHandler getHandler() {
        return new DeclarationHandler(super.getHandler());
    }

    /**
     * Newer platforms ask for the handler through this overload instead of {@link #getHandler()};
     * the override keeps the takeover in place there. The method does not exist in the compile SDK
     * (2023.1), so it is deliberately not annotated — at runtime it overrides the platform method
     * of the same signature, and on older platforms it is simply never called.
     */
    protected CodeInsightActionHandler getHandler(@NotNull DataContext dataContext) {
        return getHandler();
    }

    private static final class DeclarationHandler implements CodeInsightActionHandler {

        private static final Logger LOG = Logger.getInstance(SourceDeclarationAction.class);

        private final CodeInsightActionHandler nativeHandler;

        private DeclarationHandler(CodeInsightActionHandler nativeHandler) {
            this.nativeHandler = nativeHandler;
        }

        @Override
        public void invoke(@NotNull Project project, @NotNull Editor editor, @NotNull PsiFile file) {
            if (DumbService.getInstance(project).isDumb()) {
                // Indexes are being rebuilt: the search cannot answer, and the platform can.
                nativeHandler.invoke(project, editor, file);
                return;
            }
            List<ImplementationFinder.Group> groups = findGroups(project, editor, file);
            int total = 0;
            PsiElement single = null;
            for (ImplementationFinder.Group group : groups) {
                total += group.elements.size();
                if (single == null) {
                    single = group.elements.get(0);
                }
            }
            if (total == 0) {
                // Not a jar reference, or no source anywhere: the platform decides (declaration,
                // usages list, or the compiled artifact).
                nativeHandler.invoke(project, editor, file);
                return;
            }
            if (total == 1 && single != null) {
                LOG.info("One declaration target, jumping directly to "
                        + Elements.pathOf(single));
                Navigator.navigate(project, single);
                return;
            }
            LOG.info("Showing the chooser: " + total + " declaration target(s) in "
                    + groups.size() + " window(s)");
            ImplementationChooser.show(project, groups, ImplementationChooser.DECLARATION_TITLE);
        }

        /**
         * Resolves the reference under the caret and searches the workspace for its source. Runs
         * in a read action; navigation and the popup stay outside of it.
         */
        private static List<ImplementationFinder.Group> findGroups(Project project, Editor editor,
                                                                           PsiFile file) {
            Computable<List<ImplementationFinder.Group>> action = () -> {
                // The caret sits at the end of an identifier as often as inside it, and the
                // platform resolves the element the same way it does for the native action.
                int offset = TargetElementUtil.adjustOffset(file, editor.getDocument(),
                        editor.getCaretModel().getOffset());
                PsiElement elementAtCaret = offset < 0 ? null : file.findElementAt(offset);
                if (elementAtCaret == null) {
                    return Collections.<ImplementationFinder.Group>emptyList();
                }
                return DeclarationRouter.find(project, elementAtCaret);
            };
            try {
                return ApplicationManager.getApplication().runReadAction(action);
            } catch (IndexNotReadyException e) {
                // Index is not ready yet: leave the whole navigation to the platform.
                LOG.debug("GotoSource: index not ready, native Go to Declaration is used");
                return Collections.emptyList();
            }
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
