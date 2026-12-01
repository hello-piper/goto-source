package com.piper.gotosource.navigation;

import com.intellij.codeInsight.CodeInsightActionHandler;
import com.intellij.codeInsight.TargetElementUtil;
import com.intellij.codeInsight.navigation.GotoImplementationHandler;
import com.intellij.codeInsight.navigation.ImplementationSearcher;
import com.intellij.openapi.editor.Editor;
import com.intellij.openapi.project.Project;
import com.intellij.psi.PsiClass;
import com.intellij.psi.PsiElement;
import com.intellij.psi.PsiFile;
import com.intellij.psi.PsiMethod;
import com.piper.gotosource.search.ImplementationSearch;
import com.piper.gotosource.search.WindowTargets;
import com.piper.gotosource.ui.WindowChooser;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.Collections;
import java.util.List;

/**
 * Go to Implementation: resolve the declaration the user is standing on, then search every open
 * window for an implementation in source.
 * <p>
 * The declaration is resolved with the platform's own flags, so the gutter icon and Ctrl+hover
 * reach the same element as the native action does; the gutter icon is special because the caret
 * is not on the declaration, and the marker knows the real offset.
 */
public final class ImplementationNavigation extends SourceNavigationHandler {

    /** Action id of the platform action this plugin replaces; also used to look up gutter icons. */
    private static final String ACTION_ID = "GotoImplementation";

    public ImplementationNavigation(@NotNull CodeInsightActionHandler platformHandler) {
        super(platformHandler, WindowChooser.IMPLEMENTATION_TITLE);
    }

    @Override
    @NotNull
    protected List<WindowTargets> search(@NotNull Project project, @NotNull Editor editor, @NotNull PsiFile file) {
        PsiElement declaration = resolve(editor, editor.getCaretModel().getOffset());
        if (declaration == null) {
            // Clicked the "implemented" gutter icon: the marker knows the real offset.
            int gutterOffset = GotoImplementationHandler
                    .tryGetNavigationSourceOffsetFromGutterIcon(editor, ACTION_ID);
            if (gutterOffset >= 0) {
                declaration = resolve(editor, gutterOffset);
            }
        }
        if (!(declaration instanceof PsiClass) && !(declaration instanceof PsiMethod)) {
            return Collections.emptyList();
        }
        return ImplementationSearch.find(declaration);
    }

    /**
     * Resolves the element under {@code offset} exactly like the native action does. Only a class
     * or a method can have implementations, and the flags the platform uses for that search are
     * the ones requested here.
     */
    @Nullable
    private static PsiElement resolve(@NotNull Editor editor, int offset) {
        return TargetElementUtil.getInstance()
                .findTargetElement(editor, ImplementationSearcher.getFlags(), offset);
    }
}
