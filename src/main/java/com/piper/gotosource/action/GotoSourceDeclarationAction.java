package com.piper.gotosource.action;

import com.intellij.codeInsight.CodeInsightActionHandler;
import com.intellij.codeInsight.navigation.actions.GotoDeclarationAction;
import com.intellij.openapi.actionSystem.DataContext;
import com.piper.gotosource.navigation.DeclarationNavigation;
import org.jetbrains.annotations.NotNull;

/**
 * Takes over Go to Declaration (Ctrl+B / Ctrl+Click) by replacing the platform action of the same
 * id, the way {@link GotoSourceImplementationAction} takes over Go to Implementation.
 * <p>
 * The action is replaced instead of relying on the {@code gotoDeclarationHandler} extension point
 * alone because only the action can decide <em>not</em> to navigate: the extension point is
 * consulted by the platform and its result is always followed by a jump, so a chooser cannot be
 * shown from there. Ctrl+Click reaches the same action through the mouse shortcut bound to
 * {@code GotoDeclaration}, which is why one replacement covers both gestures.
 * <p>
 * Everything else is delegated: the platform's own handler stays the fallback, so a reference that
 * already resolves into source, and a class with no source anywhere in the workspace, behave
 * exactly as they would without the plugin.
 */
public class GotoSourceDeclarationAction extends GotoDeclarationAction {

    @Override
    protected CodeInsightActionHandler getHandler() {
        return new DeclarationNavigation(super.getHandler());
    }

    /**
     * Newer platforms ask for the handler through this overload instead of {@link #getHandler()},
     * and it takes precedence there; the override keeps the takeover in place. Present since 2025.1,
     * the oldest supported branch, so it is a plain override.
     */
    @Override
    protected CodeInsightActionHandler getHandler(@NotNull DataContext dataContext) {
        return getHandler();
    }
}
