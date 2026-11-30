package com.piper.gotosource;

import com.intellij.codeInsight.navigation.actions.GotoDeclarationHandler;
import com.intellij.openapi.application.ApplicationManager;
import com.intellij.openapi.diagnostic.Logger;
import com.intellij.openapi.editor.Editor;
import com.intellij.openapi.project.IndexNotReadyException;
import com.intellij.openapi.util.Computable;
import com.intellij.psi.PsiElement;
import org.jetbrains.annotations.Nullable;

import java.util.List;

/**
 * Fallback for the Ctrl+Click path: a {@code gotoDeclarationHandler} whose single result is the
 * best source copy of a declaration that would otherwise open a compiled artifact.
 * <p>
 * {@link SourceDeclarationAction} is the primary path and shows the per-window chooser. This
 * handler exists because navigation can also be started without going through that action; there
 * the platform accepts a single target and jumps immediately, so the nearest window — sources in
 * the current window first, then the other open windows — is the useful answer. Returning
 * {@code null} hands the navigation back to the platform, which lands on the jar.
 * <p>
 * An extension point is the right tool for this part: results of a {@code gotoDeclarationHandler}
 * take precedence over standard reference resolution, which is what makes it possible to override
 * the default "jump into the jar" behavior without touching reference resolution itself.
 * <p>
 * The read action is entered through {@link ApplicationManager} instead of the usual
 * {@code ReadAction.compute} / {@code ReadAction.computeBlocking} pair: {@code compute} is
 * deprecated as of 2026.x and would be reported as a deprecated API usage, while its replacement
 * {@code computeBlocking} does not exist in the 2023.1 compile SDK this plugin still targets.
 * {@code Application.runReadAction} is exactly what {@code compute} delegates to, and is not
 * deprecated in any version, so it keeps 2023.1 support without a deprecated call.
 */
public class SourceRedirectHandler implements GotoDeclarationHandler {

    private static final Logger LOG = Logger.getInstance(SourceRedirectHandler.class);

    @Override
    @Nullable
    public PsiElement[] getGotoDeclarationTargets(@Nullable PsiElement elementAtCaret, int offset, Editor editor) {
        if (elementAtCaret == null) {
            return null;
        }
        Computable<PsiElement[]> action = () -> {
            List<ImplementationFinder.Group> groups =
                    DeclarationRouter.find(elementAtCaret.getProject(), elementAtCaret);
            if (groups.isEmpty()) {
                return null;
            }
            PsiElement target = groups.get(0).elements.get(0);
            LOG.info("Declaration fallback took the nearest source, window "
                    + target.getProject().getName() + ", file " + Elements.pathOf(target)
                    + (groups.size() > 1 ? ", " + groups.size() + " windows have a copy" : ""));
            return new PsiElement[]{target};
        };
        try {
            return ApplicationManager.getApplication().runReadAction(action);
        } catch (IndexNotReadyException e) {
            // Index is not ready yet, do not take over and let the platform handle it by default.
            return null;
        }
    }
}
