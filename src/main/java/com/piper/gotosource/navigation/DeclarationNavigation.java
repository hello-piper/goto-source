package com.piper.gotosource.navigation;

import com.intellij.codeInsight.CodeInsightActionHandler;
import com.intellij.codeInsight.TargetElementUtil;
import com.intellij.openapi.editor.Editor;
import com.intellij.openapi.project.Project;
import com.intellij.psi.PsiElement;
import com.intellij.psi.PsiFile;
import com.piper.gotosource.search.DeclarationSearch;
import com.piper.gotosource.search.WindowTargets;
import com.piper.gotosource.ui.WindowChooser;
import org.jetbrains.annotations.NotNull;

import java.util.Collections;
import java.util.List;

/**
 * Go to Declaration: resolve the reference under the caret, then map it onto workspace sources.
 * <p>
 * Only a reference into a compiled artifact is taken over; anything already resolving into source
 * stays with the platform, which is what keeps Ctrl+B usable as "show usages".
 */
public final class DeclarationNavigation extends SourceNavigationHandler {

    public DeclarationNavigation(@NotNull CodeInsightActionHandler platformHandler) {
        super(platformHandler, WindowChooser.DECLARATION_TITLE);
    }

    @Override
    @NotNull
    protected List<WindowTargets> search(@NotNull Project project, @NotNull Editor editor, @NotNull PsiFile file) {
        // The caret sits at the end of an identifier as often as inside it, and the platform
        // resolves the element the same way it does for the native action.
        int offset = TargetElementUtil.adjustOffset(file, editor.getDocument(),
                editor.getCaretModel().getOffset());
        PsiElement elementAtCaret = offset < 0 ? null : file.findElementAt(offset);
        if (elementAtCaret == null) {
            return Collections.emptyList();
        }
        return DeclarationSearch.find(project, elementAtCaret);
    }
}
