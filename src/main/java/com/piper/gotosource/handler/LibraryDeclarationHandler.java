package com.piper.gotosource.handler;

import com.intellij.codeInsight.navigation.actions.GotoDeclarationHandler;
import com.intellij.openapi.application.ApplicationManager;
import com.intellij.openapi.diagnostic.Logger;
import com.intellij.openapi.editor.Editor;
import com.intellij.openapi.project.IndexNotReadyException;
import com.intellij.openapi.util.Computable;
import com.intellij.psi.PsiElement;
import com.piper.gotosource.psi.PsiTargets;
import com.piper.gotosource.search.DeclarationSearch;
import com.piper.gotosource.search.WindowTargets;
import org.jetbrains.annotations.Nullable;

import java.util.List;

/**
 * Fallback for declaration navigation that does not start from the action: a
 * {@code gotoDeclarationHandler} whose single result is the best source copy of a declaration that
 * would otherwise open a compiled artifact.
 * <p>
 * {@link com.piper.gotosource.action.GotoSourceDeclarationAction} is the primary path and shows the
 * per-window chooser. This handler exists because navigation can also be started without going
 * through that action; there the platform accepts a single target and jumps immediately, so the
 * nearest window — sources in this window first, then the other open windows — is the useful
 * answer. Returning {@code null} hands the navigation back to the platform, which lands on the jar.
 * <p>
 * An extension point is the right tool for this part: results of a {@code gotoDeclarationHandler}
 * take precedence over standard reference resolution, which is what makes it possible to override
 * the default "jump into the jar" behaviour without touching reference resolution itself.
 * <p>
 * The read action is entered through {@link ApplicationManager} instead of the usual
 * {@code ReadAction.compute} / {@code ReadAction.computeBlocking} pair: {@code compute} is
 * deprecated as of 2026.x and would be reported as a deprecated API usage, while its replacement
 * {@code computeBlocking} does not exist in any branch this plugin supports (it is absent from
 * 2025.1, the oldest supported branch, and from 2025.3 as well). {@code Application.runReadAction}
 * is exactly what {@code compute} delegates to and is not deprecated in any version, so it is
 * clean at both ends of the supported range.
 */
public class LibraryDeclarationHandler implements GotoDeclarationHandler {

    private static final Logger LOG = Logger.getInstance(LibraryDeclarationHandler.class);

    @Override
    @Nullable
    public PsiElement[] getGotoDeclarationTargets(@Nullable PsiElement elementAtCaret, int offset,
                                                  Editor editor) {
        if (elementAtCaret == null) {
            return null;
        }
        final PsiElement source = elementAtCaret;
        Computable<PsiElement[]> action = () -> {
            List<WindowTargets> groups = DeclarationSearch.find(source.getProject(), source);
            PsiElement target = DeclarationSearch.nearest(groups);
            if (target == null) {
                return null;
            }
            if (LOG.isDebugEnabled()) {
                LOG.debug("GotoSource fallback: nearest source in window "
                        + target.getProject().getName() + ", file " + PsiTargets.pathOf(target)
                        + (DeclarationSearch.isAmbiguous(groups)
                        ? ", " + groups.size() + " windows hold a copy" : ""));
            }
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
