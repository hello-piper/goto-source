package com.piper.gotosource.navigation;

import com.intellij.codeInsight.CodeInsightActionHandler;
import com.intellij.openapi.application.ApplicationManager;
import com.intellij.openapi.diagnostic.Logger;
import com.intellij.openapi.editor.Editor;
import com.intellij.openapi.project.DumbService;
import com.intellij.openapi.project.IndexNotReadyException;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.util.Computable;
import com.intellij.psi.PsiElement;
import com.intellij.psi.PsiFile;
import com.piper.gotosource.search.WindowTargets;
import com.piper.gotosource.ui.WindowChooser;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.Collections;
import java.util.List;

/**
 * The control flow both "Go to" actions share: search the workspace, then jump or let the platform
 * decide.
 * <p>
 * Two things are deliberately kept here instead of being pushed into each action:
 * <ul>
 *   <li>the platform handler is wrapped rather than replaced. It stays in charge whenever this
 *       plugin has nothing to add — no source in any window, or indexes being rebuilt — so the
 *       native behaviour (open the compiled artifact, show the usages list, list implementations
 *       that only exist in jars) is preserved without being reimplemented;</li>
 *   <li>the read action, the empty/single/many decision and the chooser are written once. Both
 *       shortcuts produce the same kind of answer, so they should not be able to drift apart.</li>
 * </ul>
 * The platform's {@code GotoTargetHandler} was evaluated for this layer and not adopted: it carries
 * targets as a flat {@code PsiElement[]}, which has no place for the per-window grouping the
 * chooser exists for, and its zero-target path shows a "cannot find" balloon where this plugin has
 * to hand the navigation back to the platform action.
 */
public abstract class SourceNavigationHandler implements CodeInsightActionHandler {

    private static final Logger LOG = Logger.getInstance(SourceNavigationHandler.class);

    private final CodeInsightActionHandler platformHandler;
    private final String chooserTitle;

    protected SourceNavigationHandler(@NotNull CodeInsightActionHandler platformHandler,
                                      @NotNull String chooserTitle) {
        this.platformHandler = platformHandler;
        this.chooserTitle = chooserTitle;
    }

    /**
     * Resolves the target of the current navigation and searches every open window for its source.
     * Called inside a read action; may return an empty list, which means "the platform decides".
     */
    @NotNull
    protected abstract List<WindowTargets> search(@NotNull Project project, @NotNull Editor editor,
                                                  @NotNull PsiFile file);

    @Override
    public void invoke(@NotNull Project project, @NotNull Editor editor, @NotNull PsiFile file) {
        if (DumbService.getInstance(project).isDumb()) {
            // Indexes are being rebuilt: the search cannot answer, the platform can.
            platformHandler.invoke(project, editor, file);
            return;
        }
        List<WindowTargets> groups = searchInReadAction(project, editor, file);
        PsiElement single = null;
        int total = 0;
        for (WindowTargets group : groups) {
            total += group.size();
            if (single == null && !group.targets().isEmpty()) {
                single = group.targets().get(0);
            }
        }
        if (total == 0 || single == null) {
            // Nothing in the workspace: the platform resolves the target itself, which is the last
            // step of the "this window, other windows, jar" order.
            if (LOG.isDebugEnabled()) {
                LOG.debug("GotoSource: no workspace target, the platform action runs");
            }
            platformHandler.invoke(project, editor, file);
            return;
        }
        if (total == 1) {
            if (LOG.isDebugEnabled()) {
                LOG.debug("GotoSource: one target, jumping to " + single);
            }
            WindowActivation.open(project, single);
            return;
        }
        if (LOG.isDebugEnabled()) {
            LOG.debug("GotoSource: " + total + " target(s) in " + groups.size()
                    + " window(s), showing the chooser");
        }
        WindowChooser.show(project, groups, chooserTitle, target -> WindowActivation.open(project, target));
    }

    /**
     * Runs {@link #search} in a read action. Navigation and the popup stay outside of it, because
     * both are allowed to touch the UI thread on their own terms.
     */
    @NotNull
    private List<WindowTargets> searchInReadAction(@NotNull Project project, @NotNull Editor editor,
                                                   @NotNull PsiFile file) {
        Computable<List<WindowTargets>> action = () -> search(project, editor, file);
        try {
            return ApplicationManager.getApplication().runReadAction(action);
        } catch (IndexNotReadyException e) {
            // Index is not ready yet: leave the whole navigation to the platform.
            if (LOG.isDebugEnabled()) {
                LOG.debug("GotoSource: index not ready, the platform action runs");
            }
            return Collections.emptyList();
        }
    }

    @Override
    public boolean startInWriteAction() {
        return platformHandler.startInWriteAction();
    }

    @Nullable
    @Override
    public PsiElement getElementToMakeWritable(@NotNull PsiFile file) {
        return platformHandler.getElementToMakeWritable(file);
    }
}
