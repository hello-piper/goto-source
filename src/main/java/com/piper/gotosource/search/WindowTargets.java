package com.piper.gotosource.search;

import com.intellij.openapi.project.Project;
import com.intellij.psi.PsiElement;
import org.jetbrains.annotations.NotNull;

import java.util.List;

/**
 * The targets one window can reach, in discovery order.
 * <p>
 * Results are grouped by window rather than pooled, because the same source tree can be reachable
 * from more than one project and the jump raises a window: what the user picks between is the
 * <em>window</em>, not only the file. Deduplication is therefore scoped to a single group as well —
 * the same file reached through two windows stays two rows, because the two jumps land in
 * different windows.
 */
public final class WindowTargets {

    private final Project window;
    private final List<PsiElement> targets;

    public WindowTargets(@NotNull Project window, @NotNull List<PsiElement> targets) {
        this.window = window;
        this.targets = targets;
    }

    /** The window that owns these targets; its name labels the group in the chooser. */
    @NotNull
    public Project window() {
        return window;
    }

    @NotNull
    public List<PsiElement> targets() {
        return targets;
    }

    public int size() {
        return targets.size();
    }
}
