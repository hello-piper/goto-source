package com.piper.gotosource.action;

import com.intellij.codeInsight.CodeInsightActionHandler;
import com.intellij.codeInsight.navigation.actions.GotoImplementationAction;
import com.piper.gotosource.navigation.ImplementationNavigation;

/**
 * Takes over Go to Implementation (Ctrl+Alt+B / Ctrl+Alt+Click / gutter icon / Ctrl+hover) by
 * replacing the platform action of the same id.
 * <p>
 * The {@code definitionsScopedSearch} extension point is intentionally <em>not</em> used: it
 * contributes to a global inheritance search, which changes results everywhere (structure view,
 * find usages, call hierarchy) and would have to stay consistent with the platform's
 * {@code acceptImplementationForReference} validation — a validation that filters out
 * implementations whose super method comes from a different jar version, which is exactly the case
 * this plugin has to support.
 * <p>
 * The resulting order is always "sources in this window, sources in the other open windows, then
 * the jar": sources are searched directly, and when none is found the platform handler runs and
 * resolves the declaration against the compiled artifact.
 */
public class GotoSourceImplementationAction extends GotoImplementationAction {

    @Override
    protected CodeInsightActionHandler getHandler() {
        return new ImplementationNavigation(super.getHandler());
    }
}
